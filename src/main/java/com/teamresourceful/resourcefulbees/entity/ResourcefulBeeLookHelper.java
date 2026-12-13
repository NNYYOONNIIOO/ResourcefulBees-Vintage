package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.ai.EntityLookHelper;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;

/** 26.3 bee gaze, used only by our bees. The vanilla 1.12 helper always zeroes pitch. */
final class ResourcefulBeeLookHelper extends EntityLookHelper {
    private static final double AXIS_EPSILON = 1.0E-5F;
    private static final double DEG_PER_RAD = 180.0F / (float) Math.PI;
    private static final float MAX_HEAD_FROM_BODY = 75F;
    private final EntityResourcefulBee bee;
    private int remaining;
    private float yawSpeed, pitchSpeed;

    private ResourcefulBeeLookHelper(EntityResourcefulBee bee) {
        super(bee);
        this.bee = bee;
    }

    static void install(EntityResourcefulBee bee) {
        // EntityLiving ticks this field directly in its controls phase, not through getLookHelper().
        try { LookField.HELPER.set(bee, new ResourcefulBeeLookHelper(bee)); }
        catch (IllegalAccessException e) { throw new IllegalStateException("Could not install the resource bee look helper", e); }
    }

    @Override public void setLookPositionWithEntity(Entity target, float yawSpeed, float pitchSpeed) {
        setLookPosition(target.posX, target.posY + target.getEyeHeight(), target.posZ, yawSpeed, pitchSpeed);
    }

    @Override public void setLookPosition(double x, double y, double z, float yawSpeed, float pitchSpeed) {
        super.setLookPosition(x, y, z, yawSpeed, pitchSpeed);
        this.yawSpeed = yawSpeed;
        this.pitchSpeed = pitchSpeed;
        remaining = 2;
    }

    @Override public boolean getIsLooking() { return remaining > 0; }

    @Override public void onUpdateLook() {
        if (bee.getAnger() > 0) return;
        if (!bee.isPollinating()) bee.rotationPitch = 0F;
        if (remaining > 0) {
            --remaining;
            double dx = getLookPosX() - bee.posX;
            double dy = getLookPosY() - (bee.posY + bee.getEyeHeight());
            double dz = getLookPosZ() - bee.posZ;
            bee.rotationYawHead = nextHeadYaw(bee.rotationYawHead, dx, dz, yawSpeed);
            bee.rotationPitch = nextPitch(bee.rotationPitch, dx, dy, dz, pitchSpeed);
        } else {
            bee.rotationYawHead = rotate(bee.rotationYawHead, bee.renderYawOffset, 10F);
        }
        if (!bee.getNavigator().noPath()) {
            bee.rotationYawHead = clampHead(bee.rotationYawHead, bee.renderYawOffset);
        }
    }

    static float nextHeadYaw(float current, double dx, double dz, float speed) {
        if (Math.abs(dz) <= AXIS_EPSILON && Math.abs(dx) <= AXIS_EPSILON) return current;
        return rotate(current, (float) (MathHelper.atan2(dz, dx) * DEG_PER_RAD) - 90F, speed);
    }

    static float nextPitch(float current, double dx, double dy, double dz, float speed) {
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (Math.abs(dy) <= AXIS_EPSILON && Math.abs(horizontal) <= AXIS_EPSILON) return current;
        return MathHelper.clamp(rotate(current, (float) -(MathHelper.atan2(dy, horizontal) * DEG_PER_RAD), speed) % 360F, -90F, 90F);
    }

    static float clampHead(float head, float body) {
        float diff = MathHelper.wrapDegrees(body - head);
        return body - MathHelper.clamp(diff, -MAX_HEAD_FROM_BODY, MAX_HEAD_FROM_BODY);
    }

    private static float rotate(float current, float target, float speed) {
        return current + MathHelper.clamp(MathHelper.wrapDegrees(target - current), -speed, speed);
    }

    private static final class LookField {
        static final Field HELPER = ReflectionHelper.findField(EntityLiving.class,
                new String[]{"lookHelper", "field_70749_g"});
    }
}
