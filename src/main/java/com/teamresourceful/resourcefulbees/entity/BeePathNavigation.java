package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathFinder;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;
import net.minecraftforge.fluids.IFluidBlock;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Resourceful-bee waypoint following; native FFD bees keep their original navigator. */
final class BeePathNavigation extends PathNavigateFlying {
    private static final int STUCK_CHECK_INTERVAL = 100;
    private final EntityResourcefulBee bee;
    private BeeFlightPathFinder finder;
    @Nullable private BlockPos routeTarget;
    private int routeReach;
    private long lastRecompute;
    private int lastStuckCheck;
    private Vec3d lastStuckPosition = Vec3d.ZERO;
    private boolean stuck;
    private BlockPos timedWaypoint = BlockPos.ORIGIN;
    private long timeAtWaypoints, lastTimeoutCheck;
    private double waypointTimeLimit;

    BeePathNavigation(EntityResourcefulBee bee, World world) {
        super(bee, world);
        this.bee = bee;
        BeeFlightWorldUpdates.install(world);
    }

    @Override public void onUpdateNavigation() {
        // Park the initial path while the pollination goal owns movement, including address-only entity visits.
        if (!bee.isPollinating()) super.onUpdateNavigation();
    }

    @Override protected PathFinder getPathFinder() {
        nodeProcessor = new BeeFlightNodeProcessor();
        return finder = new BeeFlightPathFinder(nodeProcessor);
    }

    @Nullable
    @Override public Path getPathToPos(BlockPos goal) {
        return getPathWithin(goal, 0);
    }

    static boolean moveToWanderTarget(PathNavigate navigation, BlockPos goal) {
        Path path = navigation instanceof BeePathNavigation
                ? ((BeePathNavigation) navigation).getPathWithin(goal, 1) : navigation.getPathToPos(goal);
        return navigation.setPath(path, 1.0D);
    }

    @Nullable
    Path getPathWithin(BlockPos goal, int reach) {
        // The start has a lower bound, but the donor allows route nodes beyond the build limits.
        if (entity.posY < FFDHeightHooks.minY(world) || !canNavigate()) return null;
        if (!noPath() && goal.equals(routeTarget)) return currentPath;

        float range = getPathSearchRange();
        int radius = (int) (range + 8.0F);
        BlockPos origin = new BlockPos(entity);
        world.profiler.startSection("pathfind");
        try {
            ChunkCache blocks = new ChunkCache(world, origin.add(-radius, -radius, -radius), origin.add(radius, radius, radius), 0);
            Path path = finder.findPath(blocks, entity, goal, range, reach);
            // A failed search or a cached path must not reset a pending waypoint timeout.
            if (path != null) {
                routeTarget = goal.toImmutable();
                routeReach = reach;
                resetStuckTimeout();
            }
            return path;
        } finally {
            world.profiler.endSection();
        }
    }

    boolean shouldRecomputePath(BlockPos changedPos) {
        if (tryUpdatePath || noPath() || currentPath.getCurrentPathLength() == 0) return false;
        PathPoint end = currentPath.getFinalPathPoint();
        double remaining = currentPath.getCurrentPathLength() - currentPath.getCurrentPathIndex();
        return changedPos.distanceSqToCenter((end.x + entity.posX) / 2.0D,
                (end.y + entity.posY) / 2.0D, (end.z + entity.posZ) / 2.0D) < remaining * remaining;
    }

    @Override public void updatePath() {
        long now = world.getTotalWorldTime();
        if (now - lastRecompute <= 20L || !canNavigate()) {
            tryUpdatePath = true;
        } else if (routeTarget != null) {
            // Defer while the bee is a passenger; clearing now would lose the pending route.
            clearPath();
            currentPath = getPathWithin(routeTarget, routeReach);
            lastRecompute = now;
            tryUpdatePath = false;
        }
    }

