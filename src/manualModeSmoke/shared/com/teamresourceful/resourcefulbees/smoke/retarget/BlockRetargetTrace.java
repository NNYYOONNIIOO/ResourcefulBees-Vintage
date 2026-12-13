package com.teamresourceful.resourcefulbees.smoke.retarget;

import java.util.ArrayList;
import java.util.List;

/** Frames immediately before (-1), during (0), and after the Dipper changes a block order. */
public final class BlockRetargetTrace {
    public static final String PREFIX = "block-retarget ";
    public static final int LAST_FRAME = 3;
    public final String trial;
    public final List<Frame> frames = new ArrayList<>();

    public BlockRetargetTrace(String mode, boolean ready) { trial = mode + (ready ? "-ready" : "-early"); }

    public void record(boolean active, boolean nectar, int cooldown, boolean newOrder, boolean pathRetained) {
        frames.add(new Frame(frames.size() - 1, active, nectar, cooldown, newOrder, pathRetained));
    }

    public boolean isDone() { return frames.size() == LAST_FRAME + 2; }

    private static final class Frame {
        final int offset, cooldown;
        final boolean active, nectar, newOrder, pathRetained;

        Frame(int offset, boolean active, boolean nectar, int cooldown, boolean newOrder, boolean pathRetained) {
            this.offset = offset;
            this.active = active;
            this.nectar = nectar;
            this.cooldown = cooldown;
            this.newOrder = newOrder;
            this.pathRetained = pathRetained;
        }
    }
}
