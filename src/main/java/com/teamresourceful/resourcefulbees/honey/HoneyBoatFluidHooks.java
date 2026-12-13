package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import javax.annotation.Nullable;

/** Contextual adapters for vanilla boat checks; never changes a honey block's material. */
public final class HoneyBoatFluidHooks {
    private HoneyBoatFluidHooks() {}

    public static Material material(IBlockState state) {
        return boatableHoney(state) == null ? state.getMaterial() : Material.WATER;
    }

    public static float relativeHeight(IBlockState state, IBlockAccess world, BlockPos pos) {
        BlockHoneyLiquid honey = boatableHoney(state);
        return honey == null ? BlockLiquid.getBlockLiquidHeight(state, world, pos) : honey.surfaceHeight(state, world, pos);
    }

    public static float absoluteHeight(IBlockState state, IBlockAccess world, BlockPos pos) {
        BlockHoneyLiquid honey = boatableHoney(state);
        return honey == null ? BlockLiquid.getLiquidHeight(state, world, pos) : pos.getY() + honey.surfaceHeight(state, world, pos);
    }

    @Nullable
    private static BlockHoneyLiquid boatableHoney(IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof BlockHoneyLiquid && ((BlockHoneyLiquid) block).supportsBoating()) {
            return (BlockHoneyLiquid) block;
        }
        return null;
    }
}
