package com.teamresourceful.resourcefulbees.smoke.motion;

import java.util.Locale;

/** Shared placements and independent expected results for the two actual Entity.move paths. */
public final class HorizontalCase {
    public enum Actor { ITEM, PIG, PLAYER, FLYING, GLIDING, NO_CLIP, CART, ORB }
    public enum Cell { AIR, HONEY, RAINBOW, NO_PUSH, NO_SWIM, HONEY_FLOW, WATER, WATER_FLOW, BUBBLE, LAVA, STONE, RAIL }

    private static final float FACTOR = 0.15F;
    private static final double BELOW = 0.500001F, ITEM_OR_ORB_BELOW = 0.999999F;
    private static final double EPS = 0x1p-20;
    public static final double VX = .2, VZ = -.1;
    public final String id;
    public final Actor actor;
    public final Cell base, upper, west;
    public final double x, y, dx, dy, dz;
    public final boolean piston, slow;

    private HorizontalCase(String id, Actor actor, Cell base, Cell upper, Cell west,
                           double x, double y, double dx, double dy, double dz, boolean piston, boolean slow) {
        this.id = id;
        this.actor = actor;
        this.base = base;
        this.upper = upper;
        this.west = west;
        this.x = x;
        this.y = y;
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.piston = piston;
        this.slow = slow;
    }

    private static HorizontalCase in(String id, Actor actor, Cell base, boolean slow) {
        return new HorizontalCase(id, actor, base, Cell.AIR, Cell.AIR, .5, .25, .125, 0, -.0625, false, slow);
    }

    private static HorizontalCase above(String id, Actor actor, Cell upper, double height, boolean slow) {
        return new HorizontalCase(id, actor, Cell.HONEY, upper, Cell.AIR, .5, 1 + height, .125, 0, -.0625, false, slow);
    }

    private static HorizontalCase move(String id, Actor actor, double x, double y, double dx, double dz, boolean piston, boolean slow) {
        return new HorizontalCase(id, actor, Cell.HONEY, Cell.AIR, Cell.AIR, x, y, dx, 0, dz, piston, slow);
    }

    public static HorizontalCase[] matrix() {
        return new HorizontalCase[]{
                in("ordinary_item", Actor.ITEM, Cell.HONEY, true),
                in("rainbow_pig", Actor.PIG, Cell.RAINBOW, true),
                in("custom_no_push", Actor.PIG, Cell.NO_PUSH, true),
                in("custom_no_swim", Actor.ITEM, Cell.NO_SWIM, true),
                new HorizontalCase("flow_above_surface", Actor.PIG, Cell.HONEY_FLOW, Cell.AIR, Cell.AIR,
                        .5, .9, .125, 0, -.0625, false, true),
                move("enter", Actor.ITEM, -.125, .25, .25, -.0625, false, true),
                move("exit_with_body_overlap", Actor.PIG, .125, .25, -.25, -.0625, false, false),
                move("zero_self_move", Actor.PIG, .5, .25, 0, 0, false, true),
                above("pig_below_inside_cutoff", Actor.PIG, Cell.AIR, BELOW - EPS, true),
                above("pig_below_outside_cutoff", Actor.PIG, Cell.AIR, BELOW + EPS, false),
                above("item_below_inside_cutoff", Actor.ITEM, Cell.AIR, ITEM_OR_ORB_BELOW - EPS, true),
                above("item_below_outside_cutoff", Actor.ITEM, Cell.AIR, ITEM_OR_ORB_BELOW + EPS, false),
                above("orb_below_inside_cutoff", Actor.ORB, Cell.AIR, ITEM_OR_ORB_BELOW - EPS, true),
                above("orb_below_outside_cutoff", Actor.ORB, Cell.AIR, ITEM_OR_ORB_BELOW + EPS, false),
                new HorizontalCase("supported_overhang", Actor.PIG, Cell.HONEY, Cell.AIR, Cell.STONE,
                        .125, 1.025, .025, -.075, -.0625, false, false),
                above("water_over_honey", Actor.PIG, Cell.WATER, .25, false),
                above("flowing_water_over_honey", Actor.PIG, Cell.WATER_FLOW, .25, false),
                above("bubble_over_honey", Actor.ITEM, Cell.BUBBLE, .25, false),
                in("air", Actor.PIG, Cell.AIR, false),
                in("water", Actor.ITEM, Cell.WATER, false),
                in("lava", Actor.ITEM, Cell.LAVA, false),
                in("player", Actor.PLAYER, Cell.HONEY, true),
                in("flying_player", Actor.FLYING, Cell.HONEY, false),
                in("gliding_player", Actor.GLIDING, Cell.HONEY, false),
                in("no_clip", Actor.NO_CLIP, Cell.HONEY, false),
                move("limited_piston_no_op", Actor.PIG, .5, .25, 0, 0, true, false),
                move("piston_move", Actor.PIG, .5, .25, .125, 0, true, true),
                above("cart_on_rail_over_honey", Actor.CART, Cell.RAIL, .25, false)
        };
    }

    public boolean supported() { return west == Cell.STONE; }
    public double initialVy() { return supported() ? 0 : .0375; }

    public String observe(boolean speedEnabled, double ox, double oy, double oz,
                          double vx, double vy, double vz, boolean grounded, double expectedVy) {
        float factor = speedEnabled && slow ? FACTOR : 1.0F;
        near("dx", ox, dx);
        near("dy", oy, supported() ? 1 - y : dy);
        near("dz", oz, dz);
        near("vx", vx, VX * factor);
        near("vy", vy, expectedVy);
        near("vz", vz, VZ * factor);
        if (grounded != supported()) throw new AssertionError(id + ": unexpected onGround=" + grounded);
        return String.format(Locale.ROOT, "speed=%s dx=%.12f dy=%.12f dz=%.12f vx=%.12f vy=%.12f vz=%.12f ground=%s",
                id, ox, oy, oz, vx, vy, vz, grounded);
    }

    private void near(String field, double actual, double expected) {
        if (!(Math.abs(actual - expected) <= 1e-9)) {
            throw new AssertionError(id + " " + field + ": " + actual + " != " + expected);
        }
    }
}
