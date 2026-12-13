package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.MoverType;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;

import java.util.Arrays;
import java.util.List;

/** Scoped 26.3 clipping and step-up inside the native Forge movement pipeline. */
public final class BeeMovementCollision {
    private static final ThreadLocal<Sweep> ACTIVE = new ThreadLocal<>();
    private static final double MIN_COLLIDED_MOVE_SQUARED = 1.0E-7D;

    private BeeMovementCollision() {}

    static void place(EntityAgeable child, Entity parent) {
        withSweep(child, false, () -> child.move(MoverType.SELF, parent.posX, parent.posY, parent.posZ));
    }

    static void withDryFlight(EntityResourcefulBee bee, Runnable move) {
        Sweep prior = ACTIVE.get();
        // The constructor-origin birth sweep has its own scope and native step behavior.
        if (prior != null && prior.entity == bee && !prior.dryFlight) move.run();
        else withSweep(bee, true, move);
    }

    private static void withSweep(EntityAgeable bee, boolean dryFlight, Runnable move) {
        Sweep prior = ACTIVE.get();
        ACTIVE.set(new Sweep(bee, dryFlight));
        try {
            move.run();
        } finally {
            if (prior == null) ACTIVE.remove();
            else ACTIVE.set(prior);
        }
    }

    // Called from the first X clip in Entity.move, which has already resolved Y. On the donor,
    // the greater-magnitude horizontal axis goes first, with X winning ties. Keep the real
    // Forge collision list, event, bounding box updates, flags, and movement epilogue; two
    // separate move calls would duplicate block contacts and discard the first collision flag.
    public static double clipX(AxisAlignedBB obstacle, AxisAlignedBB movingBox, double x, Entity entity,
                               List<AxisAlignedBB> obstacles, double z) {
        if (!(entity instanceof EntityAgeable)) return obstacle.calculateXOffset(movingBox, x);
        Sweep sweep = ACTIVE.get();
        if (sweep == null || sweep.entity != entity) return obstacle.calculateXOffset(movingBox, x);
        if (sweep.obstacles != obstacles) {
            sweep.obstacles = obstacles;
            sweep.boxAfterZ = null;
            if (Math.abs(x) < Math.abs(z)) {
                z = clipZ(movingBox, z, obstacles);
                sweep.clippedZ = z;
                sweep.boxAfterZ = movingBox.offset(0D, 0D, z);
            }
        }
        return obstacle.calculateXOffset(sweep.boxAfterZ == null ? movingBox : sweep.boxAfterZ, x);
    }

    public static double clipZ(AxisAlignedBB obstacle, AxisAlignedBB movingBox, double z, Entity entity,
                               List<AxisAlignedBB> obstacles) {
        if (entity instanceof EntityAgeable) {
            Sweep sweep = ACTIVE.get();
            if (sweep != null && sweep.entity == entity && sweep.obstacles == obstacles
                    && sweep.boxAfterZ != null) return sweep.clippedZ;
        }
        return obstacle.calculateZOffset(movingBox, z);
    }

    /** Called only when Forge would try its legacy step. A null return delegates to that path. */
    public static Vec3d stepDry(Entity entity, AxisAlignedBB start, double x, double y, double z,
                                double clippedX, double clippedY, double clippedZ) {
        if (!(entity instanceof EntityAgeable)) return null;
        Sweep sweep = ACTIVE.get();
        if (sweep == null || sweep.entity != entity || !sweep.dryFlight) return null;

        boolean landing = y < 0D && y != clippedY;
        AxisAlignedBB base = landing ? start.offset(0D, clippedY, 0D) : start;
        AxisAlignedBB query = base.expand(x, entity.stepHeight, z);
        if (!landing) query = query.expand(0D, -1e-5F, 0D);

        // Present the original box to Forge hooks as the legacy step did. Do not call
        // Entity.move a second time: callbacks, positions and velocity must be finalized once.
        AxisAlignedBB flatBox = entity.getEntityBoundingBox();
        List<AxisAlignedBB> obstacles;
        entity.setEntityBoundingBox(start);
        try {
            obstacles = entity.world.getCollisionBoxes(entity, query);
        } finally {
            entity.setEntityBoundingBox(flatBox);
        }
        Vec3d step = firstImprovingStep(base, obstacles, entity.stepHeight, (float) clippedY, x, z,
                clippedX * clippedX + clippedZ * clippedZ);
        if (step == null) return new Vec3d(clippedX, clippedY, clippedZ);
        entity.setEntityBoundingBox(base.offset(step.x, step.y, step.z));
        return new Vec3d(step.x, step.y - (start.minY - base.minY), step.z);
    }

