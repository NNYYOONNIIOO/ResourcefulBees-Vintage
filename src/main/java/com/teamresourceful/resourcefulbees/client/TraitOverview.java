package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeTraits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.lang3.text.WordUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** The fixed 26.3 trait layout. The surrounding screen supplies the shared scrolled clip. */
final class TraitOverview extends Gui {
    private static final String TEXT = "gui.resourcefulbees.beepedia.trait_detail.";
    private static final int GAP = 6, HEADER = 32, TEXT_HEIGHT = 9, EFFECT_X = 24;
    private static final int WHITE = 0xffffff, YELLOW = 0xffff00, GRAY = 0xaaaaaa, RED = 0xff5555, GREEN = 0x55ff7f;
    private static final String[] ROMAN_UNITS = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX"};

    private final FontRenderer font;
    private final int layoutWidth;
    private final BeepediaCatalog.Entry entry;
    private final List<Row> rows = new ArrayList<>();
    private int height;

    TraitOverview(FontRenderer font, int layoutWidth, BeepediaCatalog.Entry entry, BeeTraits.TraitDetail trait) {
        this.font = font;
        this.layoutWidth = layoutWidth;
        this.entry = entry;
        add(HEADER, this::drawHeader);
        add(2, (mc, x, y, width) -> {
            drawRect(x, y, x + width, y + 1, 0xff58585a);
            drawRect(x, y + 1, x + width, y + 2, 0xff8c8d90);
        });

        section("attack_effects", trait.stingEffects, effect -> potionRow(effect.id, effect.strength, false));
        section("attack_abilities", sorted(trait.damageTypes, Comparator.comparing(damage -> damage.type)), damage -> {
            String title = localizedLabel("damage_type", damage.type, humanize(damage.type));
            String value = text("amplifier", damage.amplifier);
            add(TEXT_HEIGHT, (mc, x, y, width) -> {
                font.drawStringWithShadow(title, x, y, WHITE);
                font.drawString(value, x + width - font.getStringWidth(value), y, 0x008000);
            });
        });
        section("damage_immunities", sorted(trait.damageImmunities, Comparator.naturalOrder()),
                immunity -> line(localizedLabel("damage_immunity", immunity, humanize(immunity)), WHITE, false));
        section("effect_immunities", trait.potionImmunities, id -> potionRow(id, 0, true));
        section("abilities", sorted(trait.abilities, Comparator.comparing(ResourceLocation::getResourcePath)
                .thenComparing(ResourceLocation::getResourceDomain)), id -> {
            String path = id.getResourcePath();
            String title = "trait_ability." + id.getResourceDomain() + '.' + path;
            line(I18n.hasKey(title) ? I18n.format(title) : humanize(path), WHITE, false);
            String key = "ability." + path;
            description(text(I18n.hasKey(TEXT + key) ? key : "ability.unknown"));
        });
        section("particles", sorted(trait.particles, Comparator.comparing(ResourceLocation::toString)),
                id -> line(localizedLabel("particle", id.toString(), humanize(id.getResourcePath())), WHITE, false));
        section("auras", sorted(trait.auras, Comparator.comparing(aura -> aura.type.name())), this::aura);
    }

    int height() { return height; }

    ItemStack draw(Minecraft mc, BeepediaScrollViewport viewport, int mx, int my) {
        int top = viewport.top, y = top - viewport.offset(), bottom = viewport.bottom();
        for (Row row : rows) {
            if (y >= bottom) break;
            if (y + row.height > top) row.painter.draw(mc, viewport.left, y, viewport.viewWidth());
            y += row.height + GAP;
        }
        return viewport.containsContent(mx, my) && my < top - viewport.offset() + HEADER ? entry.icon : ItemStack.EMPTY;
    }

    private void drawHeader(Minecraft mc, int x, int y, int width) {
        if (!entry.icon.isEmpty()) {
            GlStateManager.pushMatrix();
            RenderHelper.enableGUIStandardItemLighting();
            try {
                GlStateManager.translate(x, y, 0);
                GlStateManager.scale(2, 2, 1);
                mc.getRenderItem().renderItemAndEffectIntoGUI(entry.icon, 0, 0);
                mc.getRenderItem().renderItemOverlayIntoGUI(font, entry.icon, 0, 0, null);
            } finally {
                RenderHelper.disableStandardItemLighting();
                GlStateManager.popMatrix();
            }
        }
        font.drawString(entry.name, x + HEADER + GAP, y + 13, 0x555555);
        font.drawString(entry.id.toString(), x + HEADER + GAP, y + 23, 0x808080);
    }

    private void potionRow(ResourceLocation id, int strength, boolean immunity) {
        Potion resolved = Potion.REGISTRY.getObject(id);
        // 26.3's missing applied potion falls back to Luck. An immunity must still show the actual ID.
        Potion potion = resolved == null && !immunity ? MobEffects.LUCK : resolved;
        String name = potion == null ? id.toString() : withLevel(I18n.format(potion.getName()), strength == 0 ? 0 : strength + 1);
        int color = potion == null ? GRAY : immunity ? WHITE : potion.isBadEffect() ? RED : GREEN;
        add(20, (mc, x, y, width) -> {
            if (potion != null) potionIcon(mc, potion, strength, x + 1, y + 1);
            font.drawStringWithShadow(name, x + EFFECT_X, y + 5, color);
        });
    }

