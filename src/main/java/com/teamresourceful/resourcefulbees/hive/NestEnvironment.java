package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.block.BlockCampfire;

import java.util.ArrayList;

final class NestEnvironment {
    private NestEnvironment() {}

    static boolean keepsBeeInside(World world) {
        DimensionType dimension = world.provider.getDimensionType();
        // 26.3 has no bee-rest timeline or weather in the Nether or the End.
        if (dimension == DimensionType.NETHER || dimension == DimensionType.THE_END) return false;
        if (dimension != DimensionType.OVERWORLD) return world.isRaining() || !world.isDaytime();

        // 26.3's Overworld `day` timeline is independent of calculated sky brightness.
        long dayTick = Math.floorMod(world.getWorldTime(), 24000L);
        // Weather's boolean layer takes effect at the first positive rain/thunder weight.
        return (dayTick >= 12542 && dayTick < 23460) || world.getRainStrength(1.0F) > 0.0F;
    }

    static boolean isFireNearby(World world, BlockPos pos) {
        for (BlockPos cursor : BlockPos.getAllInBoxMutable(pos.add(-1, -1, -1), pos.add(1, 1, 1))) {
            if (world.isBlockLoaded(cursor) && world.getBlockState(cursor).getMaterial() == Material.FIRE) return true;
        }
        return false;
    }

    static boolean isSedated(World world, BlockPos pos) {
        for (int distance = 1; distance <= 5; distance++) {
            BlockPos below = pos.down(distance);
            IBlockState state = world.getBlockState(below);
            if (isLitCampfire(world, below, state)) return true;
            AxisAlignedBB column = new AxisAlignedBB(0.375, 0, 0.375, 0.625, 1, 0.625).offset(below);
            ArrayList<AxisAlignedBB> collisions = new ArrayList<>(1);
            state.addCollisionBoxToList(world, below, column, collisions, null, false);
            if (!collisions.isEmpty()) {
                // 26.3 checks directly below the obstruction even on the fifth scan step.
                BlockPos underneath = below.down();
                return isLitCampfire(world, underneath, world.getBlockState(underneath));
            }
        }
        return false;
    }

    private static boolean isLitCampfire(World world, BlockPos pos, IBlockState state) {
        return state.getBlock() instanceof BlockCampfire && BlockCampfire.isLit(state, world, pos);
    }
}
