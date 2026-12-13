package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.ITextComponent;
import xy177.farmersfuturedelight.client.SignTextRendering;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.List;

/** Only the lettering is a TESR. Forge bakes the board, chain and beam using FFD's model templates. */
final class RenderWaxedHangingSign extends TileEntitySpecialRenderer<BlockWaxedHangingSign.Tile> {
    @Override
    public void render(BlockWaxedHangingSign.Tile sign, double x, double y, double z, float partialTicks,
                       int destroyStage, float alpha) {
        if (destroyStage >= 0 || sign.getWorld() == null) return;
        IBlockState state = sign.getWorld().getBlockState(sign.getPos());
        if (!(state.getBlock() instanceof BlockWaxedHangingSign)) return;
        int rotation = ((BlockWaxedHangingSign) state.getBlock()).rotationSegment(state);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5D, y + 5 / 16.0, z + 0.5D);
        GlStateManager.rotate(-22.5F * rotation, 0F, 1F, 0F);
        GlStateManager.depthMask(false);
        try {
            drawSide(sign, sign.signText, false);
            drawSide(sign, FFDSignText.getBackText(sign), true);
        } finally {
            GlStateManager.depthMask(true);
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.popMatrix();
        }
    }

    private static boolean isFirstPersonScoping(Minecraft mc) {
        if (mc.gameSettings.thirdPersonView != 0 || mc.player == null || !mc.player.isHandActive()) return false;
        ItemStack active = mc.player.getActiveItemStack();
        return !active.isEmpty() && active.getItem() == FFDItems.SPYGLASS;
    }

    private void drawSide(BlockWaxedHangingSign.Tile sign, ITextComponent[] lines, boolean back) {
        FontRenderer font = getFontRenderer();
        int color = FFDSignText.getTextColor(sign, back);
        boolean glowing = FFDSignText.isGlowing(sign, back);
        Minecraft mc = Minecraft.getMinecraft();
        Entity camera = mc.getRenderViewEntity();
        boolean outline = color == 0 || isFirstPersonScoping(mc)
                || camera != null && camera.getDistanceSqToCenter(sign.getPos()) < 256D;
        GlStateManager.pushMatrix();
        if (back) GlStateManager.rotate(180F, 0F, 1F, 0F);
        GlStateManager.translate(0D, 0D, 0.073D); // Just beyond the template's +/-1/16 board face.
        GlStateManager.scale(0.0140625F, -0.0140625F, 0.0140625F);
        GlStateManager.glNormal3f(0F, 0F, -1F);
        if (glowing) {
            GlStateManager.disableLighting();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240F, 240F);
        }
        try {
            for (int i = 0; i < lines.length; i++) {
                if (lines[i] == null || lines[i].getUnformattedText().isEmpty()) continue;
                List<ITextComponent> split = GuiUtilRenderComponents.splitText(FFDSignText.getRenderText(sign, lines[i], back),
                        BlockWaxedHangingSign.TEXT_WIDTH, font, false, true);
                if (split.isEmpty()) continue;
                String text = split.get(0).getFormattedText();
                SignTextRendering.draw(font, text, -font.getStringWidth(text) / 2,
                        (i - 2) * BlockWaxedHangingSign.LINE_HEIGHT, color, glowing, outline);
            }
        } finally {
            if (glowing) {
                int light = sign.getWorld().getCombinedLight(sign.getPos(), 0);
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 0xFFFF, light >>> 16);
                GlStateManager.enableLighting();
            }
            GlStateManager.popMatrix();
        }
    }
}
