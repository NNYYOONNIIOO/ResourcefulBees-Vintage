package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class CourierFlightPathTest {
    @Test public void courierUsesTheBeePlannerForLongRouteLegs() throws Exception {
        Field pathFinder = CourierFlightPath.class.getDeclaredField("pathFinder");
        assertSame(BeeFlightPathFinder.class, pathFinder.getType());
    }

    @Test public void longRouteSearchKeepsTheTrueEndpointAndReturnsAReachablePartialLeg() {
        PathPoint start = point(0), one = point(1), two = point(2), three = point(3), four = point(4);
        PathPoint endpoint = point(20);
        Edges edges = new Edges(endpoint);
        edges.add(start, one);
        edges.add(one, two);
        edges.add(two, three);
        edges.add(three, four);

        Path partial = BeeFlightPathFinder.search(edges, start, endpoint, 3.5F, 0, 256);

        assertSame("planner must receive the route endpoint, not a synthetic waypoint", endpoint, edges.lastGoal);
        assertEquals(4, partial.getCurrentPathLength());
        assertSame(start, partial.getPathPointFromIndex(0));
        assertSame(three, partial.getFinalPathPoint());
    }

    private static PathPoint point(int x) { return new PathPoint(x, 1, 0); }

    private static final class Edges extends NodeProcessor {
        private final PathPoint expectedGoal;
        private final Map<PathPoint, PathPoint[]> edges = new HashMap<>();
        private PathPoint lastGoal;

        Edges(PathPoint expectedGoal) { this.expectedGoal = expectedGoal; }
        void add(PathPoint from, PathPoint... to) { edges.put(from, to); }

        @Override public int findPathOptions(PathPoint[] output, PathPoint current, PathPoint target, float radius) {
            assertSame(expectedGoal, target);
            lastGoal = target;
            assertEquals(Float.POSITIVE_INFINITY, radius, 0.0F);
            PathPoint[] next = edges.get(current);
            if (next == null) return 0;
            System.arraycopy(next, 0, output, 0, next.length);
            return next.length;
        }

        @Override public PathPoint getStart() { throw new UnsupportedOperationException(); }
        @Override public PathPoint getPathPointToCoords(double x, double y, double z) { throw new UnsupportedOperationException(); }
        @Override public PathNodeType getPathNodeType(IBlockAccess blocks, int x, int y, int z) { return PathNodeType.OPEN; }
        @Override public PathNodeType getPathNodeType(IBlockAccess blocks, int x, int y, int z, EntityLiving mob,
                                                       int width, int height, int depth, boolean open, boolean enter) {
            return PathNodeType.OPEN;
        }
    }
}
