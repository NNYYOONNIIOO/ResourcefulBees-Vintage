package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ScreenshotResourceChecks extends GuiScreen {
    private static final String[] IDS = {"colony_controller", "colony_radius_upgrade", "colony_route_upgrade", "colony_bee_upgrade",
            "waxed_door", "beekeeper_helmet", "beekeeper_chestplate", "beekeeper_leggings", "beekeeper_boots"};
    private static final String[] CHINESE = {"\u8702\u7fa4\u63a7\u5236\u5668", "\u8702\u7fa4\u8303\u56f4\u5347\u7ea7",
            "\u8702\u7fa4\u8def\u7ebf\u6570\u91cf\u5347\u7ea7", "\u8702\u7fa4\u871c\u8702\u6570\u91cf\u5347\u7ea7",
            "\u8721\u6728\u95e8", "\u517b\u8702\u4eba\u5934\u76d4", "\u517b\u8702\u4eba\u80f8\u7532",
            "\u517b\u8702\u4eba\u62a4\u817f", "\u517b\u8702\u4eba\u9774\u5b50"};
    private final List<ItemStack> stacks = new ArrayList<>();
    private int frames;

    ScreenshotResourceChecks(Minecraft client) {
        require("zh_cn".equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()), "Forge did not load zh_cn");
        require("\u6388\u7c89\u8702\u82b1".equals(I18n.format("gui.resourcefulbees.jei.category.bee_pollination_flowers")),
                "Lost the Chinese JEI pollination title");
        if (Boolean.getBoolean("resourcefulbees.smoke.zhNames")) ZhNameCoverageChecks.verify(client);
        RenderItem renderer = client.getRenderItem();
        IBakedModel missingModel = renderer.getItemModelMesher().getModelManager().getMissingModel();
        TextureAtlasSprite missingSprite = client.getTextureMapBlocks().getMissingSprite();
        for (int i = 0; i < IDS.length; i++) {
            Item item = ForgeRegistries.ITEMS.getValue(PortContent.id(IDS[i]));
            require(item != null && item != Items.AIR, "Missing screenshot item " + IDS[i]);
            ItemStack stack = new ItemStack(item);
            List<String> tooltip = stack.getTooltip(client.player, ITooltipFlag.TooltipFlags.NORMAL);
            require(CHINESE[i].equals(stack.getDisplayName()) && !tooltip.isEmpty()
                            && CHINESE[i].equals(TextFormatting.getTextWithoutFormattingCodes(tooltip.get(0))),
                    "Wrong Chinese display or hover text for " + IDS[i] + ": " + tooltip);
            IBakedModel model = renderer.getItemModelWithOverrides(stack, client.world, client.player);
            if (IDS[i].startsWith("colony_") && IDS[i].endsWith("_upgrade")) {
                ModelResourceLocation key = new ModelResourceLocation(item.getRegistryName(), "inventory");
                require(model == renderer.getItemModelMesher().getModelManager().getModel(key),
                        "The item stack is not bound to its inventory model: " + key);
            }
            Set<String> sprites = sprites(model, null, missingModel, missingSprite, IDS[i] + " inventory");
            FMLLog.log.info("[screenshot resources] {} -> {}; rendered atlas sprites {}", IDS[i], stack.getDisplayName(), sprites);
            stacks.add(stack);
        }
        for (String name : new String[]{"colony_controller", "accelerator"}) {
            Block block = ForgeRegistries.BLOCKS.getValue(PortContent.id(name));
            require(block != null && block != Blocks.AIR, "Missing block " + name);
            for (IBlockState state : block.getBlockState().getValidStates()) {
                IBakedModel model = client.getBlockRendererDispatcher().getModelForState(state);
                sprites(model, state, missingModel, missingSprite, state.toString());
            }
            FMLLog.log.info("[screenshot resources] {} placed models use stitched sprites", name);
        }
    }

    static void verifyFlowerModels(Minecraft client, Map<ResourceLocation, IBlockState> flowers) {
        RenderItem renderer = client.getRenderItem();
        IBakedModel missingModel = renderer.getItemModelMesher().getModelManager().getMissingModel();
        TextureAtlasSprite missingSprite = client.getTextureMapBlocks().getMissingSprite();
        flowers.forEach((id, state) -> {
            sprites(client.getBlockRendererDispatcher().getModelForState(state), state, missingModel, missingSprite, id.toString());
            List<ItemStack> items = LegacyBeeIngredients.flowerDisplayItems(id, state);
            require(!items.isEmpty(), "No inventory projection for " + id);
            for (ItemStack stack : items) {
                String displayName = stack.getDisplayName();
                require(!displayName.isEmpty() && !displayName.equals(stack.getUnlocalizedName() + ".name"),
                        "Untranslated flower item for " + id + ": " + displayName);
                sprites(renderer.getItemModelWithOverrides(stack, null, null), null, missingModel, missingSprite, id + " inventory");
            }
        });
        FMLLog.log.info("[flower domains] {} ordinary flowers have baked block and inventory models with stitched sprites", flowers.size());
    }

    static Set<String> sprites(IBakedModel model, IBlockState state, IBakedModel missingModel,
                                       TextureAtlasSprite missingSprite, String description) {
        require(model != missingModel, "Missing baked model: " + description);
        List<BakedQuad> quads = new ArrayList<>(model.getQuads(state, null, 0));
        for (EnumFacing face : EnumFacing.values()) quads.addAll(model.getQuads(state, face, 0));
        require(!quads.isEmpty(), "Baked model has no rendered faces: " + description);
        Set<String> names = new LinkedHashSet<>();
        for (BakedQuad quad : quads) {
            TextureAtlasSprite sprite = quad.getSprite();
            require(sprite != null && sprite != missingSprite && !missingSprite.getIconName().equals(sprite.getIconName()),
                    "A rendered face uses the missing atlas sprite: " + description);
            names.add(sprite.getIconName());
        }
        return names;
    }

    boolean finished() { return frames >= 8; }

    @Override public boolean doesGuiPauseGame() { return false; }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        int columns = (width - 16) / 3;
        int top = height / 2 - 66;
        drawCenteredString(fontRenderer, "Forge 1.12.2 / Resourceful Bees / zh_cn", width / 2, top - 22, 0xffffff);
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack stack = stacks.get(i);
            int x = 8 + (i % 3) * columns;
            int y = top + 27 * (i / 3);
            RenderHelper.enableGUIStandardItemLighting();
            mc.getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
            RenderHelper.disableStandardItemLighting();
            fontRenderer.drawStringWithShadow(stack.getDisplayName(), x + 20, y + 4, 0xffffff);
        }
        int hovered = frames < 4 ? 4 : 5;
        // Draw the real stack's Minecraft hover tooltip, not a hand-written display label.
        renderToolTip(stacks.get(hovered), 16 + (hovered % 3) * columns, top + 42);
        if (frames == 3 || frames == 7) {
            ScreenShotHelper.saveScreenshot(mc.mcDataDir, "zh_cn-" + IDS[hovered] + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        }
        frames++;
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
}
