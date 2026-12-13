package com.teamresourceful.resourcefulbees.smoke.flight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared dry corridors and observations for the signed-Y flight probe. */
public final class FlightHeight {
    public static final String PREFIX = "FLIGHT_HEIGHT ";
    public static final int[] LEVELS = {8, 0, -8};
    public static final int GOAL = 7, TICKS = 60;
    public static final double START_Y = 0.25D;
    public final int minY, maxY;
    public final Map<String, Lane> lanes = new LinkedHashMap<>();
    public final Map<String, List<int[]>> bounds = new LinkedHashMap<>();

    public FlightHeight(int minY, int maxY) {
        this.minY = minY;
        this.maxY = maxY;
    }

    public static boolean stone(int x, int y, int z) {
        return x == -2 || x == 9 || y != 0 || Math.abs(z) == 2;
    }

    public static boolean sampled(int tick) {
        return tick == 1 || tick % 10 == 0;
    }

    public static boolean arrived(double x, double y, double z) {
        return Math.abs(x - (GOAL + 0.5D)) < 0.45D && Math.abs(y) < 0.5D && Math.abs(z - 0.5D) < 0.45D;
    }

    public static final class Lane {
        public String floor, magma;
        public boolean installed, replaced;
        public int observedTicks, arrivedAt = -1;
        public final List<int[]> nodes = new ArrayList<>(), replanned = new ArrayList<>();
        public final Map<Integer, double[]> samples = new LinkedHashMap<>();
    }
}
