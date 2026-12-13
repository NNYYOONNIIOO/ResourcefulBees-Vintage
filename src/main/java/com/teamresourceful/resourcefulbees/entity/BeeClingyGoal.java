package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition;
import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition.Type;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.pathfinding.Path;

/** The pinned built-in Clingy follow, not a tame, leash or attack target. */
final class BeeClingyGoal extends EntityAIBase {
    // 26.3 runs this goal on alternate mob ticks; 1.12 updates running goals every tick.
    private static final int REPATH_INTERVAL = 20;

    private final EntityResourcefulBee bee;
    private EntityPlayer target;
    private Path followPath;
    private int recalculate;

    BeeClingyGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override public boolean shouldExecute() {
        target = null;
        BeeAbilityDefinition config = BeeAbilities.first(bee, Type.CLINGY);
        if (config == null) return false;
        double nearest = square(config.followRange());
        for (EntityPlayer player : bee.world.playerEntities) {
            if (!valid(player)) continue;
            double distance = bee.getDistanceSq(player);
            if (distance < nearest) {
                target = player;
                nearest = distance;
            }
        }
        // Only consider the nearest eligible player; do not skip a too-close one for somebody farther away.
        return target != null && nearest > square(config.startDistance());
    }

    private boolean valid(EntityPlayer player) {
        // 1.12 can reuse the same live EntityPlayer when transferring between dimensions.
        return player != null && player.world == bee.world && player.isEntityAlive()
                && !player.isCreative() && !player.isSpectator() && !player.isPotionActive(BeekeeperContent.RESOLVE);
    }

    @Override public boolean shouldContinueExecuting() {
        BeeAbilityDefinition config = BeeAbilities.first(bee, Type.CLINGY);
        if (config == null || !valid(target)) return false;
        double distance = bee.getDistanceSq(target);
        return distance <= square(config.followRange()) && distance > square(config.stopDistance());
    }

    @Override public void startExecuting() { recalculate = 0; }
    @Override public void updateTask() {
        BeeAbilityDefinition config = BeeAbilities.first(bee, Type.CLINGY);
        if (config == null || target == null || target.world != bee.world) return;
        bee.getLookHelper().setLookPositionWithEntity(target, 10F, 10F);
        if (--recalculate <= 0) {
            recalculate = REPATH_INTERVAL;
            if (bee.getNavigator().tryMoveToEntityLiving(target, config.speedModifier())) {
                followPath = bee.getNavigator().getPath();
            }
        }
    }

    private static double square(double value) { return value * value; }

    @Override public void resetTask() {
        // Forge 1.12 can start the next (higher-priority) goal before resetting this one.
        if (followPath != null && bee.getNavigator().getPath() == followPath) bee.getNavigator().clearPath();
        followPath = null;
        target = null;
    }
}