    private void aura(BeeTraits.Aura aura) {
        String title = text("aura." + aura.type.name().toLowerCase(Locale.ROOT));
        if (aura.type == BeeTraits.Aura.Type.POTION) {
            Potion resolved = Potion.REGISTRY.getObject(aura.potion.id);
            Potion potion = resolved == null ? MobEffects.LUCK : resolved;
            int level = aura.potion.strength;
            String detail = withLevel(I18n.format(potion.getName()), level == 0 ? 0 : level + 1);
            int color = !potion.isBadEffect() && potion != MobEffects.GLOWING ? GREEN : RED;
            add(24, (mc, x, y, width) -> {
                potionIcon(mc, potion, level, x + 1, y + 2);
                font.drawStringWithShadow(title, x + EFFECT_X, y + 1, color);
                font.drawStringWithShadow(detail, x + EFFECT_X, y + 12, GRAY);
            });
            return;
        }
        String detail;
        switch (aura.type) {
            case DAMAGING:
                String source = aura.damageSource.getResourcePath().replace('_', ' ');
                String label = localizedLabel("damage_source", aura.damageSource.toString(), WordUtils.capitalizeFully(source));
                detail = withLevel(label, aura.damageStrength);
                break;
            case BURNING:
                detail = text("aura.burning.detail");
                break;
            default:
                detail = text("amount", aura.modifier);
        }
        int color = aura.type == BeeTraits.Aura.Type.HEALING || aura.type == BeeTraits.Aura.Type.EXPERIENCE ? GREEN : RED;
        add(24, (mc, x, y, width) -> {
            font.drawStringWithShadow(title, x, y + 1, color);
            font.drawStringWithShadow(detail, x, y + 12, GRAY);
        });
    }

    private void potionIcon(Minecraft mc, Potion potion, int strength, int x, int y) {
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableBlend();
        mc.getTextureManager().bindTexture(GuiContainer.INVENTORY_BACKGROUND);
        if (potion.hasStatusIcon()) {
            int index = potion.getStatusIconIndex();
            drawTexturedModalRect(x, y, index % 8 * 18, 198 + index / 8 * 18, 18, 18);
        }
        potion.renderInventoryEffect(new PotionEffect(potion, 0, strength), this, x - 6, y - 7, zLevel);
    }

    private <T> void section(String key, Collection<T> entries, Consumer<T> add) {
        if (entries.isEmpty()) return;
        line(text(key), YELLOW, true);
        entries.forEach(add);
    }

    private void line(String label, int color, boolean shadow) {
        add(TEXT_HEIGHT, (mc, x, y, width) -> font.drawString(label, x, y, color, shadow));
    }

    private void description(String text) {
        List<String> lines = font.listFormattedStringToWidth(text, Math.max(12, layoutWidth));
        int textWidth = lines.stream().mapToInt(font::getStringWidth).max().orElse(0);
        add(lines.size() * TEXT_HEIGHT, (mc, x, y, width) -> {
            // Olympus measures the text area at the original width, then centers the block in the scrolled view.
            int left = x + Math.round((width - textWidth) / 2F);
            for (String line : lines) {
                font.drawString(line, left, y, WHITE);
                y += TEXT_HEIGHT;
            }
        });
    }

    private void add(int pixels, Painter painter) {
        if (!rows.isEmpty()) height += GAP;
        rows.add(new Row(pixels, painter));
        height += pixels;
    }

    @FunctionalInterface private interface Painter {
        void draw(Minecraft mc, int x, int y, int width);
    }

    private static final class Row {
        final int height;
        final Painter painter;

        Row(int height, Painter painter) {
            this.height = height;
            this.painter = painter;
        }
    }

    private static <T> List<T> sorted(Collection<T> entries, Comparator<? super T> comparator) {
        List<T> result = new ArrayList<>(entries);
        result.sort(comparator);
        return result;
    }

    private static String withLevel(String label, int level) {
        if (level <= 0) return label;
        return label + ' ' + (level >= 20 ? "XX" : level >= 10 ? "X" : "") + ROMAN_UNITS[level % 10];
    }

    private static String humanize(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '_' || c == '-') result.append(' ');
            else {
                if (i > 0 && Character.isUpperCase(c)) result.append(' ');
                result.append(c);
            }
        }
        String label = result.toString().trim();
        return label.isEmpty() ? label : Character.toUpperCase(label.charAt(0)) + label.substring(1);
    }

    private static String localizedLabel(String category, String id, String fallback) {
        String key = TEXT + category + '.' + id.toLowerCase(Locale.ROOT).replace(':', '.');
        return I18n.hasKey(key) ? I18n.format(key) : fallback;
    }

    private static String text(String key, Object... args) { return I18n.format(TEXT + key, args); }
}
