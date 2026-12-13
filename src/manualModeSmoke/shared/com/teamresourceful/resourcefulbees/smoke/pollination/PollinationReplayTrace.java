package com.teamresourceful.resourcefulbees.smoke.pollination;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Shared controlled inputs and samples from living-world ticks, not a replacement flight model. */
public final class PollinationReplayTrace {
    public static final String PREFIX = "POLLINATION_REPLAY ";
    public static final int START_AGE = 199, LIMIT = 1220;
    public static final long SEED = 109L;
    // The old redirection receipt has a post-tick position, but not a restorable velocity or orientation.
    public enum Case {
        LATE(12.7606822409546D, 1.96146298227379D, 5.31017050288966D),
        NEAR(4.25D, 1.95D, 0.5D),
        ANCHOR(0.5D, 1.5D, 0.5D);

        public final double x, y, z;
        Case(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    }

    public final int entityId;
    public final List<Object[]> frames = new ArrayList<>();
    private transient final String goalClass;
    private transient final Random script = new Random(SEED);
    private transient int startRolls, activeRolls;
    private transient boolean started;

    public PollinationReplayTrace(int entityId, Class<?> goal) {
        this.entityId = entityId;
        goalClass = goal.getName();
        if ((entityId & 1) != 0) throw new IllegalArgumentException("Replay needs the same even selector phase");
    }

    public boolean observe(int age, boolean running, boolean flower, boolean nectar, int elapsed, int dwell, int cooldown,
                           double[] position, double[] velocity, float yaw, float pitch, float headYaw,
                           boolean ground, boolean horizontalHit, boolean verticalHit, boolean gravityOff,
                           double[] hover, double[] wanted, double speed) {
        int tick = age - START_AGE;
        if (tick < frames.size()) return false; // A post-world callback may occur before the first entity tick.
        if (tick != frames.size() || tick > LIMIT) throw new AssertionError("Missing world tick or visit did not stop: " + tick);
        if (tick == 1 && !(running && flower && elapsed == 1 && startRolls == 1)) {
            throw new AssertionError("The real selector did not start on the first eligible tick");
        }
        frames.add(new Object[]{tick, running, flower, nectar, elapsed, dwell, cooldown, startRolls, activeRolls,
                position, velocity, yaw, pitch, headYaw, ground, horizontalHit, verticalHit, gravityOff, hover, wanted, speed});
        started |= running;
        // Manual mode can retain a live but stalled visit beyond its 601st update.
        return started && !running || tick == LIMIT;
    }

    /** Change only rolls made inside the tested goal; leave ambient and movement RNG unchanged. */
    public Float nextGoalFloat() {
        String caller = caller();
        if (caller == null) return null;
        if (caller.equals("canBeeStart") || caller.equals("shouldExecute") || caller.equals("func_75250_a")) {
            ++startRolls;
            return 0.9F;
        }
        ++activeRolls;
        return script.nextFloat();
    }

    public Integer nextGoalInt(int bound) {
        if (caller() == null) return null;
        ++activeRolls;
        return script.nextInt(bound);
    }

    private String caller() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (frame.getClassName().equals(goalClass)) return frame.getMethodName();
        }
        return null;
    }
}
