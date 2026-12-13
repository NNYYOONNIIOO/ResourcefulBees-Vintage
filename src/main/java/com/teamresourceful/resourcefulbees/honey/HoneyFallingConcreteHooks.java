package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.BlockFalling;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/** Hooks local to EntityFallingBlock; no liquid-material or global ray-trace changes. */
public final class HoneyFallingConcreteHooks {
    private HoneyFallingConcreteHooks() {}

    public static boolean canHydrate(IBlockState state) {
        return state.getBlock() instanceof BlockHoneyLiquid
                ? ((BlockHoneyLiquid) state.getBlock()).hydratesFarmland
                : state.getMaterial() == Material.WATER;
    }

    @Nullable
    public static RayTraceResult clipSources(World world, Vec3d start, Vec3d end, boolean stopOnLiquid) {
        Vec3d cursor = start;
        // Preserve 2859's first block or fluid source (classic fluid LEVEL=0). Retry only
        // if a honey cell's full selection box reported a hit above its actual source shape.
        for (int remaining = 200; remaining >= 0; remaining--) {
            RayTraceResult hit = world.rayTraceBlocks(cursor, end, stopOnLiquid);
            if (hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK) return hit;
            BlockPos pos = hit.getBlockPos();
            IBlockState state = world.getBlockState(pos);
            if (!(state.getBlock() instanceof BlockHoneyLiquid)) return hit;

            AxisAlignedBB cell = new AxisAlignedBB(pos);
            double height = world.getBlockState(pos.up()).getBlock() == state.getBlock() ? 1D : 8F / 9F;
            AxisAlignedBB fluid = cell.setMaxY(pos.getY() + height);
            if (fluid.contains(cursor) || fluid.calculateIntercept(cursor, end) != null) return hit;

            // Reverse the segment to find the far face of the missed cell, then step just
            // outside it on the same trajectory. Do not retry past a genuinely hit dry source.
            if (new BlockPos(end).equals(pos)) return null;
            RayTraceResult exit = cell.calculateIntercept(end, cursor);
            if (exit == null || exit.hitVec.equals(end)) return null;
            Vec3d at = exit.hitVec;
            cursor = new Vec3d(Math.nextAfter(at.x, end.x), Math.nextAfter(at.y, end.y), Math.nextAfter(at.z, end.z));
            if (new BlockPos(cursor).equals(pos)) return null;
        }
        return null;
    }

    public static void onEndFalling(BlockFalling block, World world, BlockPos pos, IBlockState powder, IBlockState replaced) {
        // 1.12's powder callback hardens on ANY replaced liquid after an ordinary landing.
        // Preserve it for water and other blocks, but honor the RB definition for our own honey.
        if (block != Blocks.CONCRETE_POWDER || !(replaced.getBlock() instanceof BlockHoneyLiquid) || canHydrate(replaced)) {
            block.onEndFalling(world, pos, powder, replaced);
        }
    }
}
