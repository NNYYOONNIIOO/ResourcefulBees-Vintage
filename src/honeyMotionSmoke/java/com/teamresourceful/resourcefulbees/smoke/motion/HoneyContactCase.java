package com.teamresourceful.resourcefulbees.smoke.motion;

import java.util.Locale;

/** Identical iron-ingot starting states for both engines, relative to the honey cell. */
public enum HoneyContactCase {
    HONEY_ENTER(Medium.HONEY, .5, 8F / 9F + .002, 0, 0),
    HONEY_EXIT(Medium.HONEY, .5, 8F / 9F - .02, 0, .08),
    STONE_ENTER(Medium.HONEY, -.125 + .0005, .02, .01, 0),
    STONE_EXIT(Medium.HONEY, -.125 + .0104, .02, -.01, -.03),
    WATER_DEEP(Medium.WATER, .5, .5, 0, 0),
    STONE_DRY(Medium.AIR, -.125 + .0005, .02, .01, 0);

    public enum Medium { HONEY, WATER, AIR }

    public static final String RESULT = "honey-contact-result.txt";
    public static final String PASS = "PASS HONEY ITEM CONTACT: 6 cases, 12 ticks, 24 native samples";
    public final Medium medium;
    public final double x, y, vx, vy;

    HoneyContactCase(Medium medium, double x, double y, double vx, double vy) {
        this.medium = medium;
        this.x = x;
        this.y = y;
        this.vx = vx;
        this.vy = vy;
    }

    public String row(int tick, int count, Sample pre, Sample post, Sample start, Sample end) {
        if (count != 2 || !pre.samePose(start) || !post.samePose(end) || post.wet != end.wet) {
            throw new AssertionError(this + " tick " + tick + ": expected native pre- and post-move contact calls");
        }
        return String.format(Locale.ROOT, "contact=%s\t%d\t%d\t%s\t%s", name().toLowerCase(Locale.ROOT), tick, count, pre, post);
    }

    public static final class Sample {
        private final double reach, y;
        private final boolean ground, wet;

        public Sample(double reach, double y, boolean ground, boolean wet) {
            this.reach = reach;
            this.y = y;
            this.ground = ground;
            this.wet = wet;
        }

        private boolean samePose(Sample other) {
            return reach == other.reach && y == other.y && ground == other.ground;
        }

        @Override public String toString() {
            return String.format(Locale.ROOT, "%.12f\t%.12f\t%b\t%b", reach, y, ground, wet);
        }
    }
}
