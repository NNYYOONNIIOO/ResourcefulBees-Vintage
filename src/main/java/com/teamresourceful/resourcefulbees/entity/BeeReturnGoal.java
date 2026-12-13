package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import javax.annotation.Nullable;

/** Travel to the current hive address. Discovery and admission do not own MOVE. */
final class BeeReturnGoal extends EntityAIBase {
    private static final int SEARCH_RADIUS = 20;
    private static final int LOCATE_COOLDOWN = 200;
    // The donor's adjustedTickDelay(2400) is 1200 updates, not 1200 living ticks.
    private static final int TRAVEL_LIMIT = 1200;
    private final EntityResourcefulBee bee;
    private int nextSearch;
    private int travelTicks;
    @Nullable private Path lastPath;
    private int repeatedPaths;

    BeeReturnGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override public boolean shouldExecute() {
        BlockPos assigned = bee.getHivePos();
        if (assigned == null || bee.hasHome() || !bee.wantsToUseHive() || inEntryRange(assigned)) return false;
        TileEntity hive = getHive(assigned);
        return isKnownHive(hive) && !nearFire(hive);
    }

    @Override public boolean shouldContinueExecuting() { return shouldExecute(); }

    @Override public void startExecuting() {
        travelTicks = 0;
        repeatedPaths = 0;
    }

    @Override public void resetTask() {
        travelTicks = 0;
        repeatedPaths = 0;
        bee.getNavigator().clearPath();
    }

    @Override public void updateTask() {
        BlockPos assigned = bee.getHivePos(); // Re-read: a Dipper order can replace the address while MOVE is owned.
        if (assigned == null || !ResourcefulBeeGoalTasks.isDonorSelectionTick(bee.ticksExisted, bee.getEntityId())) return;
        if (++travelTicks > TRAVEL_LIMIT) {
            // The manual override is a no-op, even when a path is still in progress.
            dropOnTravelFailure();
            return;
        }
        if (!bee.getNavigator().noPath()) return;
        double blocksSq = assigned.distanceSq(beeBlockPos());
        if (blocksSq >= BeeKnownFlowerGoal.DISTANCE_LIMIT_SQ) {
            dropHive(); // The inherited direct drop is not the mode-dependent override.
        } else if (blocksSq >= 16 * 16) {
            BeeKnownFlowerGoal.flyTowards(bee, assigned);
        } else {
            TileEntity hive = getHive(assigned);
            if (!isKnownHive(hive)) return;
            BlockPos entrance = entrance(assigned, hive);
            if (entrance == null || !bee.getNavigator().tryMoveToXYZ(
                    entrance.getX() + 0.5D, entrance.getY() + 0.25D, entrance.getZ() + 0.5D, 1.0D)) {
                dropOnTravelFailure();
                return;
            }
            Path path = bee.getNavigator().getPath();
            if (!reachesDirectApproach(path, assigned, entrance)) {
                // The navigator can install its closest partial route, even if the hive is unreachable.
                dropOnTravelFailure();
            } else if (lastPath != null && path.isSamePath(lastPath)) {
                if (++repeatedPaths > 60) {
                    dropHive(); // A repeated successful path is a direct drop in both modes.
                    repeatedPaths = 0;
                }
            } else lastPath = path;
        }
    }

    private static boolean reachesDirectApproach(@Nullable Path path, BlockPos hive, BlockPos entrance) {
        PathPoint end = path == null ? null : path.getFinalPathPoint();
        if (end == null) return false;
        BlockPos endpoint = new BlockPos(end.x, end.y, end.z);
        // Keep the legacy entrance/upper fallback. Otherwise only reject a definite shortfall:
        // 26.3 may end within two blocks of the hive and 1.12 does not expose Path.canReach().
        return entrance.equals(endpoint) || hive.distanceSq(endpoint) <= 4.0D;
    }

    private void dropOnTravelFailure() {
        // ResourcefulBee overrides dropAndBlacklistHive with plain dropHive, not a blacklist insertion.
        if (!BeeConfig.manualMode) dropHive();
    }

    private void dropHive() {
        bee.setHivePos(null);
        nextSearch = bee.ticksExisted + LOCATE_COOLDOWN;
    }

    final class LocateHive extends EntityAIBase {
        @Override public boolean shouldExecute() {
            return !BeeConfig.manualMode && bee.getHivePos() == null
                    && bee.ticksExisted >= nextSearch && bee.wantsToUseHive();
        }

        @Override public boolean shouldContinueExecuting() { return false; }

