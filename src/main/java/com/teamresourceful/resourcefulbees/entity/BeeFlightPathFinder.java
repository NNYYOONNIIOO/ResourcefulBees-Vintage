package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathFinder;
import net.minecraft.pathfinding.PathHeap;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;

import javax.annotation.Nullable;

/** 26.3 search ordering for resource bees, over 1.12 path nodes. */
final class BeeFlightPathFinder extends PathFinder {
    private static final float HEURISTIC_WEIGHT = 1.5F;
    private final NodeProcessor nodes;

    BeeFlightPathFinder(NodeProcessor nodes) {
        super(nodes);
        this.nodes = nodes;
    }

    @Nullable
    @Override public Path findPath(IBlockAccess blocks, EntityLiving bee, BlockPos goal, float range) {
        return findPath(blocks, bee, goal, range, 0);
    }

    @Nullable
    Path findPath(IBlockAccess blocks, EntityLiving bee, BlockPos goal, float range, int reach) {
        return plan(blocks, bee, goal.getX() + 0.5D, goal.getY() + 0.5D, goal.getZ() + 0.5D, range, reach);
    }

    @Nullable
    @Override public Path findPath(IBlockAccess blocks, EntityLiving bee, Entity goal, float range) {
        return plan(blocks, bee, goal.posX, goal.getEntityBoundingBox().minY, goal.posZ, range, 0);
    }

    @Nullable
    private Path plan(IBlockAccess blocks, EntityLiving bee, double x, double y, double z, float range, int reach) {
        // The 26.3 navigator sets its initial search budget from base FOLLOW_RANGE * 16.
        int visitLimit = MathHelper.floor(bee.getEntityAttribute(SharedMonsterAttributes.FOLLOW_RANGE).getBaseValue() * 16.0D);
        nodes.init(blocks, bee);
        try {
            PathPoint start = nodes.getStart();
            if (start == null) return null;
            return search(nodes, start, nodes.getPathPointToCoords(x, y, z), range, reach, visitLimit);
        } finally {
            nodes.postProcess();
        }
    }

    @Nullable
    static Path search(NodeProcessor nodes, PathPoint start, PathPoint goal, float range, int reach, int visitLimit) {
        // 1.12's heap uses the same ordering for equal priorities as the pinned BinaryHeap.
        PathHeap open = new PathHeap();
        PathPoint[] neighbors = new PathPoint[32];
        start.totalPathDistance = 0.0F;
        start.distanceToNext = start.distanceTo(goal);
        start.distanceToTarget = start.distanceToNext;
        open.addPoint(start);
        PathPoint best = start;
        float remaining = start.distanceToNext;
        for (int visited = 1; visited < visitLimit && !open.isPathEmpty(); visited++) {
            PathPoint current = open.dequeue();
            current.visited = true;
            if (reach == 0 ? current.equals(goal)
                    : Math.abs(current.x - goal.x) + Math.abs(current.y - goal.y) + Math.abs(current.z - goal.z) <= reach) {
                // A node within reach ends the search. The donor reconstructs from the best
                // discovered node, which can be closer than the one just dequeued.
                return pathFrom(start, reach == 0 ? current : best, reach);
            }
            if (current.distanceTo(start) >= range) continue;
            // 26.3 limits distance from the start and walked distance, not the distance
            // from each neighbor to the target. Keep FFD's node/diagonal filter for now.
            int count = nodes.findPathOptions(neighbors, current, goal, Float.POSITIVE_INFINITY);
            for (int i = 0; i < count; i++) {
                PathPoint next = neighbors[i];
                float length = current.distanceTo(next);
                next.distanceFromOrigin = current.distanceFromOrigin + length;
                float g = current.totalPathDistance + length + next.costMalus;
                if (next.distanceFromOrigin >= range || next.isAssigned() && g >= next.totalPathDistance) continue;
                next.previous = current;
                next.cost = length + next.costMalus;
                next.totalPathDistance = g;
                float h = next.distanceTo(goal);
                if (h < remaining) {
                    remaining = h;
                    best = next;
                }
                next.distanceToNext = HEURISTIC_WEIGHT * h;
                float f = g + next.distanceToNext;
                if (next.isAssigned()) open.changeDistance(next, f);
                else {
                    next.distanceToTarget = f;
                    open.addPoint(next);
                }
            }
        }
        return pathFrom(start, best, reach);
    }

    @Nullable
    private static Path pathFrom(PathPoint start, PathPoint end, int reach) {
        // A one-node wander path is installed even if it is a partial route. Keep the old
        // null/no-movement convention only for callers using the legacy exact-target API.
        if (reach == 0 && end == start) return null;
        int size = 0;
        for (PathPoint node = end; node != null; node = node.previous) size++;
        PathPoint[] points = new PathPoint[size];
        for (PathPoint node = end; node != null; node = node.previous) points[--size] = node;
        return new Path(points);
    }
}
