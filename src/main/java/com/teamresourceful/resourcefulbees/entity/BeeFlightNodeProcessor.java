package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.FlyingNodeProcessor;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.block.BlockModernWall;
import xy177.farmersfuturedelight.common.block.BlockPointedDripstone;
import xy177.farmersfuturedelight.common.block.BlockSweetBerryBush;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.util.HashMap;
import java.util.Map;

/** The donor's dry hazard classifications, over the legacy flying evaluator and path-node enum. */
final class BeeFlightNodeProcessor extends FlyingNodeProcessor {
    private static final PathNodeType CAUTIOUS = PathNodeType.DAMAGE_OTHER;
    private static final PathNodeType DAMAGING = PathNodeType.DAMAGE_CACTUS;
    private static final PathNodeType BURNING = PathNodeType.DAMAGE_FIRE;
    private static final ResourceLocation WITHER_ROSE = new ResourceLocation("farmers_future_delight", "wither_rose");
    // Insertion order matters when the 26.3 heap compares equal priorities.
    private static final int[][] OFFSETS = {
            {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0},
            {0, 1, 1}, {-1, 1, 0}, {1, 1, 0}, {0, 1, -1},
            {0, -1, 1}, {-1, -1, 0}, {1, -1, 0}, {0, -1, -1},
            {1, 0, -1}, {1, 0, 1}, {-1, 0, -1}, {-1, 0, 1},
            {1, 1, -1}, {1, 1, 1}, {-1, 1, -1}, {-1, 1, 1},
            {1, -1, -1}, {1, -1, 1}, {-1, -1, -1}, {-1, -1, 1}
    };
    private static final int[] CLEARANCE = clearanceMasks();
    private final Map<BlockPos, PathNodeType> cells = new HashMap<>();
    private float previousCautious, previousFireNeighbor;

    @Override public void init(IBlockAccess blocks, EntityLiving bee) {
        super.init(blocks, bee);
        cells.clear();
        previousCautious = bee.getPathPriority(CAUTIOUS);
        previousFireNeighbor = bee.getPathPriority(PathNodeType.DANGER_FIRE);
        // These two legacy categories represent different maluses in the donor. Scope the
        // aliases to the search; the bee's other goals still use the unmodified Forge priorities.
        bee.setPathPriority(CAUTIOUS, 0.0F);
        bee.setPathPriority(PathNodeType.DANGER_FIRE, PathNodeType.DANGER_FIRE.getPriority());
    }

    @Override public void postProcess() {
        try {
            entity.setPathPriority(CAUTIOUS, previousCautious);
            entity.setPathPriority(PathNodeType.DANGER_FIRE, previousFireNeighbor);
            cells.clear();
        } finally {
            super.postProcess();
        }
    }

    @Override public PathNodeType getPathNodeType(IBlockAccess blocks, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        EntityLiving bee = currentEntity == null ? entity : currentEntity;
        // The normal search samples many of the same cells, with a stationary bee and block view.
        if (blocks != blockaccess || bee == null || bee != entity) return classify(blocks, pos, bee);
        return cells.computeIfAbsent(pos, at -> classify(blocks, at, bee));
    }

    private PathNodeType classify(IBlockAccess blocks, BlockPos pos, EntityLiving bee) {
        PathNodeType type = raw(blocks, pos, blocks.getBlockState(pos).getBlock());
        World world = bee != null ? bee.world : blocks instanceof World ? (World) blocks : null;
        if (type == PathNodeType.OPEN && pos.getY() > FFDHeightHooks.minY(world)) {
            BlockPos belowPos = pos.down();
            Block belowBlock = blocks.getBlockState(belowPos).getBlock();
            PathNodeType below = raw(blocks, belowPos, belowBlock);
            if (below == BURNING || below == PathNodeType.LAVA) return BURNING;
            if (below == CAUTIOUS) return CAUTIOUS;
            if (below == PathNodeType.FENCE) {
                // The exception is the bee's feet cell, not the target cell or the rounded 1.12 position.
                if (bee == null || !belowPos.equals(new BlockPos(bee.posX, bee.posY, bee.posZ))) return PathNodeType.FENCE;
            } else if (below == DAMAGING && !damaging(belowBlock)) {
                return DAMAGING; // Preserve prohibitive legacy hooks on unrelated modded blocks.
            } else if (below != PathNodeType.OPEN && below != PathNodeType.WALKABLE && below != PathNodeType.WATER) {
                type = PathNodeType.WALKABLE;
            }
        }
        return type == PathNodeType.OPEN || type == PathNodeType.WALKABLE ? neighbors(blocks, pos, bee, type) : type;
    }