        @Override public void startExecuting() {
            nextSearch = bee.ticksExisted + LOCATE_COOLDOWN;
            BlockPos found = findNearest();
            if (found != null) bee.setHivePos(found);
        }
    }

    final class EnterAssignedHive extends EntityAIBase {
        @Override public boolean shouldExecute() {
            BlockPos assigned = bee.getHivePos();
            if (assigned == null || !inEntryRange(assigned) || !bee.wantsToUseHive()) return false;
            TileEntity hive = getHive(assigned);
            if (!isKnownHive(hive) || nearFire(hive)) return false;
            if (hasSpace(hive)) return true;
            bee.setHivePos(null); // A full hive at the entrance is not a travel failure: no locator penalty.
            return false;
        }

        @Override public boolean shouldContinueExecuting() { return false; }

        @Override public void startExecuting() {
            BlockPos assigned = bee.getHivePos();
            TileEntity hive = assigned == null ? null : getHive(assigned);
            if (hive instanceof TileResourcefulNest) ((TileResourcefulNest) hive).tryEnter(bee);
            else if (hive instanceof TileBeeHouse) ((TileBeeHouse) hive).tryEnter(bee);
            else if (hive instanceof TileEntityBeehive) ((TileEntityBeehive) hive).tryEnterHive(bee, bee.hasNectar());
        }
    }

    private boolean inEntryRange(BlockPos assigned) { return assigned.distanceSq(beeBlockPos()) < 4.0D; }

    // 1.12 Entity.getPosition biases Y by +0.5; donor blockPosition floors the actual position.
    private BlockPos beeBlockPos() { return new BlockPos(bee.posX, bee.posY, bee.posZ); }

    static boolean isKnownHive(@Nullable TileEntity hive) {
        return hive != null && !hive.isInvalid()
                && (hive instanceof TileResourcefulNest || hive instanceof TileBeeHouse || hive instanceof TileEntityBeehive);
    }

    private static boolean nearFire(TileEntity hive) {
        return hive instanceof TileResourcefulNest && ((TileResourcefulNest) hive).isFireNearby()
                || hive instanceof TileEntityBeehive && ((TileEntityBeehive) hive).isFireNearby();
    }

    @Nullable
    private BlockPos entrance(BlockPos home, TileEntity hive) {
        IBlockState state = bee.world.getBlockState(home);
        EnumFacing facing = state.getBlock() instanceof BlockResourcefulNest
                ? state.getValue(BlockResourcefulNest.FACING) : state.getBlock() instanceof BlockBeeHouse
                ? state.getValue(BeeHousePart.FACING) : state.getBlock() instanceof BlockBeehive
                ? state.getValue(BlockBeehive.FACING) : null;
        if (facing == null) return null;
        BlockPos entrance = home.offset(facing);
        if (!bee.world.isBlockLoaded(entrance)) return null;
        if (bee.world.getBlockState(entrance).getCollisionBoundingBox(bee.world, entrance) != Block.NULL_AABB) {
            entrance = home.up(hive instanceof TileBeeHouse ? 2 : 1);
        }
        return entrance;
    }

    @Nullable
    private BlockPos findNearest() {
        BlockPos center = beeBlockPos();
        BlockPos nearest = null;
        double closest = SEARCH_RADIUS * SEARCH_RADIUS;
        for (int x = (center.getX() - SEARCH_RADIUS) >> 4; x <= ((center.getX() + SEARCH_RADIUS) >> 4); x++) {
            for (int z = (center.getZ() - SEARCH_RADIUS) >> 4; z <= ((center.getZ() + SEARCH_RADIUS) >> 4); z++) {
                Chunk chunk = bee.world.getChunkProvider().getLoadedChunk(x, z);
                if (chunk == null) continue;
                for (TileEntity tile : chunk.getTileEntityMap().values()) {
                    double distance = center.distanceSq(tile.getPos());
                    if (distance <= closest && (nearest == null || distance < closest)
                            && isKnownHive(tile) && hasSpace(tile)) {
                        nearest = tile.getPos();
                        closest = distance;
                    }
                }
            }
        }
        return nearest;
    }

    @Nullable
    private TileEntity getHive(BlockPos pos) { return bee.world.isBlockLoaded(pos) ? bee.world.getTileEntity(pos) : null; }

    private static boolean hasSpace(TileEntity hive) {
        // Preserve the port nest's fire policy enforced by its storage backend.
        if (hive instanceof TileResourcefulNest) return ((TileResourcefulNest) hive).canEnter();
        if (hive instanceof TileBeeHouse) return ((TileBeeHouse) hive).canEnter();
        return !((TileEntityBeehive) hive).isFullOfBees();
    }
}
