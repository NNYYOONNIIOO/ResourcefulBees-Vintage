package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.material.Material;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.util.Random;

/** The experimental two-pass idle worker, distinct from the default one-shot wander. */
final class BeeWanderWorkerGoal extends EntityAIBase {
    private static final int SAMPLES_PER_PASS = 9;
    private final EntityResourcefulBee bee;
    private final WalkNodeProcessor walkNodes = new WalkNodeProcessor();
    private int radius, samples;
    private boolean groundPass, restricted;
    private double direction, bestWeight;
    @Nullable private BlockPos best;

    BeeWanderWorkerGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override public boolean shouldExecute() {
        return !bee.world.isRemote && bee.getNavigator().noPath() && bee.getRNG().nextInt(10) == 0;
    }

    @Override public void startExecuting() {
        samples = 0;
        groundPass = false;
        best = null;
        bestWeight = Double.NEGATIVE_INFINITY;
        BlockPos hive = bee.getHivePos();
        Vec3d look;
        if (hive != null && bee.getDistanceSqToCenter(hive) >= 22 * 22 && bee.world.isBlockLoaded(hive)
                && BeeReturnGoal.isKnownHive(bee.world.getTileEntity(hive))) {
            look = new Vec3d(hive).addVector(0.5, 0.5, 0.5).subtract(bee.getPositionVector()).normalize();
        } else look = bee.getLook(0);
        direction = MathHelper.atan2(look.z, look.x) - Math.PI / 2;
        radius = 8 + bee.getRNG().nextInt(8);
        double range = bee.getMaximumHomeDistance() + radius + 1;
        restricted = bee.hasHome() && bee.getHomePosition().distanceSq(bee.getPosition()) < range * range;
    }

    @Override public boolean shouldContinueExecuting() {
        // The pinned worker reports work even when the second pass found no candidate.
        return samples < SAMPLES_PER_PASS || groundPass || best == null;
    }

    @Override public void updateTask() {
        // Each pass has a fixed number of cheap candidates. No wall-clock spinning on the server thread.
        if (samples == SAMPLES_PER_PASS && best == null && !groundPass) {
            groundPass = true;
            samples = 0;
        }
        while (samples < SAMPLES_PER_PASS) {
            ++samples;
            sample();
        }
    }

    @Override public void resetTask() {
        // The legacy selector may interrupt this task for a new MOVE goal. Do not overwrite its path.
        if (samples == SAMPLES_PER_PASS && best != null && !bee.isPollinating()
                && bee.getNavigator().noPath()) {
            BeePathNavigation.moveToWanderTarget(bee.getNavigator(), best);
        }
    }

    private void sample() {
        Random random = bee.getRNG();
        double angle = direction + (2 * random.nextFloat() - 1) * Math.PI / 2;
        double length = random.nextDouble() * Math.sqrt(2) * radius;
        double x = -length * MathHelper.sin((float) angle), z = length * MathHelper.cos((float) angle);
        if (Math.abs(x) > radius || Math.abs(z) > radius) return;
        int dx = MathHelper.floor(x), dz = MathHelper.floor(z);
        int dy = groundPass ? random.nextInt(13) - 10 : random.nextInt(15) - 7;
        if (bee.hasHome()) {
            BlockPos center = bee.getHomePosition();
            dx += (bee.posX > center.getX() ? -1 : 1) * random.nextInt(radius / 2);
            dz += (bee.posZ > center.getZ() ? -1 : 1) * random.nextInt(radius / 2);
        }
        BlockPos target = new BlockPos(bee.posX + dx, bee.posY + dy, bee.posZ + dz);
        if (!loaded(target) || !loaded(target.down()) || bee.world.isAirBlock(target.down())
                || (restricted && !bee.isWithinHomeDistanceFromPosition(target))) return;
        boolean up = random.nextBoolean() && bee.world.isAirBlock(bee.getPosition().up());
        target = adjust(target, up ? 1 : -1, random.nextInt(3) + 1);
        if (!loaded(target) || !bee.world.isAreaLoaded(target, 1)
                || (!groundPass && bee.world.getBlockState(target).getMaterial() == Material.WATER)
                || bee.getPathPriority(walkNodes.getPathNodeType(bee.world, target.getX(), target.getY(), target.getZ())) != 0F) return;
        double weight = bee.getBlockPathWeight(target);
        if (weight > bestWeight) {
            bestWeight = weight;
            best = target;
        }
    }

    private BlockPos adjust(BlockPos target, int directionY, int spacing) {
        if (!blocksMotion(target)) return target;
        do target = target.add(0, directionY, 0);
        while (loaded(target) && blocksMotion(target));
        for (int i = 0; i < spacing; i++) {
            BlockPos next = target.add(0, directionY, 0);
            if (!loaded(next) || blocksMotion(next)) break;
            target = next;
        }
        return target;
    }

    private boolean loaded(BlockPos pos) {
        return pos.getY() >= FFDHeightHooks.minY(bee.world) && pos.getY() < FFDHeightHooks.maxYExclusive(bee.world) && bee.world.isBlockLoaded(pos);
    }

    private boolean blocksMotion(BlockPos pos) { return bee.world.getBlockState(pos).getMaterial().blocksMovement(); }
}