    private PathNodeType raw(IBlockAccess blocks, BlockPos pos, Block block) {
        if (cautious(block)) return CAUTIOUS;
        if (damaging(block)) return DAMAGING;
        if (block instanceof BlockModernWall) return PathNodeType.FENCE;
        if (block == Blocks.MAGMA) return BURNING;
        PathNodeType legacy = super.getPathNodeTypeRaw(blocks, pos.getX(), pos.getY(), pos.getZ());
        // Don't accidentally make old third-party DAMAGE_OTHER hooks free to enter.
        return legacy == CAUTIOUS ? DAMAGING : legacy;
    }

    private PathNodeType neighbors(IBlockAccess blocks, BlockPos pos, EntityLiving bee, PathNodeType initial) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        // Follow the donor's x/y/z ordering; the first matching hazard wins. The whole
        // center column is skipped. This applies in open air as well as above a floor.
        for (int x = -1; x <= 1; ++x) for (int y = -1; y <= 1; ++y) for (int z = -1; z <= 1; ++z) {
            if (x == 0 && z == 0) continue;
            at.setPos(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
            IBlockState state = blocks.getBlockState(at);
            Block block = state.getBlock();
            if (block == Blocks.AIR) continue;
            if (damaging(block)) return PathNodeType.DANGER_CACTUS;
            if (block == Blocks.FIRE || block == Blocks.MAGMA || state.getMaterial() == Material.LAVA
                    || block.getAiPathNodeType(state, blocks, at, bee) == BURNING) return PathNodeType.DANGER_FIRE;
            if (cautious(block)) return CAUTIOUS;
        }
        // The remaining legacy hooks are outside the matched vanilla/FFD hazards.
        return checkNeighborBlocks(blocks, pos.getX(), pos.getY(), pos.getZ(), initial);
    }

    private static boolean cautious(Block block) {
        // Use the passed block, not FFDBlocks's all-content initializer during vanilla flight.
        return block instanceof BlockPointedDripstone || WITHER_ROSE.equals(block.getRegistryName());
    }

    private static boolean damaging(Block block) {
        return block == Blocks.CACTUS || block instanceof BlockSweetBerryBush;
    }

    @Override public int findPathOptions(PathPoint[] options, PathPoint current, PathPoint target, float maxDistance) {
        int count = 0, passable = 0;
        for (int i = 0; i < OFFSETS.length; ++i) {
            int[] offset = OFFSETS[i];
            PathPoint next = openPoint(current.x + offset[0], current.y + offset[1], current.z + offset[2]);
            if (next == null || next.costMalus < 0.0F) continue;
            // Supporting faces and edges may have a positive cost or already be closed.
            passable |= 1 << i;
            if (!next.visited && (passable & CLEARANCE[i]) == CLEARANCE[i] && next.distanceTo(target) < maxDistance) {
                options[count++] = next;
            }
        }
        return count;
    }

    private static int[] clearanceMasks() {
        int[] masks = new int[OFFSETS.length];
        for (int i = 0; i < OFFSETS.length; ++i) {
            int[] to = OFFSETS[i];
            // A diagonal needs every proper nonempty subset of its moves to be passable.
            for (int j = 0; j < i; ++j) {
                int[] side = OFFSETS[j];
                if ((side[0] == 0 || side[0] == to[0]) && (side[1] == 0 || side[1] == to[1])
                        && (side[2] == 0 || side[2] == to[2])) masks[i] |= 1 << j;
            }
        }
        return masks;
    }
}
