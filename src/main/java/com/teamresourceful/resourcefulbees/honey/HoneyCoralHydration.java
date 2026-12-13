package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

/** Called only from FFD's solid-coral scan; this does not make honey count as water elsewhere. */
public final class HoneyCoralHydration {
    private HoneyCoralHydration() {}

    public static boolean supportsNeighbor(IBlockAccess access, BlockPos pos) {
        // FFD's containsWater uses this same query, but checks only FluidRegistry.WATER.
        // Contained fluid, not source fluid: flow carries the same registered opt-in.
        Fluid fluid = WaterloggedBlockApi.getContainedFluid(access, pos);
        if (fluid == FluidRegistry.WATER) return true;
        Block block = fluid == null ? null : fluid.getBlock();
        return block instanceof BlockHoneyLiquid && ((BlockHoneyLiquid) block).hydratesFarmland;
    }
}
