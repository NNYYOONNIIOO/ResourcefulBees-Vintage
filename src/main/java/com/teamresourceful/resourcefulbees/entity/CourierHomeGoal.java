package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import javax.annotation.Nullable;

/** Idle registered courier returns through the controller's front face. */
final class CourierHomeGoal extends EntityAIBase {
    private final EntityResourcefulBee bee;
    private int repath;
    private int retry;
    private CourierFlightPath flight;

    CourierHomeGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Nullable private TileColonyController destination() {
        if (!(bee.world instanceof WorldServer) || bee.isAIDisabled() || !bee.hasCourierAbility() || !bee.courier().canReturn()
                || bee.getAttackTarget() != null || bee.isPollinating()) return null;
        TileColonyController tile = bee.courier().loadedController((WorldServer) bee.world);
        return tile != null && tile.couriers().canStore(bee) ? tile : null;
    }

    @Override public boolean shouldExecute() {
        if (retry > 0) { --retry; return false; }
        return destination() != null;
    }

    @Override public boolean shouldContinueExecuting() { return retry == 0 && destination() != null; }

    @Override public void startExecuting() {
        repath = 0;
        flight = new CourierFlightPath(bee, (WorldServer) bee.world);
    }

    @Override public void updateTask() {
        TileColonyController tile = destination();
        BlockPos entrance = tile == null ? null : tile.couriers().entrance((WorldServer) bee.world);
        if (entrance == null) { fail(); return; }
        double x = entrance.getX() + .5, y = entrance.getY() + .5, z = entrance.getZ() + .5;
        if (bee.getDistanceSq(x, y, z) <= 1D) {
            bee.getNavigator().clearPath();
            if (!tile.couriers().store(bee)) fail();
        } else if (bee.getNavigator().noPath() && flight.moveIfClear(entrance)) {
            repath = 0;
        } else if (--repath <= 0) {
            repath = 20;
            if (!flight.moveTo(entrance)) fail();
        }
    }

    private void fail() { bee.getNavigator().clearPath(); retry = 40; }
    @Override public void resetTask() { bee.getNavigator().clearPath(); }
}
