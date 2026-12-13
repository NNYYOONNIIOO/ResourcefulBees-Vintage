package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/** A shared relative layout and block-update timeline. Neither adapter calls explicit recompute. */
public final class FlightWorldUpdateScenarios {
    public static final int TICKS = 42;
    public static final int TARGET_X = 8;
    public enum Cell { AIR, STONE, MAGMA }

    public interface Flyer extends AutoCloseable {
        void place(int x, int z, Cell cell);
        void plan();
        void leaveNodes(int count);
        void stepNavigation();
        boolean active();
        boolean delayed();
        Object path();
        String route();
        @Override void close();
    }

    public static final class Frame {
        public final boolean active, delayed, replaced;
        public final String route;

        Frame(Flyer flyer, Object previous) {
            active = flyer.active();
            delayed = flyer.delayed();
            replaced = flyer.path() != previous;
            route = flyer.route();
        }

        public String tsv() { return active + "\t" + delayed + "\t" + replaced + "\t" + route; }
    }

    public final Map<String, Frame> samples = new LinkedHashMap<>();
    private final Flyer dynamic;
    private final Object clearPath;
    private Object detour;

    public FlightWorldUpdateScenarios(IntFunction<Flyer> create) {
        try (Flyer control = create.apply(0)) {
            control.place(4, -3, Cell.STONE);
            record("idle", control, null);
            control.plan();
            Object path = control.path();
            control.place(4, 10, Cell.STONE);
            record("far", control, path);
            control.place(4, -3, Cell.MAGMA);
            record("same_shape", control, path);
            control.leaveNodes(0);
            control.place(3, -3, Cell.STONE);
            record("finished", control, path);
        }
        boundary(create, 12, 2, "center_only");
        boundary(create, 24, 6, "corner_only");

        dynamic = create.apply(36);
        dynamic.plan();
        Object path = dynamic.path();
        dynamic.place(4, -3, Cell.STONE);
        record("immediate", dynamic, path);
        clearPath = dynamic.path();
    }

    private void boundary(IntFunction<Flyer> create, int height, int x, String name) {
        try (Flyer flyer = create.apply(height)) {
            flyer.plan();
            flyer.leaveNodes(2);
            Object path = flyer.path();
            flyer.place(x, 0, Cell.STONE);
            record(name, flyer, path);
        }
    }

    public void tick(int elapsed) {
        switch (elapsed) {
            case 1:
                dynamic.place(4, 1, Cell.MAGMA);
                dynamic.place(5, 3, Cell.STONE);
                record("queued", dynamic, clearPath);
                break;
            case 20:
                dynamic.place(6, 3, Cell.STONE);
                dynamic.stepNavigation();
                record("still_queued_20", dynamic, clearPath);
                break;
            case 21:
                dynamic.place(3, -3, Cell.STONE);
                record("update_before_tick_21", dynamic, clearPath);
                dynamic.stepNavigation();
                record("recomputed_21", dynamic, clearPath);
                detour = dynamic.path();
                break;
            case TICKS:
                try (Flyer flyer = dynamic) {
                    flyer.stepNavigation();
                    record("no_repeat_42", flyer, detour);
                    flyer.place(4, 1, Cell.AIR);
                    record("removed_hazard_42", flyer, detour);
                }
                break;
            default:
                break;
        }
    }

    private void record(String name, Flyer flyer, Object previous) {
        samples.put(name, new Frame(flyer, previous));
    }
}
