package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static com.teamresourceful.resourcefulbees.client.BeepediaCatalog.translate;

/** The Beepedia view of a bee's definition, independent of breeder machines and recipe snapshots. */
final class BeeBreeding {
    private static final int GAP = 5, ITEM_SIZE = 16, CYCLE_TICKS = 20;
    private static final int WHITE = 0xffffff, YELLOW = 0xffff00, GREEN = 0x008000, DARK_GRAY = 0x555555;
    private final List<Row> rows = new ArrayList<>();
    private final List<ItemStack> food;
    private int height, foodIndex, ticks;

    BeeBreeding(Minecraft mc, BeeDefinition bee) {
        FontRenderer font = mc.fontRenderer;
        if (bee.families().isEmpty()) {
            text(font, translate("bee_subtab.breeding.no_parents", "Bee has no parents."), DARK_GRAY, false, true);
        } else {
            text(font, translate("bee_subtab.breeding.families", "Families"), YELLOW, true, false);
            int heading = rows.size();
            for (BeeDefinition.Family family : bee.families()) {
                // FamilyUnit.validUnit only checks registration, not weight or parent discovery.
                if (registered(family.first()) && registered(family.second())) {
                    add(BeeBreedRow.HEIGHT, new BeeBreedRow(mc, family, bee.id())::draw);
                }
            }
            if (rows.size() == heading) {
                text(font, translate("bee_subtab.breeding.no_recipes", "No valid breeding recipes."), DARK_GRAY, false, true);
            }
        }
        text(font, translate("bee_subtab.breeding.feeding", "Feeding"), YELLOW, true, false);
        // Like 26.3's cycling widget, take the current tag members when the page is built.
        food = LegacyBeeIngredients.feedDisplayItems(bee.feedItems());
        if (!food.isEmpty()) itemProperty(translate("food", "Food"), () -> food.get(foodIndex));
        property(font, translate("bee_subtab.breeding.feed_amount", "Feed Amount"), bee.feedAmount());
        ItemStack returned = bee.createFeedReturnStack();
        if (!returned.isEmpty()) itemProperty(translate("bee_subtab.breeding.returns", "Returns"), () -> returned);
        text(font, translate("bee_subtab.breeding.timing", "Timing"), YELLOW, true, false);
        property(font, translate("bee_subtab.breeding.breed_delay", "Breed Delay"), bee.breedDelay());
        property(font, translate("bee_subtab.breeding.child_growth_delay", "Child Growth Delay"), bee.childGrowthDelay());
    }

    private static boolean registered(ResourceLocation id) {
        return BeeContent.isDefined(id) && ForgeRegistries.ENTITIES.containsKey(id);
    }

    void tick() {
        if (food.size() > 1 && ++ticks == CYCLE_TICKS) {
            ticks = 0;
            foodIndex = (foodIndex + 1) % food.size();
        }
    }

    int bodyHeight() { return height - GAP; }

    boolean revealTextAt(BeepediaScrollViewport viewport, int bodyY, int mx, int my) {
        if (!viewport.hasScrollbar() || !viewport.containsContent(mx, my)) return false;
        for (Row row : rows) {
            int top = bodyY + row.top, bottom = top + row.height;
            if (my < top) break;
            // Olympus focuses its text widgets, but the bee and stack widgets don't take focus.
            if (my >= bottom || !row.focusText) continue;
            if (top >= viewport.top && bottom > viewport.bottom()) {
                return viewport.setOffset(viewport.offset() + bottom - viewport.bottom());
            }
            if (top < viewport.top && bottom <= viewport.bottom()) {
                return viewport.setOffset(viewport.offset() + top - viewport.top);
            }
            return false;
        }
        return false;
    }

    // The screen owns the same scissor and scroll position for the header, tabs and body.
    @Nullable Tooltip draw(Minecraft mc, BeepediaScrollViewport viewport, int bodyY, int mx, int my) {
        int width = viewport.viewWidth(), bottom = viewport.bottom();
        boolean hover = viewport.containsContent(mx, my);
        Tooltip result = null;
        RenderHelper.disableStandardItemLighting();
        for (Row row : rows) {
            int y = bodyY + row.top;
            if (y >= bottom) break;
            if (y + row.height <= viewport.top) continue;
            Tooltip tooltip = row.draw.render(mc, viewport.left, y, width, hover, mx, my);
            if (tooltip != null) result = tooltip;
        }
        return result;
    }

    private void add(int rowHeight, DrawRow draw) {
        add(rowHeight, false, draw);
    }

    private void add(int rowHeight, boolean focusText, DrawRow draw) {
        rows.add(new Row(height, rowHeight, focusText, draw));
        height += rowHeight + GAP;
    }

    private void text(FontRenderer font, String text, int color, boolean shadow, boolean center) {
        add(font.FONT_HEIGHT, true, (mc, x, y, w, hover, mx, my) -> {
            int textWidth = font.getStringWidth(text);
            if (center && textWidth < w) x += Math.round(w * .5F) - Math.round(textWidth * .5F);
            font.drawString(text, x, y, color, shadow);
            return null;
        });
    }

