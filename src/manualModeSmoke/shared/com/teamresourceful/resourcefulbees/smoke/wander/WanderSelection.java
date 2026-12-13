package com.teamresourceful.resourcefulbees.smoke.wander;

import java.util.ArrayList;
import java.util.List;

public final class WanderSelection {
    public static final String PREFIX = "WANDER_SELECTION ";
    public static final int ARENA_RADIUS = 16;
    public static final int ARENA_STEP = 22;
    public final String scenario;
    public final List<int[]> requests = new ArrayList<>();
    public boolean started;
    public int nextRandom;

    public WanderSelection(String scenario) { this.scenario = scenario; }

    public static final Case[] CASES = {
            new Case("no-support", 0, 0, Mark.NONE, 0, false, false),
            new Case("air-tie", 0, -1, Mark.NONE, 0, false, false),
            new Case("air-ranks-above-torch", 0, -1, Mark.TORCH, 0, false, false),
            new Case("ground-fallback", 27, -9, Mark.NONE, 0, false, false),
            new Case("near-valid-hive", 0, -1, Mark.NONE, 21, true, false),
            new Case("far-valid-hive", 0, -1, Mark.NONE, 22, true, false),
            new Case("far-missing-hive", 0, -1, Mark.NONE, 22, false, false),
            new Case("navigation-busy", 0, 0, Mark.NONE, 0, false, true),
            new Case("rise-through-glass", 0, -1, Mark.GLASS, 0, false, false),
    };

    public enum Mark { NONE, TORCH, GLASS }

    public static final class Case {
        public final String id;
        public final long seed;
        // Zero means no floor; all coordinates are relative to the bee's starting block.
        public final int floor, hiveX;
        public final Mark mark;
        public final boolean validHive, busy;

        private Case(String id, long seed, int floor, Mark mark, int hiveX, boolean validHive, boolean busy) {
            this.id = id;
            this.seed = seed;
            this.floor = floor;
            this.mark = mark;
            this.hiveX = hiveX;
            this.validHive = validHive;
            this.busy = busy;
        }
    }
}
