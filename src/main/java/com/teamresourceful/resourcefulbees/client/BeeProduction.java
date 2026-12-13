package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.teamresourceful.resourcefulbees.client.BeepediaCatalog.translate;

/** The fixed Beepedia production list; rows are displays, not recipe or navigation controls. */
final class BeeProduction extends Gui {
    private static final int ROW_HEIGHT = 24, GAP = 5, COLUMN_GAP = 8, TITLE_HEIGHT = 9;
    private static final int INPUT_X = 10, HOUSE_X = 32, HOUSE_WIDTH = 50, OUTPUT_X = 85, ITEM_Y = 4, ITEM_SIZE = 16;
    private static final int STRIDE = ROW_HEIGHT + GAP, YELLOW = 0xffff00;
    private static final ResourceLocation HIVE = PortContent.id("textures/gui/sprites/beepedia/hive.png");
    private static final ResourceLocation APIARY = PortContent.id("textures/gui/sprites/beepedia/apiary.png");

    // Iteration order of the fixed 26.3 T1–T4 display registries, not creative tab order.
    private static final NestMaterial[] HIVE_DISPLAY_ORDER = {
            NestMaterial.ACACIA, NestMaterial.GRASS, NestMaterial.JUNGLE, NestMaterial.OAK,
            NestMaterial.RED_MUSHROOM, NestMaterial.BROWN_MUSHROOM, NestMaterial.NETHERRACK, NestMaterial.WARPED_NYLIUM,
            NestMaterial.PRISMARINE, NestMaterial.DARK_OAK, NestMaterial.SPRUCE, NestMaterial.CHORUS,
            NestMaterial.WARPED, NestMaterial.WITHER, NestMaterial.BIRCH, NestMaterial.CRIMSON, NestMaterial.CRIMSON_NYLIUM
    };

    private final List<BeeProductionRow> hives = new ArrayList<>(), apiaries = new ArrayList<>();
    private long cycleTicks;

    BeeProduction(BeeDefinition bee) {
        // The 26.3 book uses BeeCoreData's OutputVariation, not a live HiveRecipe or JEI row.
        ResourceLocation variation = bee.honeycomb().filter(PortContent::hasCombVariation).orElse(null);
        if (variation == null) return;
        for (HiveTier tier : HiveTier.values()) {
            List<ItemStack> inputs = new ArrayList<>(HIVE_DISPLAY_ORDER.length);
            for (NestMaterial material : HIVE_DISPLAY_ORDER) {
                BlockResourcefulNest block = PortContent.nest(material, tier);
                if (block == null) continue;
                ItemStack input = new ItemStack(block);
                if (!input.isEmpty()) inputs.add(input);
            }
            hives.add(new BeeProductionRow(inputs, PortContent.nestOutput(variation, tier), HIVE));
        }
        for (ApiaryTier tier : ApiaryTier.values()) {
            BlockApiary block = ApiaryContent.apiary(tier);
            ItemStack input = block == null ? ItemStack.EMPTY : new ItemStack(block);
            apiaries.add(new BeeProductionRow(Collections.singletonList(input), PortContent.apiaryOutput(variation, tier), APIARY));
        }
    }

    boolean isEmpty() { return hives.isEmpty(); }

    int bodyHeight() { return TITLE_HEIGHT + Math.max(hives.size(), apiaries.size()) * STRIDE; }

    void tick() { ++cycleTicks; }

    // The columns keep their original anchors; a narrow viewport clips them instead of stacking them.
    ItemStack draw(Minecraft mc, BeepediaScrollViewport viewport, int y, int mx, int my) {
        boolean hover = viewport.containsContent(mx, my);
        RenderHelper.disableStandardItemLighting(); // Draw the original 2D sprites unlit.
        ItemStack hive = drawColumn(mc, hives, translate("bee_subtab.production.beehives", "Beehives"), viewport.left, y, viewport, hover, mx, my);
        int apiaryX = viewport.left + (viewport.width - COLUMN_GAP) / 2 + COLUMN_GAP;
        ItemStack apiary = drawColumn(mc, apiaries, translate("bee_subtab.production.apiaries", "Apiaries"), apiaryX, y, viewport, hover, mx, my);
        return apiary.isEmpty() ? hive : apiary;
    }

    private ItemStack drawColumn(Minecraft mc, List<BeeProductionRow> rows, String title, int x, int y,
                                 BeepediaScrollViewport viewport, boolean hover, int mx, int my) {
        if (y + TITLE_HEIGHT > viewport.top && y < viewport.bottom()) drawString(mc.fontRenderer, title, x, y, YELLOW);
        y += TITLE_HEIGHT + GAP;
        ItemStack hovered = ItemStack.EMPTY;
        for (BeeProductionRow row : rows) {
            if (y >= viewport.bottom()) break;
            if (y + ROW_HEIGHT > viewport.top) {
                ItemStack stack = row.draw(mc, x, y, cycleTicks, hover, mx, my);
                if (!stack.isEmpty()) hovered = stack;
            }
            y += STRIDE;
        }
        return hovered;
    }

    private static final class BeeProductionRow {
        private static final int CYCLE_TICKS = 20;
        private final List<ItemStack> inputs;
        private final ItemStack output;
        private final ResourceLocation house;

        BeeProductionRow(List<ItemStack> inputs, ItemStack output, ResourceLocation house) {
            this.inputs = inputs;
            this.output = output;
            this.house = house;
        }

        ItemStack draw(Minecraft mc, int x, int y, long ticks, boolean hover, int mx, int my) {
            if (inputs.isEmpty()) return ItemStack.EMPTY;
            ItemStack input = inputs.get((int) (ticks / CYCLE_TICKS % inputs.size()));
            if (input.isEmpty()) return ItemStack.EMPTY;
            GlStateManager.color(1, 1, 1, 1);
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            mc.getTextureManager().bindTexture(house);
            // Both original textures are 50 x 25; the upstream sprite blit scales them to 50 x 24.
            drawScaledCustomSizeModalRect(x + HOUSE_X, y, 0, 0, HOUSE_WIDTH, 25, HOUSE_WIDTH, ROW_HEIGHT, HOUSE_WIDTH, 25);
            RenderHelper.enableGUIStandardItemLighting();
            drawItem(mc, input, x + INPUT_X, y + ITEM_Y);
            if (!output.isEmpty()) drawItem(mc, output, x + OUTPUT_X, y + ITEM_Y);
            RenderHelper.disableStandardItemLighting();
            if (hover && my >= y + ITEM_Y && my < y + ITEM_Y + ITEM_SIZE) {
                if (mx >= x + INPUT_X && mx < x + INPUT_X + ITEM_SIZE) return input;
                if (mx >= x + OUTPUT_X && mx < x + OUTPUT_X + ITEM_SIZE) return output;
            }
            return ItemStack.EMPTY;
        }

        private static void drawItem(Minecraft mc, ItemStack stack, int x, int y) {
            mc.getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
            mc.getRenderItem().renderItemOverlayIntoGUI(mc.fontRenderer, stack, x, y, null);
        }
    }
}
