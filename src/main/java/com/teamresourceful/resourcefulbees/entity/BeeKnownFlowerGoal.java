package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.RandomPositionGenerator;
import net.minecraft.pathfinding.Path;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Fallback for an existing flower address, never another flower search. */
final class BeeKnownFlowerGoal extends EntityAIBase {
    private static final int TRAVEL_UPDATES = 1200;
    static final int DISTANCE_LIMIT_SQ = 48 * 48;
    private final EntityResourcefulBee bee;
    private final BeePollinationGoal pollination;
    private int elapsed;
    private Path flight;

    BeeKnownFlowerGoal(EntityResourcefulBee bee, BeePollinationGoal pollination) {
        this.bee = bee;
        this.pollination = pollination;
        setMutexBits(1);
    }

    @Override public boolean shouldExecute() {
        if (bee.world.isRemote || bee.getAnger() > 0 || bee.hasHome() || !bee.tiredOfLookingForKnownFlower()) return false;
        BlockPos target = pollination.knownFlower();
        return target != null && target.distanceSq(bee.getPosition()) >= 4;
    }

    @Override public boolean shouldContinueExecuting() { return shouldExecute(); }
    @Override public void startExecuting() { elapsed = 0; }
    @Override public void resetTask() {
        if (flight != null && bee.getNavigator().getPath() == flight) bee.getNavigator().clearPath();
        flight = null;
    }

    @Override public void updateTask() {
        BlockPos target = pollination.knownFlower();
        if (target == null) return;
        if (++elapsed > TRAVEL_UPDATES || (bee.getNavigator().noPath() && target.distanceSq(bee.getPosition()) >= DISTANCE_LIMIT_SQ)) {
            // This inherited drop is intentionally not covered by the pollination timeout guard.
            pollination.forgetFlower();
            bee.setPollinationCooldown(20 + bee.getRNG().nextInt(41));
        } else if (bee.getNavigator().noPath()) {
            flyTowards(bee, target);
            flight = bee.getNavigator().getPath();
        }
    }

    static void flyTowards(EntityResourcefulBee bee, BlockPos target) {
        BlockPos origin = bee.getPosition();
        int manhattan = Math.abs(origin.getX() - target.getX()) + Math.abs(origin.getY() - target.getY())
                + Math.abs(origin.getZ() - target.getZ());
        int horizontal = manhattan < 15 ? manhattan / 2 : 6;
        int vertical = manhattan < 15 ? manhattan / 2 : 8;
        // Use the legacy flying navigator in already-loaded terrain.
        if (!bee.world.isAreaLoaded(origin, Math.max(horizontal, vertical) + 1)) return;
        Vec3d step = RandomPositionGenerator.findRandomTargetBlockTowards(bee, horizontal, vertical,
                new Vec3d(target).addVector(0.5, 0, 0.5));
        if (step != null) bee.getNavigator().tryMoveToXYZ(step.x, step.y, step.z, 1.0D);
    }
}
