package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.player.EntityPlayer;

import javax.annotation.Nullable;

/** The stock 1.12 temptation goal requires a ground navigator and a fixed list of items. */
final class BeeTemptGoal extends EntityAIBase {
    private final EntityResourcefulBee bee;
    @Nullable
    private EntityPlayer player;
    private int cooldown;

    BeeTemptGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(3);
    }

    @Override
    public boolean shouldExecute() {
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        player = bee.world.getClosestPlayerToEntity(bee, 8.0D);
        return player != null && (bee.isBreedingItem(player.getHeldItemMainhand()) || bee.isBreedingItem(player.getHeldItemOffhand()));
    }

    @Override
    public boolean shouldContinueExecuting() { return shouldExecute(); }

    @Override
    public void resetTask() {
        player = null;
        bee.getNavigator().clearPath();
        cooldown = 100;
    }

    @Override
    public void updateTask() {
        if (player == null) return;
        bee.getLookHelper().setLookPositionWithEntity(player, bee.getHorizontalFaceSpeed() + 20.0F, bee.getVerticalFaceSpeed());
        if (bee.getDistanceSq(player) < 6.25D) bee.getNavigator().clearPath();
        else bee.getNavigator().tryMoveToEntityLiving(player, 1.25D);
    }
}