    private void property(FontRenderer font, String label, int number) {
        String value = Integer.toString(number);
        int valueWidth = font.getStringWidth(value);
        add(font.FONT_HEIGHT, (mc, x, y, w, hover, mx, my) -> {
            font.drawStringWithShadow(font.trimStringToWidth(label, Math.max(0, w - valueWidth - 4)), x, y, WHITE);
            font.drawString(value, x + w - valueWidth, y, GREEN);
            return null;
        });
    }

    private void itemProperty(String label, Supplier<ItemStack> item) {
        add(ITEM_SIZE, (mc, x, y, w, hover, mx, my) -> {
            FontRenderer font = mc.fontRenderer;
            font.drawStringWithShadow(font.trimStringToWidth(label, Math.max(0, w - ITEM_SIZE - 4)),
                    x, y + ITEM_SIZE / 2 - font.FONT_HEIGHT / 2, WHITE);
            int slot = x + w - ITEM_SIZE;
            ItemStack stack = item.get();
            GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
            try {
                GuiEntityPreview.clip(mc, x, y, w, ITEM_SIZE);
                RenderHelper.enableGUIStandardItemLighting();
                mc.getRenderItem().renderItemAndEffectIntoGUI(stack, slot, y);
                mc.getRenderItem().renderItemOverlayIntoGUI(font, stack, slot, y, null);
            } finally {
                RenderHelper.disableStandardItemLighting();
                GL11.glPopAttrib();
            }
            return hover && contains(slot, y, ITEM_SIZE, mx, my) ? new Tooltip(stack) : null;
        });
    }

    private static boolean contains(int left, int top, int size, int mx, int my) {
        return mx >= left && mx < left + size && my >= top && my < top + size;
    }

    private interface DrawRow {
        @Nullable Tooltip render(Minecraft mc, int x, int y, int width, boolean hover, int mx, int my);
    }

    private static final class Row {
        final int top, height;
        final boolean focusText;
        final DrawRow draw;

        Row(int top, int height, boolean focusText, DrawRow draw) {
            this.top = top;
            this.height = height;
            this.focusText = focusText;
            this.draw = draw;
        }
    }

    static final class Tooltip {
        @Nullable final String name;
        final ItemStack stack;

        Tooltip(String name) { this.name = name; stack = ItemStack.EMPTY; }
        Tooltip(ItemStack stack) { name = null; this.stack = stack; }
    }

    private static final class BeeBreedRow {
        static final int HEIGHT = 48;
        private static final int PREVIEW_SIZE = 28;
        private final Preview first, second, child;
        private final String chance;

        BeeBreedRow(Minecraft mc, BeeDefinition.Family family, ResourceLocation child) {
            ResourceLocation a = family.first(), b = family.second();
            // BeeParents.of puts the larger modern Identifier first (path, then namespace).
            int order = a.getResourcePath().compareTo(b.getResourcePath());
            if (order == 0) order = a.getResourceDomain().compareTo(b.getResourceDomain());
            this.first = new Preview(mc, order > 0 ? a : b);
            this.second = new Preview(mc, order > 0 ? b : a);
            this.child = new Preview(mc, child);
            chance = Math.round(family.chance() * 100.0D) + "%";
        }

        @Nullable Tooltip draw(Minecraft mc, int x, int y, int width, boolean hover, int mx, int my) {
            int a = x + width / 6, b = x + width * 3 / 6, c = x + width * 5 / 6;
            first.draw(mc, a - PREVIEW_SIZE / 2, y);
            second.draw(mc, b - PREVIEW_SIZE / 2, y);
            child.draw(mc, c - PREVIEW_SIZE / 2, y);
            FontRenderer font = mc.fontRenderer;
            centered(font, "+", (a + b) / 2, y + 10);
            centered(font, "\u2192", (b + c) / 2, y + 10);
            centered(font, chance, c, y + PREVIEW_SIZE + 2);
            if (hover && contains(a - PREVIEW_SIZE / 2, y, PREVIEW_SIZE, mx, my)) return first.tooltip();
            if (hover && contains(b - PREVIEW_SIZE / 2, y, PREVIEW_SIZE, mx, my)) return second.tooltip();
            if (hover && contains(c - PREVIEW_SIZE / 2, y, PREVIEW_SIZE, mx, my)) return child.tooltip();
            return null;
        }

        private static void centered(FontRenderer font, String text, int x, int y) {
            font.drawStringWithShadow(text, x - font.getStringWidth(text) / 2, y, WHITE);
        }
    }

    private static final class Preview {
        final ResourceLocation id;
        @Nullable final EntityResourcefulBee bee;

        Preview(Minecraft mc, ResourceLocation id) {
            this.id = id;
            Entity entity = mc.world == null ? null : EntityList.createEntityByIDFromName(id, mc.world);
            bee = entity instanceof EntityResourcefulBee ? (EntityResourcefulBee) entity : null;
            if (bee != null) GuiEntityPreview.prepare(bee);
        }

        Tooltip tooltip() { return new Tooltip(BeepediaCatalog.beeTypeName(id)); }

        void draw(Minecraft mc, int x, int y) {
            if (bee != null) GuiEntityPreview.drawBreedingBee(mc, x, y, BeeBreedRow.PREVIEW_SIZE, bee);
        }
    }
}
