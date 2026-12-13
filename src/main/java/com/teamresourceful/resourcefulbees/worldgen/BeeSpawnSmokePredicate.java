package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.block.BlockCampfire;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/** LocationPredicate.smokey projected onto the existing Forge/FFD blocks and collision boxes. */
final class BeeSpawnSmokePredicate {
    private static final ResourceLocation CAMPFIRE = new ResourceLocation("farmers_future_delight", "campfire");
    private static final ResourceLocation SOUL_CAMPFIRE = new ResourceLocation("farmers_future_delight", "soul_campfire");
    // CampfireBlock.SHAPE_VIRTUAL_POST = Block.column(4, 0, 16).
    private static final AxisAlignedBB COLUMN = new AxisAlignedBB(0.375, 0, 0.375, 0.625, 1, 0.625);
    private static final double SHAPE_EPSILON = 1.0E-7;

    private BeeSpawnSmokePredicate() {}

    static BiPredicate<World, BlockPos> parse(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("spawnPredicate.smokey must be a boolean");
        }
        boolean expected = value.getAsBoolean();
        // LocationPredicate requires a loaded position for either boolean value.
        return (world, pos) -> world.isValid(pos) && world.isBlockLoaded(pos) && expected == isSmokeyPos(world, pos);
    }

    private static boolean isSmokeyPos(World world, BlockPos pos) {
        AxisAlignedBB post = COLUMN.offset(pos);
        List<AxisAlignedBB> collisions = new ArrayList<>(1);
        for (int distance = 1; distance <= 5; distance++) {
            BlockPos below = pos.down(distance);
            IBlockState state = world.getBlockState(below);
            if (isLitCampfire(world, below, state)) return true;

            // 26.3 reads the state BELOW but calls getCollisionShape at POS, with an empty context.
            // Resolve the legacy state's neighbor-derived properties at its own cell first;
            // enumerate its collision boxes (not the outline or the whole world's collisions) at POS.
            state.getActualState(world, below).addCollisionBoxToList(world, pos, post, collisions, null, true);
            for (AxisAlignedBB box : collisions) {
                if (intersects(post, box)) {
                    BlockPos underneath = below.down();
                    return isLitCampfire(world, underneath, world.getBlockState(underneath));
                }
            }
            collisions.clear();
        }
        return false;
    }

    private static boolean intersects(AxisAlignedBB a, AxisAlignedBB b) {
        // Shapes.joinIsNotEmpty(..., AND): touching faces or empty/degenerate boxes are not smoke blockers.
        return Math.min(a.maxX, b.maxX) - Math.max(a.minX, b.minX) > SHAPE_EPSILON
                && Math.min(a.maxY, b.maxY) - Math.max(a.minY, b.minY) > SHAPE_EPSILON
                && Math.min(a.maxZ, b.maxZ) - Math.max(a.minZ, b.minZ) > SHAPE_EPSILON;
    }

    private static boolean isLitCampfire(World world, BlockPos pos, IBlockState state) {
        // The fixed donor's campfires tag contains only these two backported blocks.
        ResourceLocation id = state.getBlock().getRegistryName();
        return (CAMPFIRE.equals(id) || SOUL_CAMPFIRE.equals(id)) && BlockCampfire.isLit(state, world, pos);
    }
}
