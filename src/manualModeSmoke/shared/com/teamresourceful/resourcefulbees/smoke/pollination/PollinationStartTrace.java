package com.teamresourceful.resourcefulbees.smoke.pollination;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Same controlled inputs and post-world-tick observations on both real selectors. */
public final class PollinationStartTrace {
    public static final String PREFIX = "POLLINATION_START ";
    public static final int TICKS = 19;
    public static final List<Scenario> SCENARIOS = Arrays.asList(
            new Scenario("young_even", 0, 0, 0, true, false, false, false),
            new Scenario("young_even_retry", 0, 0, 0, true, false, false, true),
            new Scenario("mature_even", 18, 0, 6, true, false, false, false),
            new Scenario("mature_odd", 18, 1, 6, true, false, false, false),
            new Scenario("cached_valid_even", 18, 0, 6, true, true, false, false),
            new Scenario("stale_even", 18, 0, 0, true, true, false, false),
            new Scenario("stale_odd", 18, 1, 0, false, true, false, false),
            new Scenario("empty_even", 18, 0, 6, false, false, false, false),
            new Scenario("entity_even", 18, 0, 6, true, false, true, false),
            new Scenario("entity_odd", 18, 1, 6, true, false, true, false));

    public final int id;
    // [age, cooldown, start-gate rolls so far, flower address, running, updates so far]
    public final List<List<Object>> frames = new ArrayList<>();
    private transient final Scenario scenario;
    private transient int rolls;

    public PollinationStartTrace(int id, Scenario scenario) {
        this.id = id;
        this.scenario = scenario;
        if ((id & 1) != scenario.parity) throw new IllegalArgumentException(scenario.name + ": incorrect ID parity");
    }

    public boolean observe(int age, int cooldown, String flower, boolean running, int updates) {
        int expected = scenario.age + frames.size();
        if (age < expected) return false; // The very first server callback can precede the first entity tick.
        if (age != expected || "other".equals(flower)) throw new AssertionError(scenario.name + ": unexpected frame " + age + " / " + flower);
        frames.add(Arrays.asList(age, cooldown, rolls, flower, running, updates));
        return frames.size() == TICKS + 1;
    }

    /** Count/control only the eligibility coin flip, never movement, sound or ambient rolls. */
    public Float startRoll(String goalClass, String... methodNames) {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (!frame.getClassName().equals(goalClass)) continue;
            for (String method : methodNames) if (frame.getMethodName().equals(method)) {
                ++rolls;
                return scenario.rejectFirst && rolls == 1 ? 0.1F : 0.9F;
            }
        }
        return null;
    }

    public static final class Scenario {
        public final String name;
        public final int age, parity, cooldown;
        public final boolean candidate, cached, entity, rejectFirst;

        private Scenario(String name, int age, int parity, int cooldown, boolean candidate,
                         boolean cached, boolean entity, boolean rejectFirst) {
            this.name = name;
            this.age = age;
            this.parity = parity;
            this.cooldown = cooldown;
            this.candidate = candidate;
            this.cached = cached;
            this.entity = entity;
            this.rejectFirst = rejectFirst;
        }

        public boolean validCache() { return name.startsWith("cached_valid"); }
    }
}
