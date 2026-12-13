package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static com.teamresourceful.resourcefulbees.client.BeepediaCatalog.translate;

/** Fixed rows of the 26.3 honey page. GuiBeepedia owns its viewport and scissor. */
final class HoneyOverview extends Gui {
    private static final int GAP = 6, ICON = 16, HEADER_ICON = 32;
    private static final int ITEM_STRIDE = 62, TEXT_HEIGHT = 9;
    private static final int WHITE = 0xffffff, GRAY = 0xaaaaaa, YELLOW = 0xffff00, GREEN = 0x008000;
    private static final ResourceLocation HUNGER = sprite("hunger"), SATURATION = sprite("saturation");
    private static final ResourceLocation POTION_ICONS = new ResourceLocation("textures/gui/container/inventory.png");
    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_DIGITS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private final FontRenderer font;
    private final List<Widget> widgets = new ArrayList<>();
    private int height;

    HoneyOverview(FontRenderer font, BeepediaCatalog.Entry entry, boolean viewportDrawn) {
        this.font = font;
        HoneyContent.Variant variant = Objects.requireNonNull(entry.honey);
        HoneyDefinition honey = Objects.requireNonNull(variant.definition);
        add(new HoneyHeader(entry, viewportDrawn));
        add(new Widget(2) {
            @Override void draw(Minecraft mc, int x, int y, int width) {
                drawRect(x, y, x + width, y + 1, 0xff58585a);
                drawRect(x, y + 1, x + width, y + 2, 0xff8c8d90);
            }
        });
        add(new HoneyItemsWidget(entry.icon, stack(variant.bucket()), stack(variant.solidItem())));

        HoneyDefinition.Bottle food = honey.bottle;
        section(translate("food", "Food"));
        add(new HoneyFoodWidget(food));
        property(translate("honey_detail.nutrition", "Nutrition"), Integer.toString(food.hunger));
        property(translate("honey_detail.saturation_modifier", "Saturation Modifier"), decimal(food.saturation));
        property(translate("honey_detail.always_edible", "Always Edible"), yesNo(food.alwaysEdible));
        property(translate("honey_detail.consume_time", "Consume Time"), translate("honey_detail.seconds", "%ss", decimal(food.consumeSeconds)));

        if (!food.effects.isEmpty()) {
            section(translate("tab.honey.effects_list", "Effects"));
            for (HoneyDefinition.Effect effect : food.effects) add(new HoneyEffectRow(effect));
        }
        HoneyDefinition.Solid block = honey.displayedSolid();
        section(translate("honey_detail.block", "Block"));
        property(translate("honey_detail.speed_factor", "Speed Factor"), decimal(block.speed));
        property(translate("honey_detail.jump_factor", "Jump Factor"), decimal(block.jump));

        HoneyDefinition.Liquid fluid = honey.displayedLiquid();
        section(translate("honey_detail.fluid", "Fluid"));
        property(translate("honey_detail.density", "Density"), Integer.toString(fluid.density));
        property(translate("honey_detail.viscosity", "Viscosity"), Integer.toString(fluid.viscosity));
        property(translate("honey_detail.temperature", "Temperature"), Integer.toString(fluid.temperature));
        property(translate("honey_detail.light_level", "Light Level"), Integer.toString(fluid.light));
        property(translate("honey_detail.motion_scale", "Motion Scale"), decimal(fluid.motionScale));
        property(translate("honey_detail.fall_distance_modifier", "Fall Distance Modifier"), decimal(fluid.fallDistanceModifier));
        property(translate("honey_detail.pushes_entities", "Pushes Entities"), yesNo(fluid.canPush));
        property(translate("honey_detail.swimmable", "Swimmable"), yesNo(fluid.canSwim));
        property(translate("honey_detail.can_drown", "Can Drown"), yesNo(fluid.canDrown));
        property(translate("honey_detail.extinguishes", "Extinguishes"), yesNo(fluid.canExtinguish));
        property(translate("honey_detail.infinite_sources", "Infinite Sources"), yesNo(fluid.canCreateSources));
        property(translate("honey_detail.supports_boats", "Supports Boats"), yesNo(fluid.supportsBoating));
        property(translate("honey_detail.hydrates_farmland", "Hydrates Farmland"), yesNo(fluid.canHydrate));
    }

