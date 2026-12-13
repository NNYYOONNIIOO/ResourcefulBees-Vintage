package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.client.registry.ClientRegistry;

public final class RenderSolidificationFluid extends TileEntitySpecialRenderer<TileSolidificationChamber> {
    public static void register() { ClientRegistry.bindTileEntitySpecialRenderer(TileSolidificationChamber.class, new RenderSolidificationFluid()); }

    @Override public void render(TileSolidificationChamber chamber, double x, double y, double z, float ticks, int crack, float alpha) {
        FluidStack stack = chamber.tank().getFluid();
        if (stack == null || stack.amount <= 0) return;
        TextureAtlasSprite sprite = LegacyFluidVisuals.sprite(Minecraft.getMinecraft(), stack);
        if (sprite == null) return;
        double height = stack.amount / (double) TileSolidificationChamber.CAPACITY * 0.6245D;
        bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        LegacyFluidVisuals.tint(stack);
        GlStateManager.disableCull();
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        try {
            Tessellator tess = Tessellator.getInstance();
            BufferBuilder buffer = tess.getBuffer();
            buffer.begin(7, DefaultVertexFormats.POSITION_TEX);
            for (EnumFacing side : EnumFacing.values()) face(buffer, sprite, side, x + 0.19D, y + 0.34375D, z + 0.19D, height);
            tess.draw();
        } finally {
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.enableCull();
            GlStateManager.disableBlend();
        }
    }

    private static void face(BufferBuilder buffer, TextureAtlasSprite sprite, EnumFacing side, double x, double y, double z, double height) {
        final double width = 0.61D;
        double up = side.getAxis() == EnumFacing.Axis.Y ? width : height;
        double offset = side.getAxisDirection() == EnumFacing.AxisDirection.NEGATIVE ? 0
                : side.getAxis() == EnumFacing.Axis.Y ? height : width;
        double u0 = sprite.getMinU(), u1 = sprite.getInterpolatedU(width * 16);
        double v0 = sprite.getMaxV(), v1 = sprite.getInterpolatedV((1 - up) * 16);
        for (int i = 0; i < 4; i++) {
            boolean right = i >= 2, top = i == 1 || i == 2;
            double a = right ? width : 0, b = top ? up : 0;
            switch (side.getAxis()) {
                case X: buffer.pos(x + offset, y + b, z + a); break;
                case Y: buffer.pos(x + a, y + offset, z + b); break;
                case Z: buffer.pos(x + a, y + b, z + offset); break;
            }
            buffer.tex(right ? u1 : u0, top ? v1 : v0).endVertex();
        }
    }
}
