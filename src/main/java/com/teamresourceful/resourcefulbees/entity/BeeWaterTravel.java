package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.MoverType;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** One water travel step; only the resource bee should opt in after checking its water contact. */
final class BeeWaterTravel {
    private BeeWaterTravel() {}

    static void travel(EntityLivingBase bee, float strafe, float vertical, float forward, float waterSlowDown) {
        double startY = bee.posY;
        double entryVelocityY = bee.motionY;
        double gravity = bee.hasNoGravity() ? 0D : 0.08D;
        boolean sprinting = bee.isSprinting();
        float drag = sprinting ? 0.9F : waterSlowDown;
        float gain = 0.02F;
        // Project the legacy vanilla enchantment onto the 26.3 efficiency range. Default bees have none.
        float efficiency = Math.min(EnchantmentHelper.getDepthStriderModifier(bee), 3) / 3.0F;
        if (!bee.onGround) efficiency *= 0.5F;
        if (efficiency > 0F) {
            drag += (0.54600006F - drag) * efficiency;
            gain += (bee.getAIMoveSpeed() - gain) * efficiency;
        }

        // Same 26.3 input vector as dry flight, but only this call uses the water gain.
        Vec3d input = ResourcefulBeeMoveHelper.relativeInput(strafe, vertical, forward, gain, bee.rotationYaw);
        bee.motionX += input.x;
        bee.motionY += input.y;
        bee.motionZ += input.z;
        bee.move(MoverType.SELF, bee.motionX, bee.motionY, bee.motionZ);
        double moveY = bee.collidedHorizontally && bee.isOnLadder() ? 0.2D : bee.motionY;
        bee.motionX *= drag;
        bee.motionY = BeeWaterMotion.verticalAfterMove(entryVelocityY, moveY, gravity, sprinting);
        bee.motionZ *= drag;
        // This obfuscated vanilla method returns true for a collision-free, liquid-free offset.
        if (bee.collidedHorizontally && bee.isOffsetPositionInLiquid(bee.motionX,
                bee.motionY + (double) 0.6F - bee.posY + startY, bee.motionZ)) {
            bee.motionY = (double) 0.3F;
        }

        // Preserve the 1.12.2 travel tail; the caller does not run super.travel on this branch.
        bee.prevLimbSwingAmount = bee.limbSwingAmount;
        double dx = bee.posX - bee.prevPosX, dz = bee.posZ - bee.prevPosZ;
        float swing = Math.min(MathHelper.sqrt(dx * dx + dz * dz) * 4F, 1F);
        bee.limbSwingAmount += (swing - bee.limbSwingAmount) * 0.4F;
        bee.limbSwing += bee.limbSwingAmount;
    }
}
