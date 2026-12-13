package com.teamresourceful.resourcefulbees.smoke.r89forge;

import java.util.function.BooleanSupplier;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** Close only the legal FML server transition path; an aborted bootstrap simply exits its JVM. */
final class LaneLifecycle implements AutoCloseable {
    @FunctionalInterface
    interface Cleanup extends AutoCloseable {
        @Override void close() throws Exception;
    }

    private final BooleanSupplier inStarted, inStopping;
    private final Cleanup stop, stopped;
    private boolean armed;

    LaneLifecycle(BooleanSupplier inStarted, BooleanSupplier inStopping, Cleanup stop, Cleanup stopped) {
        this.inStarted = inStarted;
        this.inStopping = inStopping;
        this.stop = stop;
        this.stopped = stopped;
    }

    void fullyStarted() {
        require(!armed && inStarted.getAsBoolean(), "FML did not reach SERVER_STARTED");
        armed = true;
    }

    @Override public void close() throws Exception {
        if (!armed) return;
        armed = false;
        require(inStarted.getAsBoolean(), "Refusing FML serverStopping outside SERVER_STARTED");
        stop.close();
        require(inStopping.getAsBoolean(), "Refusing FML serverStopped outside SERVER_STOPPING");
        // Loader.serverStopped force-transitions; never call it after a failed stopping action.
        stopped.close();
    }
}