    @Override public boolean setPath(@Nullable Path path, double speedIn) {
        if (path == null) {
            clearPath();
            return false;
        }
        if (!path.isSamePath(currentPath)) currentPath = path;
        if (noPath()) return false;
        removeSunnyPath();
        if (currentPath.getCurrentPathLength() <= 0) return false;
        speed = speedIn;
        lastStuckCheck = totalTicks;
        lastStuckPosition = getEntityPosition();
        return true;
    }

    @Override protected void pathFollow() {
        Vec3d position = getEntityPosition();
        int index = currentPath.getCurrentPathIndex();
        PathPoint waypoint = currentPath.getPathPointFromIndex(index);
        Vec3d offset = bottomCenter(waypoint).subtract(position);
        maxDistanceToWaypoint = entity.width > 0.75F ? entity.width / 2.0F : 0.75F - entity.width / 2.0F;
        boolean reached = Math.abs(offset.x) < maxDistanceToWaypoint && Math.abs(offset.z) < maxDistanceToWaypoint
                && Math.abs(offset.y) < 1.0D;
        // Unlike 1.12 flying navigation, 26.3 does not jump to the end of every same-Y
        // run of nodes. A tick may advance only the active waypoint, even in open air.
        if (reached || mayAdvance(position, offset, index, waypoint.nodeType)) currentPath.incrementPathIndex();
        checkForStuck(position);
    }

    @Override protected void checkForStuck(Vec3d position) {
        float moveSpeed = entity.getAIMoveSpeed();
        if (totalTicks - lastStuckCheck > STUCK_CHECK_INTERVAL) {
            float scaledSpeed = moveSpeed >= 1.0F ? moveSpeed : moveSpeed * moveSpeed;
            float distance = scaledSpeed * STUCK_CHECK_INTERVAL * 0.25F;
            stuck = position.squareDistanceTo(lastStuckPosition) < distance * distance;
            if (stuck) clearPath();
            lastStuckCheck = totalTicks;
            lastStuckPosition = position;
        }

        if (noPath()) return;
        PathPoint next = currentPath.getPathPointFromIndex(currentPath.getCurrentPathIndex());
        long now = world.getTotalWorldTime();
        if (next.x == timedWaypoint.getX() && next.y == timedWaypoint.getY() && next.z == timedWaypoint.getZ()) {
            timeAtWaypoints += now - lastTimeoutCheck;
        } else {
            // The donor updates the limit on a node change but keeps the time already spent.
            timedWaypoint = new BlockPos(next.x, next.y, next.z);
            waypointTimeLimit = moveSpeed > 0.0F ? position.distanceTo(bottomCenter(next)) / moveSpeed * 20.0D : 0.0D;
        }
        if (waypointTimeLimit > 0.0D && timeAtWaypoints > waypointTimeLimit * 3.0D) {
            resetStuckTimeout();
            clearPath();
        }
        lastTimeoutCheck = now;
    }

    boolean isStuck() {
        return stuck;
    }

    private void resetStuckTimeout() {
        timedWaypoint = BlockPos.ORIGIN;
        timeAtWaypoints = 0L;
        waypointTimeLimit = 0.0D;
        stuck = false;
    }

    private boolean mayAdvance(Vec3d position, Vec3d offset, int index, PathNodeType type) {
        if (index + 1 >= currentPath.getCurrentPathLength() || type == PathNodeType.DANGER_FIRE
                || type == PathNodeType.DANGER_CACTUS || type == PathNodeType.DANGER_OTHER) return false;
        double distance = offset.lengthSquared();
        if (distance >= 4.0D) return false;
        if (clearToWaypoint(position, currentPath.getVectorFromIndex(entity, index))) return true;
        Vec3d next = bottomCenter(currentPath.getPathPointFromIndex(index + 1)).subtract(position);
        double nextDistance = next.lengthSquared();
        // A negative dot product of the normalized directions has the same sign as this
        // product unless a direction is so small that modern Vec3.normalize returns zero.
        return (nextDistance < distance || distance < 0.5D) && distance >= 1.0E-10D
                && nextDistance >= 1.0E-10D && offset.dotProduct(next) < 0.0D;
    }