    int height() { return height; }

    // null means no tooltip; an empty form slot gets the stock Air label but no item stack.
    @Nullable ItemStack draw(Minecraft mc, BeepediaScrollViewport viewport, int mx, int my) {
        ItemStack hovered = null;
        boolean overContent = viewport.containsContent(mx, my);
        int y = viewport.top - viewport.offset();
        for (Widget widget : widgets) {
            if (y >= viewport.bottom()) break;
            if (y + widget.height > viewport.top) {
                widget.draw(mc, viewport.left, y, viewport.viewWidth());
                if (overContent && my >= y && my < y + widget.height) hovered = widget.itemAt(mx - viewport.left, my - y);
            }
            y += widget.height + GAP;
        }
        return hovered;
    }

    private void add(Widget widget) {
        if (!widgets.isEmpty()) height += GAP;
        widgets.add(widget);
        height += widget.height;
    }

    private void section(String title) {
        add(new Widget(TEXT_HEIGHT) {
            @Override void draw(Minecraft mc, int x, int y, int width) { drawString(font, title, x, y, YELLOW); }
        });
    }

    private void property(String label, String value) {
        int valueWidth = font.getStringWidth(value);
        add(new Widget(TEXT_HEIGHT) {
            @Override void draw(Minecraft mc, int x, int y, int width) {
                drawString(font, label, x, y, WHITE);
                font.drawString(value, x + width - valueWidth, y, GREEN);
            }
        });
    }

