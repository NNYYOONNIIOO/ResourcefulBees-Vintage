package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import java.util.Map;
import java.util.TreeMap;

/** Shared inputs for the installed Forge navigators and the pinned 26.3 navigator. */
public final class FlightClockScenarios {
    public static final int TICKS = 121;
    private static final long STALL_MS = 1_400L;

    public interface Factory {
        long gameTime();
        Flyer create(float speed);
    }

    public interface Flyer {
        void synthetic(int... westwardNodes);
        void plan(int eastwardTarget);
        void step(double eastwardDisplacement);
        void node(int index);
        void replan();
        void mount();
        void dismount();
        Object path();
        boolean active();
        int index();
        boolean delayed();
        Boolean stuck();
    }

    public static final class Frame {
        public final boolean active, delayed;
        public final int index;
        public final Boolean stuck, samePath;

        Frame(Flyer flyer, Object previous) {
            active = flyer.active();
            index = flyer.index();
            delayed = flyer.delayed();
            stuck = flyer.stuck();
            samePath = previous == null ? null : flyer.path() == previous;
        }
    }

    private final Factory factory;
    private Flyer slow, fast, exact, zero, worldPause, handoff, rider, wallPause;
    private Object rememberedRoute;
    private long start;
    public final Map<String, Frame> samples = new TreeMap<>();

    public FlightClockScenarios(Factory factory) { this.factory = factory; }

    public static void start(FlightClockScenarios... subjects) {
        for (FlightClockScenarios subject : subjects) {
            subject.start = subject.factory.gameTime();
            subject.wallPause = subject.flying(4.0F, 1);
            subject.wallPause.step(0);
            subject.record("wall_before", subject.wallPause);
        }
        // Delay only the private test callback, never the player's instance. No world tick passes.
        long millis = System.nanoTime();
        try {
            Thread.sleep(STALL_MS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Wall-clock stall was interrupted", ex);
        }
        require((System.nanoTime() - millis) / 1_000_000L >= STALL_MS - 10, "Wall-clock stall was too short");
        for (FlightClockScenarios subject : subjects) {
            require(subject.start == subject.factory.gameTime(), "The world advanced during the wall-clock stall");
            subject.wallPause.step(0);
            subject.record("wall_after", subject.wallPause);
            subject.begin();
        }
    }

    private void begin() {
        require(start > 20L, "World time must permit an initial real replan");
        slow = flying(0.125F, 16);
        fast = flying(0.5F, 16);
        exact = flying(0.5F, 16);
        zero = flying(0.0F, 16);

        worldPause = flying(4.0F, 1);
        worldPause.step(0);
        handoff = flying(4.0F, 1, 2);
        handoff.step(0);

        rider = factory.create(0.5F);
        rider.plan(8);
        Object original = rider.path();
        rider.replan();
        require(rider.active() && rider.path() != original && !rider.delayed(), "The first replan did not search");
        rememberedRoute = rider.path();
        record("replan_initial", rider, original);
    }

    public void tick(int tick) {
        require(factory.gameTime() - start == tick, "Non-consecutive world time at " + tick);
        double progress = Math.min(tick, 101) / 101.0D;
        if (tick <= 101) fast.step(2.0D * progress);
        slow.step(0.75D * progress);
        exact.step(6.25D * progress);
        zero.step(0);
        if (tick == 100 || tick == 101) {
            record("slow_" + tick, slow);
            record("fast_" + tick, fast);
            record("exact_" + tick, exact);
            record("zero_" + tick, zero);
        }
        if (tick == 102) {
            fast.plan(8);
            record("fast_fresh_plan", fast);
        }

        if (tick == 15 || tick == 16) {
            worldPause.step(0);
            record("resume_" + tick, worldPause);
        }
        if (tick == 8 || tick == 9 || tick == 31 || tick == 32) {
            if (tick == 9) handoff.node(1);
            handoff.step(0);
            record("handoff_" + tick, handoff);
        }

        if (tick == 20 || tick == 21) {
            if (tick == 21) rider.mount();
            rider.replan();
            record("replan_" + tick, rider, rememberedRoute);
        }
        if (tick == 24) {
            rider.dismount();
            rider.step(0);
            record("replan_dismounted", rider, rememberedRoute);
        }
        if (tick == TICKS) {
            record("slow_end", slow);
            record("exact_end", exact);
            record("zero_end", zero);
        }
    }

    private Flyer flying(float speed, int... westwardNodes) {
        Flyer flyer = factory.create(speed);
        flyer.synthetic(westwardNodes);
        require(flyer.active(), "No controlled navigation path");
        return flyer;
    }

    private void record(String key, Flyer flyer) { record(key, flyer, null); }

    private void record(String key, Flyer flyer, Object previous) {
        require(samples.put(key, new Frame(flyer, previous)) == null, "Duplicate observation " + key);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
