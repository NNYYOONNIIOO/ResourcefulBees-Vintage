package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;

final class LegacyFluidVisuals {
    private LegacyFluidVisuals() {}

    @Nullable static TextureAtlasSprite sprite(Minecraft client, FluidStack stack) {
        ResourceLocation still = stack.getFluid().getStill(stack);
        return still == null ? null : client.getTextureMapBlocks().getAtlasSprite(still.toString());
    }

    static int color(FluidStack stack) {
        HoneyContent.Variant honey = HoneyTransfers.variant(stack.getFluid());
        return honey != null && honey.definition != null ? 0xFF000000 | honey.definition.liquid.tint.rgb() : stack.getFluid().getColor(stack);
    }

    static void tint(FluidStack stack) {
        int argb = color(stack);
        GlStateManager.color((argb >>> 16 & 255) / 255F, (argb >>> 8 & 255) / 255F, (argb & 255) / 255F, (argb >>> 24) / 255F);
    }

    static void drawMeter(Minecraft client, FluidStack stack, int capacity, int left, int top, int width, int height, float z) {
        int pixels = (int) Math.min(height, (long) stack.amount * height / capacity);
        if (pixels <= 0) return;
        TextureAtlasSprite sprite = sprite(client, stack);
        if (sprite == null) return;
        client.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        tint(stack);
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        int right = left + width, bottom = top + height;
        float uRight = sprite.getInterpolatedU(width);
        Tessellator tess = Tessellator.getInstance();
        BufferBuilder buffer = tess.getBuffer();
        buffer.begin(7, DefaultVertexFormats.POSITION_TEX);
        while (pixels > 0) {
            int rows = Math.min(pixels, 16), y = bottom - rows;
            float vTop = sprite.getInterpolatedV(16 - rows);
            buffer.pos(left, bottom, z).tex(sprite.getMinU(), sprite.getMaxV()).endVertex();
            buffer.pos(right, bottom, z).tex(uRight, sprite.getMaxV()).endVertex();
            buffer.pos(right, y, z).tex(uRight, vTop).endVertex();
            buffer.pos(left, y, z).tex(sprite.getMinU(), vTop).endVertex();
            bottom = y;
            pixels -= rows;
        }
        tess.draw();
        GlStateManager.disableBlend();
        GlStateManager.color(1, 1, 1, 1);
    }
}
