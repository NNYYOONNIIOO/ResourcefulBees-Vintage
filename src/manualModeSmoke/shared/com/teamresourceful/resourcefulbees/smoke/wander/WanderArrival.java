package com.teamresourceful.resourcefulbees.smoke.wander;

import java.util.ArrayList;
import java.util.List;

/** Matching arena and observation data for the two real-world navigators. */
public final class WanderArrival {
    public static final String PREFIX = "WANDER_ARRIVAL ";
    public static final Case[] CASES = {
            new Case("start-adjacent", 1, true, 1, 0, 0),
            new Case("open-and-recompute", 1, false, 6, 0, 0),
            new Case("supported-open", 1, true, 6, 0, 0),
            new Case("blocked-goal", 1, true, 4, 0, 0, new int[]{4, 0, 0}),
            new Case("diagonal", 1, true, 1, 0, 1, new int[]{0, 0, 1}),
            new Case("stranded", 1, true, 6, 0, 0, new int[]{1, 0, 0}, new int[]{-1, 0, 0},
                    new int[]{0, 0, 1}, new int[]{0, 0, -1}, new int[]{0, 1, 0}),
            new Case("exact-control", 0, false, 6, 0, 0),
    };

    public final String scenario;
    public final int reach;
    public final List<int[]> nodes = new ArrayList<>();
    public boolean installed;
    public Boolean sameTargetCache, differentReachCache, deferred;
    public List<int[]> recomputed;
    public Boolean referenceReached;

    public WanderArrival(Case scene) {
        this.scenario = scene.id;
        this.reach = scene.reach;
    }

    public static final class Case {
        public final String id;
        public final int reach, x, y, z;
        public final boolean floor;
        public final int[][] stone;

        private Case(String id, int reach, boolean floor, int x, int y, int z, int[]... stone) {
            this.id = id;
            this.reach = reach;
            this.floor = floor;
            this.x = x;
            this.y = y;
            this.z = z;
            this.stone = stone;
        }

        public boolean testRecompute() { return "open-and-recompute".equals(id); }
    }
}