    private static Vec3d bottomCenter(PathPoint waypoint) {
        return new Vec3d(waypoint.x + 0.5D, waypoint.y, waypoint.z + 0.5D);
    }

    private boolean clearToWaypoint(Vec3d start, Vec3d feet) {
        Vec3d end = feet.addVector(0.0D, entity.height * 0.5D, 0.0D);
        if (start.equals(end)) return true;
        Vec3d extension = end.subtract(start).scale(1.0E-7D);
        Vec3d from = start.subtract(extension), to = end.add(extension), ray = to.subtract(from);
        int x = MathHelper.floor(from.x), y = MathHelper.floor(from.y), z = MathHelper.floor(from.z);
        int stepX = (int) Math.signum(ray.x), stepY = (int) Math.signum(ray.y), stepZ = (int) Math.signum(ray.z);
        double dx = stepX == 0 ? Double.POSITIVE_INFINITY : stepX / ray.x;
        double dy = stepY == 0 ? Double.POSITIVE_INFINITY : stepY / ray.y;
        double dz = stepZ == 0 ? Double.POSITIVE_INFINITY : stepZ / ray.z;
        double tx = timeToBoundary(from.x, x, stepX, dx);
        double ty = timeToBoundary(from.y, y, stepY, dy);
        double tz = timeToBoundary(from.z, z, stepZ, dz);
        // The Vec3d overload is absent on the dedicated side of stock Forge 1.12.2.
        AxisAlignedBB hull = new AxisAlignedBB(start.x, start.y, start.z, end.x, end.y, end.z).grow(1.0E-7D);
        List<AxisAlignedBB> boxes = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Like 26.3 COLLIDER + ANY fluid, clip the short ray against just the visited voxels.
        // 1.12's ordinary selection ray can hit non-colliding blocks and miss flowing liquid.
        while (true) {
            pos.setPos(x, y, z);
            if (!world.isBlockLoaded(pos)) return false;
            IBlockState state = world.getBlockState(pos);
            if (state.getBlock() != Blocks.AIR) {
                boxes.clear();
                state.addCollisionBoxToList(world, pos, hull, boxes, entity, false);
                for (AxisAlignedBB box : boxes) if (intersects(box, start, end)) return false;
                AxisAlignedBB fluid = fluidBounds(state, pos);
                if (fluid != null && intersects(fluid, start, end)) return false;
            }
            if (tx > 1.0D && ty > 1.0D && tz > 1.0D) return true;
            if (tx < ty && tx < tz) { x += stepX; tx += dx; }
            else if (ty < tz) { y += stepY; ty += dy; }
            else { z += stepZ; tz += dz; }
        }
    }

    private static double timeToBoundary(double value, int cell, int step, double interval) {
        if (step == 0) return Double.POSITIVE_INFINITY;
        return interval * (step > 0 ? cell + 1 - value : value - cell);
    }

    private AxisAlignedBB fluidBounds(IBlockState state, BlockPos pos) {
        Block block = state.getBlock();
        float fill;
        if (block instanceof IFluidBlock) fill = ((IFluidBlock) block).getFilledPercentage(world, pos);
        else if (state.getMaterial().isLiquid()) fill = block.getBlockLiquidHeight(world, pos, state, state.getMaterial());
        else return null;
        if (!Float.isFinite(fill) || fill == 0.0F) return null;
        double bottom = fill < 0.0F ? Math.max(0.0F, 1.0F + fill) : 0.0D;
        double top = fill < 0.0F ? 1.0D : Math.min(1.0F, fill);
        return new AxisAlignedBB(0, bottom, 0, 1, top, 1).offset(pos);
    }

    private static boolean intersects(AxisAlignedBB box, Vec3d start, Vec3d end) {
        // Touching a face at t=0 while moving *away* is not an obstruction.
        if (box.contains(start.add(end.subtract(start).scale(0.001D)))) return true;
        RayTraceResult hit = box.calculateIntercept(start, end);
        return hit != null && hit.hitVec.squareDistanceTo(start) > 1.0E-14D;
    }
}
