package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.util.math.BlockPos;

/**
 * Default idle goal. As in 26.3, releasing MOVE does not stop the navigator:
 * a competing goal can wait for the in-progress route or explicitly replace it.
 */
final class BeeWanderGoal extends EntityAIBase {
    private final EntityResourcefulBee bee;

    BeeWanderGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override
    public boolean shouldExecute() {
        return bee.getNavigator().noPath() && bee.getRNG().nextInt(10) == 0;
    }

    @Override
    public boolean shouldContinueExecuting() { return !bee.getNavigator().noPath(); }

    @Override
    public void startExecuting() {
        BlockPos target = BeeWanderTargets.choose(bee);
        if (target != null) BeePathNavigation.moveToWanderTarget(bee.getNavigator(), target);
    }
}
