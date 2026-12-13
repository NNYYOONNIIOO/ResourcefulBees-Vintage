package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityFlyHelper;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** Corrects the angles and relative input of dry resourceful-bee flight, not FFD's controller state. */
final strictfp class ResourcefulBeeMoveHelper extends EntityFlyHelper {
    private static final double MIN_TARGET_DISTANCE_SQUARED = 2.500000277905201E-7D;
    private static final double AXIS_EPSILON = 1.0E-5F;
    private static final double MIN_INPUT_LENGTH_SQUARED = 1.0E-7D;
    private static final double DEGREES_PER_RADIAN = 57.2957763671875D;
    private static final float RADIANS_PER_DEGREE = 0.017453292F;
    private static final double SIN_SCALE = 10430.378350470453D;
    private static final int ANGLE_MASK = 65535;
    private final EntityMoveHelper ffd;

    ResourcefulBeeMoveHelper(EntityLiving bee, EntityMoveHelper ffd) {
        super(bee);
        this.ffd = ffd;
    }

    @Override
    public void onUpdateMoveHelper() {
        Action pending = action;
        if (pending != Action.MOVE_TO) {
            // hoversInPlace keeps the existing flag while idle, including a false flag
            // on a fresh spawn. FFD's idle branch would force it true on every tick.
            ffd.action = pending;
            entity.setMoveVertical(0.0F);
            entity.setMoveForward(0.0F);
            return;
        }
        boolean correctAngles = false;
        float yaw = entity.rotationYaw, pitch = entity.rotationPitch;
        if (!entity.isBeingRidden() && isDryFlight(entity)) {
            double dx = posX - entity.posX, dy = posY - entity.posY, dz = posZ - entity.posZ;
            correctAngles = dx * dx + dy * dy + dz * dz >= MIN_TARGET_DISTANCE_SQUARED;
            if (correctAngles) {
                yaw = steeringYaw(yaw, dx, dz);
                pitch = steeringPitch(pitch, dx, dy, dz);
            }
        }
        // The same FFD movement command still sets hover, speed and the next action.
        ffd.setMoveTo(posX, posY, posZ, speed);
        ffd.onUpdateMoveHelper();
        action = ffd.action;
        if (correctAngles) {
            entity.rotationYaw = yaw;
            entity.rotationPitch = pitch;
        }
    }

    static boolean isDryFlight(EntityLivingBase bee) {
        return !bee.isInWater() && !bee.isInLava() && !bee.isElytraFlying();
    }

    static float steeringYaw(float yaw, double dx, double dz) {
        // 26.3 casts the angle to float BEFORE subtracting 90, using its float
        // RAD_TO_DEG value promoted to double. Do not substitute 180D / Math.PI.
        float wanted = (float) (MathHelper.atan2(dz, dx) * DEGREES_PER_RADIAN) - 90.0F;
        return wrappedFlightRotation(yaw, wanted, 90.0F) % 360F;
    }

    static float steeringPitch(float pitch, double dx, double dy, double dz) {
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (Math.abs(dy) <= AXIS_EPSILON && horizontal <= AXIS_EPSILON) return pitch;
        float wanted = (float) -(MathHelper.atan2(dy, horizontal) * DEGREES_PER_RADIAN);
        // FlyingMoveControl wraps first, then Entity.setXRot stores at most 90 degrees.
        // An upward correction from 0 can therefore wrap to 359 and be clamped at +90.
        return MathHelper.clamp(wrappedFlightRotation(pitch, wanted, 20.0F) % 360F, -90F, 90F);
    }

    private static float wrappedFlightRotation(float current, float wanted, float limit) {
        float turn = MathHelper.clamp(MathHelper.wrapDegrees(wanted - current), -limit, limit);
        float result = current + turn;
        if (result < 0.0F) return result + 360.0F;
        if (result > 360.0F) return result - 360.0F;
        return result;
    }

    /** Use the acceleration gain chosen by Forge travel; leave collision, friction and drag to Forge. */
    static void applyDryInput(Entity bee, float strafe, float vertical, float forward, float gain) {
        Vec3d input = relativeInput(strafe, vertical, forward, gain, bee.rotationYaw);
        bee.motionX += input.x;
        bee.motionY += input.y;
        bee.motionZ += input.z;
    }

    static Vec3d relativeInput(float strafe, float vertical, float forward, float gain, float yaw) {
        double x = strafe, y = vertical, z = forward;
        double lengthSquared = x * x + y * y + z * z;
        if (lengthSquared < MIN_INPUT_LENGTH_SQUARED) return Vec3d.ZERO;
        if (lengthSquared > 1.0D) {
            double length = Math.sqrt(lengthSquared);
            x /= length;
            y /= length;
            z /= length;
        }
        x *= gain;
        y *= gain;
        z *= gain;
        // 26.3 forms radians in float but indexes its sine table in double.
        double index = (double) (yaw * RADIANS_PER_DEGREE) * SIN_SCALE;
        float sin = FlightSin.TABLE[(int) ((long) index & ANGLE_MASK)];
        float cos = FlightSin.TABLE[(int) ((long) (index + 16384.0D) & ANGLE_MASK)];
        return new Vec3d(x * cos - z * sin, y, z * cos + x * sin);
    }

    private static final class FlightSin {
        private static final float[] TABLE = createTable();

        private static float[] createTable() {
            float[] values = new float[ANGLE_MASK + 1];
            for (int i = 0; i < values.length; i++) values[i] = (float) Math.sin(i / SIN_SCALE);
            return values;
        }
    }
}
