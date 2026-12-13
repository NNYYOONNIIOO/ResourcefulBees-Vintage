package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAISwimming;

/** RB floating with Forge's navigator, jump mutex and one 80% draw per update. */
final class BeeFloatingGoal extends EntityAISwimming {
    private static final double FLOAT_THRESHOLD = 0.4D;
    private final EntityResourcefulBee bee;

    BeeFloatingGoal(EntityResourcefulBee bee) {
        super(bee);
        this.bee = bee;
    }

    @Override
    public boolean shouldExecute() {
        // Use the engine's refreshed wet flag. The goal alone must never request a dry jump.
        if (!bee.isInWater() || !BeeWaterContact.canSample(bee)) return super.shouldExecute();
        BeeWaterContact contact = BeeWaterContact.sample(bee.world, bee.getEntityBoundingBox());
        return eligibleWhileWet(contact, bee.getEyeHeight()) || bee.isInLava();
    }

    @Override
    public void updateTask() {
        if (bee.getRNG().nextFloat() < 0.8F) bee.requestFloatingJump();
    }

    static boolean eligibleWhileWet(BeeWaterContact contact, float eyeHeight) {
        // A stock-only wet flag can come from a hook or the old box; do not override it here.
        if (!contact.isWet()) return true;
        double threshold = (double) eyeHeight < FLOAT_THRESHOLD ? 0D : FLOAT_THRESHOLD;
        return contact.depth() > threshold;
    }
}
