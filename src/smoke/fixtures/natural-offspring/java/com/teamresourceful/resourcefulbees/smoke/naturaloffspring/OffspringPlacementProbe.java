package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.MoverType;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.GetCollisionBoxesEvent;

import java.util.ArrayList;
import java.util.List;

/** Captures actual proposed, replacement, pre-join and first-tick states without calling movement. */
final class OffspringPlacementProbe {
    static final BlockPos PARENT = new BlockPos(8, 8, 9);
    static final double Y = PARENT.getY(), X = PARENT.getX() + 0.5D, Z = PARENT.getZ() + 0.5D;
    static final double YAW = 37.0D, PITCH = -19.0D;
    static final int WALL_X = 7;

    enum Site { OPEN_ORIGIN, OPEN_REPLACEMENT, WALL_REPLACEMENT, CORNER_REPLACEMENT, BLOCKED_PARENT }

    final Site site;
    final Observation observation = new Observation();
    private final List<BlockPos> obstacles = new ArrayList<>();

    OffspringPlacementProbe(Site site, WorldServer world) {
        this.site = site;
        // Keep the whole Forge 32-block entity-tick neighborhood loaded.
        for (int cx = -3; cx <= 3; cx++) {
            for (int cz = -3; cz <= 3; cz++) world.getChunkFromChunkCoords(cx, cz);
        }
        if (site == Site.OPEN_ORIGIN) {
            // The modern fixture removes this entire flat ground prism, not just the starting shaft.
            // Otherwise the broad-phase collision list contains harmless but non-matching ground boxes.
            for (int x = -1; x <= 10; x++) {
                for (int z = -1; z <= 10; z++) {
                    for (int y = 0; y <= 3; y++) world.setBlockState(new BlockPos(x, y, z), Blocks.AIR.getDefaultState(), 2);
                }
            }
        }
    }

    static void openConstructorOrigin(WorldServer world) {
        // Match the pinned GameTest's open start, not 1.12 flat terrain's bedrock/dirt at (0,0,0).
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 0; z++) {
                for (int y = 0; y <= PARENT.getY() + 1; y++) {
                    world.setBlockState(new BlockPos(x, y, z), Blocks.AIR.getDefaultState(), 2);
                }
            }
        }
    }

    boolean replacesChild() { return site != Site.OPEN_ORIGIN && site != Site.BLOCKED_PARENT; }

    void propose(WorldServer world, Entity initiator, EntityAgeable original, EntityAgeable selected) {
        observation.parent = new Pose(initiator);
        observation.original = new Pose(original);
        if (replacesChild()) selected.setLocationAndAngles(1D, 0D, 0D, (float) YAW, (float) PITCH);
        observation.selected = new Pose(selected);
        if (site == Site.WALL_REPLACEMENT) {
            // Span both initial and final Z. This case has no horizontal-axis ordering ambiguity.
            for (int z = -1; z <= 10; z++) obstacles.add(new BlockPos(WALL_X, PARENT.getY(), z));
        } else if (site == Site.CORNER_REPLACEMENT) {
            obstacles.add(new BlockPos(1, PARENT.getY(), 1));
        } else if (site == Site.BLOCKED_PARENT) {
            obstacles.add(PARENT);
        }
        for (BlockPos pos : obstacles) {
            observation.blocks.add(new int[]{pos.getX(), pos.getY(), pos.getZ()});
            if (!world.isAirBlock(pos) || !world.setBlockState(pos, Blocks.STONE.getDefaultState(), 2)) {
                throw new IllegalStateException("Placement obstacle is not an isolated air block: " + pos);
            }
        }
    }

    void collisionQuery(GetCollisionBoxesEvent event) {
        if (observation.join == null) {
            observation.sweeps++;
            observation.sweepCollisionBoxes = event.getCollisionBoxesList().size();
        }
    }

    void join(EntityJoinWorldEvent event) {
        observation.joinAttempts++;
        observation.joinInitiallyCancelled |= event.isCanceled();
        observation.join = new Pose(event.getEntity());
    }

    void firstTick(EntityAgeable child) {
        if (observation.firstTick == null) observation.firstTick = new Pose(child);
    }

    void verifyUnscopedMove(EntityAgeable control) {
        if (site != Site.CORNER_REPLACEMENT) return;
        control.setGrowingAge(-24000);
        control.setLocationAndAngles(1D, 0D, 0D, (float) YAW, (float) PITCH);
        control.move(MoverType.SELF, observation.parent.x, observation.parent.y, observation.parent.z);
        observation.unscoped = new Pose(control);
    }

    void clearObstacles(WorldServer world) {
        for (BlockPos pos : obstacles) world.setBlockState(pos, Blocks.AIR.getDefaultState(), 2);
    }

    private static final class Pose {
        final double x, y, z, minX, minY, minZ, maxX, maxY, maxZ;
        final float yaw, pitch;
        final int ticks;
        final boolean horizontalCollision, verticalCollision, onGround, added;

        Pose(Entity entity) {
            x = entity.posX;
            y = entity.posY;
            z = entity.posZ;
            yaw = entity.rotationYaw;
            pitch = entity.rotationPitch;
            ticks = entity.ticksExisted;
            horizontalCollision = entity.collidedHorizontally;
            verticalCollision = entity.collidedVertically;
            onGround = entity.onGround;
            added = entity.isAddedToWorld();
            AxisAlignedBB box = entity.getEntityBoundingBox();
            minX = box.minX;
            minY = box.minY;
            minZ = box.minZ;
            maxX = box.maxX;
            maxY = box.maxY;
            maxZ = box.maxZ;
        }
    }

    static final class Observation {
        Pose parent, original, selected, join, firstTick, unscoped;
        int joinAttempts, sweeps, sweepCollisionBoxes;
        final List<int[]> blocks = new ArrayList<>();
        boolean joinInitiallyCancelled;
    }
}
