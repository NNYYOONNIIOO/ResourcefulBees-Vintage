package rb26.r89survey;

import java.util.concurrent.atomic.AtomicReference;

import static rb26.r89survey.SurveyLane.require;

/** Retain the first violation even if a library catches it, on any thread, through client shutdown. */
public final class PreInitFence {
    /** Required mixins add this to their target classes; the entry checks it before opening a save. */
    public interface Installed { }

    private static final AtomicReference<PreInitFence> ACTIVE = new AtomicReference<>();
    private final AtomicReference<String> incident = new AtomicReference<>();

    private PreInitFence() { }

    static void arm() {
        require(ACTIVE.compareAndSet(null, new PreInitFence()), "Reference fence is already armed");
    }

    static void check() {
        var fence = ACTIVE.get();
        require(fence != null, "Reference fence is not armed");
        String hit = fence.incident.get();
        require(hit == null, "Forbidden native work was attempted: " + hit);
    }

    public static void deny(String operation) {
        var fence = ACTIVE.get();
        if (fence == null) return; // The packaged diagnostic is inert without an explicitly armed request.
        if (fence.incident.compareAndSet(null, operation)) {
            System.err.println("RB_R89_REFERENCE_FORBIDDEN pid=" + ProcessHandle.current().pid() + " operation=" + operation);
            System.err.flush();
        }
        throw new IllegalStateException("Attempted " + operation + " in the R89 pre-init frame");
    }
}
