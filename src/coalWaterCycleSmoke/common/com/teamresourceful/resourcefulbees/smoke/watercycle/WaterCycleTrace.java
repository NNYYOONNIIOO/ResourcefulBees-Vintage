package com.teamresourceful.resourcefulbees.smoke.watercycle;

import java.util.List;
import java.util.StringJoiner;

/** Shared fixture geometry and row schema, compiled by both JDKs. No engine rules here. */
public final class WaterCycleTrace {
    public static final String SCHEMA = "coal-water-cycle-v1";
    public static final String FILE = "coal-water-cycle-result.txt";
    public static final String SENTINEL = "PASS\t" + SCHEMA;
    public static final int BREATH = -1, FIRST_AIR = 327, REENTER = 339, FINAL_AIR = 415, BREATH_TICKS = 500;
    public static final int FLOAT_LANES = 6, FLOAT_TICKS = 32, WET_FLOAT_TICKS = 9;
    public static final float WIDTH = 0.7F, HEIGHT = 0.6F, HEALTH = 80F;
    public static final int AIR = 0, STONE = 1, WATER = 2;
    public static final int X_MIN = -2, X_MAX = 5, Y_MIN = -2, Y_MAX = 4, Z_MIN = -2, Z_MAX = 2;
    public static final double WET_X = 0.5D, DRY_X = 3.5D, FEET_Y = 0.125D, Z = 0.5D;

    private WaterCycleTrace() {}

    public static int block(int x, int y, int z) {
        if (x == X_MIN || x == 2 || x == X_MAX || y == Y_MIN || y == Y_MAX || z == Z_MIN || z == Z_MAX) return STONE;
        return x < 2 && y <= 0 ? WATER : AIR;
    }

    public static int duration(int lane) { return lane == BREATH ? BREATH_TICKS : FLOAT_TICKS; }
    public static int entry(int lane) { return 7 + lane; }
    public static int exit(int lane) { return entry(lane) + WET_FLOAT_TICKS; }
    public static String laneName(int lane) { return lane == BREATH ? "breath" : "float" + lane; }
    public static String phase(int lane, int tick) {
        if (lane == BREATH) {
            if (tick < FIRST_AIR) return "submerged";
            if (tick < REENTER) return "air";
            return tick < FINAL_AIR ? "resubmerged" : "final_air";
        }
        return tick < entry(lane) ? "warmup" : tick < exit(lane) ? "wet" : "exit";
    }

    public static boolean wet(int lane, int tick) {
        return lane == BREATH ? tick < FIRST_AIR || tick >= REENTER && tick < FINAL_AIR
                : tick >= entry(lane) && tick < exit(lane);
    }

    public static boolean reposition(int lane, int tick) {
        return lane == BREATH || tick == 1 || tick == entry(lane) || tick == exit(lane);
    }

    // Even entity IDs and six entry ages deliberately cover both clock residues (2 and 3 ticks).
    public static int entityId(int group, int lane) { return 41000 + group * 32 + (lane + 1) * 2; }
    public static long seed(int lane) { return 731161L + lane * 19L; }
    public static int arenaHeight(int group, int lane) { return 72 + 8 * (group * (FLOAT_LANES + 1) + lane + 1); }

    public static String frame(String actor, int lane, int tick, int age, int id,
                               boolean bodyWet, boolean eyeWet, int wetTicks, int air, float health,
                               int resistant, int hurt, boolean running, boolean jump,
                               double x, double y, double z, double vx, double vy, double vz,
                               List<Float> attacks, List<Float> losses) {
        return String.join("\t", "tick", actor, laneName(lane), Integer.toString(tick), phase(lane, tick),
                Integer.toString(age), Integer.toString(id), Boolean.toString(bodyWet), Boolean.toString(eyeWet),
                Integer.toString(wetTicks), Integer.toString(air), Float.toString(health),
                Integer.toString(resistant), Integer.toString(hurt), Boolean.toString(running), Boolean.toString(jump),
                Double.toString(x), Double.toString(y), Double.toString(z), Double.toString(vx), Double.toString(vy),
                Double.toString(vz), amounts(attacks), amounts(losses));
    }

    private static String amounts(List<Float> values) {
        if (values.isEmpty()) return "-";
        StringJoiner joined = new StringJoiner(",");
        for (Float value : values) joined.add(Float.toString(value));
        return joined.toString();
    }

    public static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