    private static ItemStack stack(@Nullable Item item) {
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    private void drawItem(Minecraft mc, ItemStack stack, int x, int y) {
        RenderHelper.enableGUIStandardItemLighting();
        mc.getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
        mc.getRenderItem().renderItemOverlayIntoGUI(font, stack, x, y, null);
        RenderHelper.disableStandardItemLighting();
    }

    private abstract static class Widget {
        final int height;
        Widget(int height) { this.height = height; }
        abstract void draw(Minecraft mc, int x, int y, int width);
        @Nullable ItemStack itemAt(int x, int y) { return null; }
    }

    private final class HoneyHeader extends Widget {
        final BeepediaCatalog.Entry entry;
        final boolean showText;

        HoneyHeader(BeepediaCatalog.Entry entry, boolean viewportDrawn) {
            super(HEADER_ICON);
            this.entry = entry;
            // If selected before its first paint, Olympus arranges again after stretching the bottle
            // widget, pushing the title past the scissor. After Home has painted, selection arranges once.
            showText = viewportDrawn;
        }

        @Override void draw(Minecraft mc, int x, int y, int width) {
            GlStateManager.pushMatrix();
            try {
                GlStateManager.translate(x, y, 0);
                GlStateManager.scale(2, 2, 1);
                drawItem(mc, entry.icon, 0, 0);
            } finally { GlStateManager.popMatrix(); }
            if (showText) {
                int left = x + HEADER_ICON + GAP;
                font.drawString(entry.name, left, y + 13, WHITE);
                font.drawString(entry.id.toString(), left, y + 23, 0x808080);
            }
        }

        // The scaled-bottle widget fills the right viewport even when the labels are visible.
        @Override ItemStack itemAt(int x, int y) { return entry.icon; }
    }

    private final class HoneyItemsWidget extends Widget {
        final String[] labels = {
                translate("honey_detail.bottle", "Bottle"), translate("honey_detail.bucket", "Bucket"), translate("honey_detail.block", "Block")
        };
        final ItemStack[] forms;

        HoneyItemsWidget(ItemStack bottle, ItemStack bucket, ItemStack block) {
            super(34);
            forms = new ItemStack[]{bottle, bucket, block};
        }

        @Override void draw(Minecraft mc, int x, int y, int width) {
            for (int i = 0; i < forms.length; i++) {
                int left = i * ITEM_STRIDE;
                if (left >= width) break;
                if (!forms[i].isEmpty()) drawItem(mc, forms[i], x + left, y);
                drawString(font, labels[i], x + left, y + 20, WHITE);
            }
        }

        @Override ItemStack itemAt(int x, int y) {
            int i = x / ITEM_STRIDE;
            return y < ICON && i < forms.length && x % ITEM_STRIDE < ICON ? forms[i] : null;
        }
    }

    private static final class HoneyFoodWidget extends Widget {
        private static final int BAR_WIDTH = 90, STEP = 9;
        final int nutrition, saturationWidth;

        HoneyFoodWidget(HoneyDefinition.Bottle food) {
            super(STEP);
            nutrition = Math.max(0, Math.min(food.hunger, 20));
            saturationWidth = (int) (Math.min(nutrition * food.saturation * 2F, 20F) / 20F * BAR_WIDTH);
        }

        @Override void draw(Minecraft mc, int x, int y, int width) {
            // The pinned build renders saturation and filled icons; its empty-bar blit emits no pixels.
            if (saturationWidth > 0) {
                bind(mc, SATURATION);
                int offset = BAR_WIDTH - saturationWidth;
                blit(x + offset, y, offset, 0, saturationWidth, STEP, BAR_WIDTH, STEP);
            }
            bind(mc, HUNGER);
            int start = BAR_WIDTH - nutrition / 2 * STEP;
            if (nutrition % 2 != 0) blit(x + start - STEP, y, 0, STEP, STEP, STEP, STEP, STEP * 2);
            for (int offset = start; offset < BAR_WIDTH; offset += STEP) {
                blit(x + offset, y, 0, 0, STEP, STEP, STEP, STEP * 2);
            }
        }
    }

    private final class HoneyEffectRow extends Widget {
        private static final int TEXT_X = 24;
        @Nullable final PotionEffect effect;
        final String name, details;

        HoneyEffectRow(HoneyDefinition.Effect data) {
            super(22);
            Potion potion = Potion.REGISTRY.getObject(data.id); // Same lookup as actual bottle consumption.
            effect = potion == null ? null : new PotionEffect(potion, data.duration, data.strength);
            name = potion == null ? data.id.toString() : I18n.format(potion.getName()) + level(data.strength);
            details = potion == null ? translate("honey_detail.effect_not_registered", "Effect not registered") : formatDuration(data.duration)
                    + (data.chance > 0F && data.chance < 1F ? "  " + NumberFormat.getPercentInstance().format(data.chance) : "");
        }

        @Override void draw(Minecraft mc, int x, int y, int width) {
            int color = GRAY;
            if (effect != null) {
                Potion potion = effect.getPotion();
                bind(mc, POTION_ICONS);
                if (potion.hasStatusIcon()) {
                    int index = potion.getStatusIconIndex();
                    drawTexturedModalRect(x + 1, y + 2, index % 8 * 18, 198 + index / 8 * 18, 18, 18);
                }
                potion.renderInventoryEffect(effect, HoneyOverview.this, x - 5, y - 5, zLevel);
                color = potion.isBadEffect() ? 0xff5555 : 0x55ff7f;
            }
            drawString(font, name, x + TEXT_X, y + 1, color);
            drawString(font, details, x + TEXT_X, y + 12, GRAY);
        }
    }

    private static String level(int strength) {
        if (strength <= 0) return "";
        long value = (long) strength + 1;
        if (value >= 4000) return " " + value;
        StringBuilder roman = new StringBuilder(" ");
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (value >= ROMAN_VALUES[i]) {
                value -= ROMAN_VALUES[i];
                roman.append(ROMAN_DIGITS[i]);
            }
        }
        return roman.toString();
    }

    private static String formatDuration(int ticks) {
        int seconds = ticks / 20;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String decimal(float value) { return value == (int) value ? Integer.toString((int) value) : Float.toString(value); }
    private static String decimal(double value) { return value == (long) value ? Long.toString((long) value) : Double.toString(value); }
    private static String yesNo(boolean value) { return I18n.format(value ? "gui.yes" : "gui.no"); }
    private static ResourceLocation sprite(String name) { return PortContent.id("textures/gui/sprites/beepedia/" + name + ".png"); }

    private static void bind(Minecraft mc, ResourceLocation texture) {
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        mc.getTextureManager().bindTexture(texture);
    }

    private static void blit(int x, int y, int u, int v, int w, int h, int textureWidth, int textureHeight) {
        drawModalRectWithCustomSizedTexture(x, y, u, v, w, h, textureWidth, textureHeight);
    }
}