    /** Discard only the position update, not the collision response or retained velocity. */
    public static void restorePositionAfterTinyClip(Entity entity, AxisAlignedBB start, double x, double y, double z,
                                                     double clippedX, double clippedY, double clippedZ) {
        if (!(entity instanceof EntityAgeable)) return;
        Sweep sweep = ACTIVE.get();
        if (sweep == null || sweep.entity != entity || !sweep.dryFlight) return;
        if (discardClippedPosition(x * x + y * y + z * z,
                clippedX * clippedX + clippedY * clippedY + clippedZ * clippedZ)) {
            entity.setEntityBoundingBox(start);
        }
    }

    static boolean discardClippedPosition(double requestedSquared, double clippedSquared) {
        // Entity.move in 26.3 leaves the feet at the original position when clipping
        // consumes significant motion and only a sub-epsilon displacement remains.
        return clippedSquared <= MIN_COLLIDED_MOVE_SQUARED
                && requestedSquared - clippedSquared >= MIN_COLLIDED_MOVE_SQUARED;
    }

    static Vec3d firstImprovingStep(AxisAlignedBB base, List<AxisAlignedBB> obstacles, float maxStep,
                                    float clippedY, double x, double z, double flatDistanceSq) {
        // Forge gives AABBs. Their Y endpoints are the boundaries of the available
        // collision shapes, and not all boundaries (e.g. an overhang) improve travel.
        float[] heights = new float[obstacles.size() * 2];
        int count = 0;
        for (AxisAlignedBB obstacle : obstacles) {
            float bottom = (float) (obstacle.minY - base.minY);
            float top = (float) (obstacle.maxY - base.minY);
            if (bottom >= 0F && bottom <= maxStep && bottom != clippedY) heights[count++] = bottom;
            if (top >= 0F && top <= maxStep && top != clippedY) heights[count++] = top;
        }
        Arrays.sort(heights, 0, count);
        for (int i = 0; i < count; i++) {
            if (i != 0 && heights[i] == heights[i - 1]) continue;
            double dy = heights[i];
            for (AxisAlignedBB obstacle : obstacles) dy = obstacle.calculateYOffset(base, dy);
            AxisAlignedBB raised = base.offset(0D, dy, 0D);
            double dx, dz;
            if (Math.abs(x) < Math.abs(z)) {
                dz = clipZ(raised, z, obstacles);
                dx = clipX(raised.offset(0D, 0D, dz), x, obstacles);
            } else {
                dx = clipX(raised, x, obstacles);
                dz = clipZ(raised.offset(dx, 0D, 0D), z, obstacles);
            }
            if (dx * dx + dz * dz > flatDistanceSq) return new Vec3d(dx, dy, dz);
        }
        return null;
    }

    private static double clipX(AxisAlignedBB box, double x, List<AxisAlignedBB> obstacles) {
        for (AxisAlignedBB obstacle : obstacles) x = obstacle.calculateXOffset(box, x);
        return x;
    }

    private static double clipZ(AxisAlignedBB box, double z, List<AxisAlignedBB> obstacles) {
        for (AxisAlignedBB obstacle : obstacles) z = obstacle.calculateZOffset(box, z);
        return z;
    }

    private static final class Sweep {
        final EntityAgeable entity;
        final boolean dryFlight;
        List<AxisAlignedBB> obstacles;
        AxisAlignedBB boxAfterZ;
        double clippedZ;

        Sweep(EntityAgeable entity, boolean dryFlight) {
            this.entity = entity;
            this.dryFlight = dryFlight;
        }
    }
}
