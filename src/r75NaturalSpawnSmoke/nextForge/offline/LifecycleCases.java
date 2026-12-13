package com.teamresourceful.resourcefulbees.smoke.nextforge;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Seedless unit cases over the production cleanup, with no Forge/Minecraft entry point. */
public final class LifecycleCases {
    public static void main(String[] unused) throws Exception {
        preStartFailure(Phase.AVAILABLE);
        preStartFailure(Phase.ABOUT_TO_START);
        preStartFailure(Phase.STARTING);
        prematureArmFailsClosed();
        successFollowsLegalOrder();
        failedReadKeepsPrimaryThroughAllCleanup();
        wrongPhaseAfterStartDoesNotForceStop();
        incompleteStoppingDoesNotForceStopped();
        stoppedFailureIsSuppressed();
        cleanupAloneIsPrimary();
        System.out.println("FML_LIFECYCLE_OFFLINE_OK 10");
    }

    private static void preStartFailure(Phase phase) {
        FakeFml fml = new FakeFml();
        fml.phase = phase;
        IOException failure = new IOException("bootstrap/source check failed");
        Throwable actual = reject(() -> {
            try (ScoutLifecycle ignored = fml.scope()) {
                throw failure;
            }
        });
        ok(actual == failure && actual.getSuppressed().length == 0);
        ok(fml.calls.isEmpty() && fml.phase == phase);
    }

    private static void prematureArmFailsClosed() {
        FakeFml fml = new FakeFml();
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope()) {
                fml.phase = Phase.STARTING;
                scope.fullyStarted();
            }
        });
        ok(actual.getMessage().contains("did not reach SERVER_STARTED") && fml.calls.isEmpty());
    }

    private static void successFollowsLegalOrder() throws Exception {
        FakeFml fml = new FakeFml();
        try (ScoutLifecycle scope = fml.scope();
             ScoutLifecycle.Cleanup detach = () -> fml.calls.add("detach");
             ScoutLifecycle.Cleanup flush = () -> fml.calls.add("flush")) {
            try (ScoutLifecycle.Cleanup unload = () -> fml.calls.add("unload")) {
                fml.started(scope);
                fml.calls.add("body");
            }
        }
        ok(fml.calls.equals(Arrays.asList("body", "unload", "flush", "detach", "stopping", "stopped")));
        ok(fml.phase == Phase.AVAILABLE);
    }

    private static void failedReadKeepsPrimaryThroughAllCleanup() {
        FakeFml fml = new FakeFml();
        Error primary = new AssertionError("native read");
        IOException unbind = new IOException("world detach");
        IOException write = new IOException("world flush");
        IOException event = new IOException("unload event");
        IOException stop = new IOException("stopping before transition");
        fml.stopFailure = stop;
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope();
                 ScoutLifecycle.Cleanup detach = () -> { fml.calls.add("detach"); throw unbind; };
                 ScoutLifecycle.Cleanup flush = () -> { fml.calls.add("flush"); throw write; }) {
                try (ScoutLifecycle.Cleanup unload = () -> { fml.calls.add("unload"); throw event; }) {
                    fml.started(scope);
                    throw primary;
                }
            }
        });
        ok(actual == primary && Arrays.equals(actual.getSuppressed(), new Throwable[] {event, write, unbind, stop}));
        ok(fml.calls.equals(Arrays.asList("unload", "flush", "detach", "stopping")));
        ok(fml.phase == Phase.STARTED);
    }

    private static void wrongPhaseAfterStartDoesNotForceStop() {
        FakeFml fml = new FakeFml();
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope()) {
                fml.started(scope);
                fml.phase = Phase.AVAILABLE;
            }
        });
        ok(actual.getMessage().contains("outside SERVER_STARTED") && fml.calls.isEmpty());
    }

    private static void incompleteStoppingDoesNotForceStopped() {
        FakeFml fml = new FakeFml();
        fml.skipStopTransition = true;
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope()) {
                fml.started(scope);
            }
        });
        ok(actual.getMessage().contains("outside SERVER_STOPPING") && fml.calls.equals(Arrays.asList("stopping")));
    }

    private static void stoppedFailureIsSuppressed() {
        FakeFml fml = new FakeFml();
        IOException primary = new IOException("capture failed");
        fml.stoppedFailure = new IOException("stopped callback");
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope()) {
                fml.started(scope);
                throw primary;
            }
        });
        ok(actual == primary && Arrays.equals(actual.getSuppressed(), new Throwable[] {fml.stoppedFailure}));
        ok(fml.calls.equals(Arrays.asList("stopping", "stopped")));
    }

    private static void cleanupAloneIsPrimary() {
        FakeFml fml = new FakeFml();
        IOException flushFailure = new IOException("no completion after flush failure");
        Throwable actual = reject(() -> {
            try (ScoutLifecycle scope = fml.scope();
                 ScoutLifecycle.Cleanup flush = () -> { throw flushFailure; }) {
                fml.started(scope);
            }
        });
        ok(actual == flushFailure && actual.getSuppressed().length == 0);
        ok(fml.phase == Phase.AVAILABLE);
    }

    private enum Phase { AVAILABLE, ABOUT_TO_START, STARTING, STARTED, STOPPING }

    private static final class FakeFml {
        final List<String> calls = new ArrayList<>();
        Phase phase = Phase.AVAILABLE;
        boolean skipStopTransition;
        IOException stopFailure, stoppedFailure;

        ScoutLifecycle scope() {
            return new ScoutLifecycle(() -> phase == Phase.STARTED, () -> phase == Phase.STOPPING, this::stop, this::stopped);
        }

        void started(ScoutLifecycle scope) {
            phase = Phase.STARTED;
            scope.fullyStarted();
        }

        private void stop() throws IOException {
            calls.add("stopping");
            if (stopFailure != null) throw stopFailure;
            if (!skipStopTransition) phase = Phase.STOPPING;
        }

        private void stopped() throws IOException {
            calls.add("stopped");
            if (stoppedFailure != null) throw stoppedFailure;
            phase = Phase.AVAILABLE;
        }
    }

    private static Throwable reject(ScoutLifecycle.Cleanup run) {
        try { run.close(); }
        catch (Throwable failure) { return failure; }
        throw new AssertionError("expected failure");
    }

    private static void ok(boolean value) { if (!value) throw new AssertionError("FML cleanup regression"); }
}
