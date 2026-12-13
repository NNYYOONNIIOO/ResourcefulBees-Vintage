package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.world.IBlockAccess;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class BeeFlightPathFinderTest {
    @Test
    public void ordersTheFrontierUsingTheModernWeightedEuclideanHeuristic() {
        PathPoint start = point(0, 0), east = point(1, 0), diagonal = point(1, 1), goal = point(3, 0);
        east.costMalus = .7F;
        Edges edges = new Edges();
        edges.add(start, diagonal, east);

        // Unweighted A* expands diagonal first; Manhattan links give the diagonal cost 2 instead of sqrt(2).
        Path chosen = BeeFlightPathFinder.search(edges, start, goal, 10.0F, 0, 3);
        assertEquals(Arrays.asList(start, east), edges.expanded);
        assertEquals((float) Math.sqrt(2.0D), diagonal.totalPathDistance, 0.0F);
        assertEquals((float) Math.sqrt(5.0D) * 1.5F, diagonal.distanceToNext, 0.0F);
        assertNotNull(chosen);
        assertSame(east, chosen.getFinalPathPoint());
    }

    @Test
    public void returnsTheBestDiscoveredNodeOnBudgetExhaustion() {
        PathPoint start = point(0, 0), first = point(1, 0), goal = point(4, 0);
        Edges edges = new Edges();
        edges.add(start, first);
        edges.add(first, goal);
        Path result = BeeFlightPathFinder.search(edges, start, goal, 10.0F, 0, 2);
        assertEquals(1, edges.expanded.size());
        assertNotNull(result);
        assertEquals(2, result.getCurrentPathLength());
        assertSame(first, result.getFinalPathPoint());
    }

    @Test
    public void boundsTheWalkedDistanceEvenWhenTheGoalIsClose() {
        PathPoint start = point(0, 0), diagonal = point(1, 1), goal = point(2, 1);
        Edges edges = new Edges();
        edges.add(start, diagonal);
        edges.add(diagonal, goal);
        Path result = BeeFlightPathFinder.search(edges, start, goal, 2.4F, 0, 16);
        assertNotNull(result);
        assertSame(diagonal, result.getFinalPathPoint());
    }

    @Test
    public void returnsAllNodesForAReachableGoal() {
        PathPoint start = point(0, 0), diagonal = point(1, 1), goal = point(2, 1);
        Edges edges = new Edges();
        edges.add(start, diagonal);
        edges.add(diagonal, goal);
        Path result = BeeFlightPathFinder.search(edges, start, goal, 2.5F, 0, 16);
        assertNotNull(result);
        assertEquals(3, result.getCurrentPathLength());
        assertSame(start, result.getPathPointFromIndex(0));
        assertSame(diagonal, result.getPathPointFromIndex(1));
        assertSame(goal, result.getFinalPathPoint());
    }

    @Test
    public void keepsLegacyNullForAnImmobilePartialPath() {
        PathPoint start = point(0, 0);
        assertNull(BeeFlightPathFinder.search(new Edges(), start, point(2, 0), 16.0F, 0, 256));
    }

    @Test
    public void preservesOneNodeForAnAlreadyReachedOrStrandedWander() {
        PathPoint adjacent = point(0, 0), stranded = point(0, 0);
        Edges edges = new Edges();
        Path reached = BeeFlightPathFinder.search(edges, adjacent, point(1, 0), 16.0F, 1, 256);
        assertEquals(1, reached.getCurrentPathLength());
        assertSame(adjacent, reached.getFinalPathPoint());
        assertEquals(0, edges.expanded.size());

        Path partial = BeeFlightPathFinder.search(edges, stranded, point(2, 0), 16.0F, 1, 256);
        assertEquals(1, partial.getCurrentPathLength());
        assertSame(stranded, partial.getFinalPathPoint());
        assertEquals(Arrays.asList(stranded), edges.expanded);
    }

    @Test
    public void manhattanReachOfOneDoesNotIncludeDiagonalOrVerticalDiagonal() {
        PathPoint start = point(0, 0), corner = new PathPoint(0, 2, 1), near = point(0, 1);
        Edges edges = new Edges();
        edges.add(start, near);
        Path result = BeeFlightPathFinder.search(edges, start, corner, 16.0F, 1, 256);
        assertEquals(2, result.getCurrentPathLength());
        assertSame(near, result.getFinalPathPoint());
        assertEquals(Arrays.asList(start), edges.expanded);
    }

    @Test
    public void arrivingWithinReachUsesTheBestDiscoveredNodeNotNecessarilyThePoppedOne() {
        PathPoint start = point(0, 0), hook = point(1, 1), near = point(1, 0), goal = point(2, 0);
        near.costMalus = 2.0F;
        goal.costMalus = 5.0F;
        Edges edges = new Edges();
        edges.add(start, hook, near);
        edges.add(hook, goal);
        Path result = BeeFlightPathFinder.search(edges, start, goal, 16.0F, 1, 256);
        assertEquals(Arrays.asList(start, hook), edges.expanded);
        assertEquals(3, result.getCurrentPathLength());
        assertSame(goal, result.getFinalPathPoint());
    }

    private static PathPoint point(int x, int z) {
        return new PathPoint(x, 1, z);
    }

    private static final class Edges extends NodeProcessor {
        private final Map<PathPoint, PathPoint[]> edges = new HashMap<>();
        private final List<PathPoint> expanded = new ArrayList<>();

        void add(PathPoint from, PathPoint... to) { edges.put(from, to); }

        @Override public int findPathOptions(PathPoint[] output, PathPoint current, PathPoint target, float radius) {
            expanded.add(current);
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
