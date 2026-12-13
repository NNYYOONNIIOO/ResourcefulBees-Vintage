package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.model.animation.FastTESR;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;

/** Renders the synced honey inside the original generator window. */
public final class RenderHoneyGenerator extends FastTESR<TileHoneyGenerator> {
    // Original NORTH window: [10, 5, 0] to [16, 13, 12], inset by 0.1 model pixels.
    private static final double INSET = 0.1D / 16;
    private static final double MIN_X = 10D / 16 + INSET;
    private static final double MIN_Y = 5D / 16 + INSET;
    private static final double MIN_Z = INSET;
    private static final double MAX_X = 1 - INSET;
    private static final double MAX_Y = 13D / 16 - INSET;
    private static final double MAX_Z = 12D / 16 - INSET;

    @Override public void renderTileEntityFast(TileHoneyGenerator tile, double x, double y, double z, float partialTicks,
                                                int destroyStage, float alpha, BufferBuilder buffer) {
        World world = tile.getWorld();
        if (world == null || destroyStage >= 0) return;
        FluidStack fluid = tile.tank().getFluid();
        if (fluid == null || fluid.amount <= 0) return;
        IBlockState state = world.getBlockState(tile.getPos());
        if (!(state.getBlock() instanceof BlockHoneyGenerator)) return;
        AxisAlignedBB bounds = fluidBounds(state.getValue(BlockHoneyGenerator.FACING), fluid.amount, tile.tank().getCapacity());
        if (bounds == null) return;

        Minecraft client = Minecraft.getMinecraft();
        TextureAtlasSprite sprite = LegacyFluidVisuals.sprite(client, fluid);
        if (sprite == null || sprite == client.getTextureMapBlocks().getMissingSprite()) return;
        int color = LegacyFluidVisuals.color(fluid);
        int light = world.getCombinedLight(tile.getPos(), 0);
        AxisAlignedBB box = bounds.offset(x, y, z);
        for (EnumFacing face : EnumFacing.values()) appendFace(buffer, sprite, face, bounds, box, color, light);
    }

    @Nullable static AxisAlignedBB fluidBounds(EnumFacing facing, int amount, int capacity) {
        if (amount <= 0 || capacity <= 0) return null;
        double top = MIN_Y + (MAX_Y - MIN_Y) * Math.min(1F, amount / (float) capacity);
        switch (facing) {
            case NORTH: return new AxisAlignedBB(MIN_X, MIN_Y, MIN_Z, MAX_X, top, MAX_Z);
            case EAST: return new AxisAlignedBB(1 - MAX_Z, MIN_Y, MIN_X, 1 - MIN_Z, top, MAX_X);
            case SOUTH: return new AxisAlignedBB(1 - MAX_X, MIN_Y, 1 - MAX_Z, 1 - MIN_X, top, 1 - MIN_Z);
            case WEST: return new AxisAlignedBB(MIN_Z, MIN_Y, 1 - MAX_X, MAX_Z, top, 1 - MIN_X);
            default: throw new IllegalArgumentException("Non-horizontal honey generator facing: " + facing);
        }
    }

    private static void appendFace(BufferBuilder buffer, TextureAtlasSprite sprite, EnumFacing side, AxisAlignedBB size,
                                   AxisAlignedBB box, int color, int light) {
        // Upstream crops, rather than stretches, the still sprite to each face's dimensions.
        EnumFacing.Axis axis = side.getAxis();
        double width = axis == EnumFacing.Axis.X ? size.maxZ - size.minZ : size.maxX - size.minX;
        double height = axis == EnumFacing.Axis.Y ? size.maxZ - size.minZ : size.maxY - size.minY;
        float uMax = sprite.getInterpolatedU(width * 16);
        float vMin = sprite.getInterpolatedV((1 - height) * 16);
        boolean positive = side.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE;
        // The Forge translucent batch has culling disabled, so one quad is visible from both sides.
        for (int i = 0; i < 4; i++) {
            boolean right = i >= 2;
            boolean top = i == 1 || i == 2;
            switch (axis) {
                case X: buffer.pos(positive ? box.maxX : box.minX, top ? box.maxY : box.minY, right ? box.maxZ : box.minZ); break;
                case Y: buffer.pos(right ? box.maxX : box.minX, positive ? box.maxY : box.minY, top ? box.maxZ : box.minZ); break;
                case Z: buffer.pos(right ? box.maxX : box.minX, top ? box.maxY : box.minY, positive ? box.maxZ : box.minZ); break;
            }
            buffer.color((color >>> 16) & 255, (color >>> 8) & 255, color & 255, color >>> 24)
                    .tex(right ? uMax : sprite.getMinU(), top ? vMin : sprite.getMaxV())
                    .lightmap(light >>> 16, light & 65535).endVertex();
        }
    }
}
