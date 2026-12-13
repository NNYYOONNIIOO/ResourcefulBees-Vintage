package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.beecon.BlockBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraftforge.fluids.FluidStack;

public final class RenderBeecon extends TileEntitySpecialRenderer<TileBeecon> {
    @Override public boolean isGlobalRenderer(TileBeecon beecon) { return true; }

    @Override public void render(TileBeecon tile, double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        FluidStack fluid = tile.tank().getFluid();
        if (fluid == null || fluid.amount <= 0) return;
        renderFluid(fluid, x, y, z, fluid.amount / (double) TileBeecon.CAPACITY);
        IBlockState state = tile.getWorld().getBlockState(tile.getPos());
        if (!(state.getBlock() instanceof BlockBeecon) || !state.getValue(BlockBeecon.BEAM)) return;
        HoneyContent.Variant honey = HoneyTransfers.variant(fluid.getFluid());
        int tint = honey != null && honey.definition != null ? honey.definition.liquid.tint.rgb() : 0xFFFFFF;
        float[] rgb = {(tint >> 16 & 255) / 255F, (tint >> 8 & 255) / 255F, (tint & 255) / 255F};
        double scale = Math.max(1D, Math.hypot(x + .5D, z + .5D) / 96D);
        bindTexture(TileEntityBeaconRenderer.TEXTURE_BEACON_BEAM);
        GlStateManager.disableFog();
        TileEntityBeaconRenderer.renderBeamSegment(x, y, z, partialTicks, 1D, Math.floorMod(tile.getWorld().getTotalWorldTime(), 40L),
                0, 2048, rgb, 0.2F * scale, 0.25F * scale);
        GlStateManager.enableFog();
    }

    private void renderFluid(FluidStack fluid, double x, double y, double z, double height) {
        TextureAtlasSprite sprite = LegacyFluidVisuals.sprite(Minecraft.getMinecraft(), fluid);
        if (sprite == null) return;
        bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x, y, z);
            GlStateManager.enableBlend();
            GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            LegacyFluidVisuals.tint(fluid);
            Tessellator tess = Tessellator.getInstance();
            BufferBuilder buf = tess.getBuffer();
            buf.begin(7, DefaultVertexFormats.POSITION_TEX);
            appendFluid(buf, sprite, height);
            tess.draw();
        } finally {
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.disableBlend();
            GlStateManager.popMatrix();
        }
    }

    static void appendFluid(BufferBuilder buf, TextureAtlasSprite sprite, double height) {
        double a = .1D / 16D, b = 1D - a, top = a + height * (1D - 2D * a);
        double span = b - a;
        // The donor crops the still sprite to the box dimensions, anchored at U-min/V-max.
        // U increases with Z on X faces and with X elsewhere; V decreases with Z on caps or Y on walls.
        float u0 = sprite.getMinU(), u1 = sprite.getInterpolatedU(16D * span);
        float v1 = sprite.getMaxV(), capTop = sprite.getInterpolatedV(16D * (1D - span));
        float wallTop = sprite.getInterpolatedV(16D * (1D - (top - a)));
        // Keep the legacy outward winding and blend/draw order; only the UV assignment changes.
        quad(buf, a, top, b, b, top, b, b, top, a, a, top, a, u0, u1, capTop, v1);
        quad(buf, a, a, a, b, a, a, b, a, b, a, a, b, u0, u1, v1, capTop);
        quad(buf, a, top, b, a, top, a, a, a, a, a, a, b, u1, u0, wallTop, v1);
        quad(buf, b, top, a, b, top, b, b, a, b, b, a, a, u0, u1, wallTop, v1);
        quad(buf, a, top, a, b, top, a, b, a, a, a, a, a, u0, u1, wallTop, v1);
        quad(buf, b, top, b, a, top, b, a, a, b, b, a, b, u1, u0, wallTop, v1);
    }

    private static void quad(BufferBuilder buf, double x0, double y0, double z0, double x1, double y1, double z1,
                             double x2, double y2, double z2, double x3, double y3, double z3, float u0, float u1, float v0, float v1) {
        buf.pos(x0, y0, z0).tex(u0, v0).endVertex();
        buf.pos(x1, y1, z1).tex(u1, v0).endVertex();
        buf.pos(x2, y2, z2).tex(u1, v1).endVertex();
        buf.pos(x3, y3, z3).tex(u0, v1).endVertex();
    }
}
