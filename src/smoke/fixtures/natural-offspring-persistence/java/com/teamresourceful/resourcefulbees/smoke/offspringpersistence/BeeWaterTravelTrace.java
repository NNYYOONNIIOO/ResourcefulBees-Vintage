package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

/** Controlled inputs shared by the Forge and 26.3 probes. Y is relative to the top source block. */
public final class BeeWaterTravelTrace {
    public static final int STEPS = 6;
    public static final float WIDTH = 0.7F;
    public static final float HEIGHT = 0.6F;
    public static final float SOURCE_SURFACE = 8F / 9F;

    public static final class Trial {
        public final String name;
        public final double x, y, vx, vy, vz;
        public final float strafe, vertical, forward;
        public final boolean noGravity, jump, cap;

        private Trial(String name, double x, double y, double vx, double vy, double vz,
                      float strafe, float vertical, float forward, boolean noGravity, boolean jump, boolean cap) {
            this.name = name;
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.strafe = strafe;
            this.vertical = vertical;
            this.forward = forward;
            this.noGravity = noGravity;
            this.jump = jump;
            this.cap = cap;
        }
    }

    public static Trial[] trials() {
        return new Trial[] {
            new Trial("submerged", 0.5D, -0.25D, 0D, 0D, 0D, 0F, 0F, 0F, false, false, false),
            new Trial("float_impulse", 0.5D, -0.25D, 0D, 0D, 0D, 0F, 0F, 0F, true, true, false),
            new Trial("swim_input", 0.5D, -0.25D, 0.06D, 0D, 0.04D, 0.3F, 0.25F, -0.3F, true, false, false),
            new Trial("weak_input", 0.5D, -0.25D, 0D, 0D, 0D, 0F, 0.005F, 0.006F, true, false, false),
            new Trial("shallow_float", 0.5D, 0.65D, 0D, 0D, 0D, 0F, 0F, 0F, true, false, false),
            new Trial("surface_contact", 0.5D, SOURCE_SURFACE - 0.01D, 0D, 0D, 0D, 0F, 0F, 0F, true, false, false),
            new Trial("surface_air", 0.5D, SOURCE_SURFACE + 0.01D, 0D, 0D, 0D, 0F, 0F, 0F, true, false, false),
            new Trial("breach", 0.5D, 0.60D, 0.04D, 0.37D, 0.01D, 0F, 0F, 0F, true, false, false),
            new Trial("lip_clear", 1.60D, 0.5D, 0.16D, 0D, 0D, 0F, 0F, 0F, false, false, false),
            new Trial("lip_cap", 1.60D, 0.5D, 0.16D, 0D, 0D, 0F, 0F, 0F, false, false, true),
        };
    }

    public static final class Frame {
        public final double[] before;
        public final double[] incoming;
        public final boolean wet, floatEligible;
        public final double sourceDepth;
        public final Double nativeDepth;
        public double jumpDelta;
        public double[] after, velocity;
        public boolean wetAfter, horizontalCollision, verticalCollision, ground;

        public Frame(double[] before, double[] incoming, boolean wet, boolean floatEligible, Double nativeDepth) {
            this.before = before;
            this.incoming = incoming;
            this.wet = wet;
            this.floatEligible = floatEligible;
            // All trial boxes overlap the enclosed still-water pool horizontally.
            this.sourceDepth = Math.max(0D, SOURCE_SURFACE - before[1]);
            this.nativeDepth = nativeDepth;
        }

        public void finish(double[] after, double[] velocity, boolean wetAfter, boolean horizontalCollision,
                           boolean verticalCollision, boolean ground) {
            this.after = after;
            this.velocity = velocity;
            this.wetAfter = wetAfter;
            this.horizontalCollision = horizontalCollision;
            this.verticalCollision = verticalCollision;
            this.ground = ground;
        }
    }
}
