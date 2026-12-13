package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;

/** Extends only BlockReed's soil-neighbor water predicate, not the fluid's material. */
public final class HoneyReedHydration {
    private HoneyReedHydration() {}

    public static boolean isSupportingLiquid(IBlockState neighbor) {
        if (neighbor.getMaterial() == Material.WATER) return true;
        Block block = neighbor.getBlock();
        return block instanceof BlockHoneyLiquid && ((BlockHoneyLiquid) block).hydratesFarmland;
    }
}
