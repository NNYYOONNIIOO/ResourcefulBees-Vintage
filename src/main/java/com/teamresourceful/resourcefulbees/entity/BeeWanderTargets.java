package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.util.Random;

final class BeeWanderTargets {
    private static final double HALF_PI = Math.PI / 2.0D;
    private static final float SQRT_TWO = (float) Math.sqrt(2.0D);

    private BeeWanderTargets() {}

    @Nullable static BlockPos choose(EntityResourcefulBee bee) {
        BlockPos hive = bee.getHivePos();
        // 1.12 getPosition() adds 0.5 to Y; the donor measures from the floored feet block.
        Vec3d look = hive != null && hive.distanceSq(new BlockPos(bee.posX, bee.posY, bee.posZ)) >= 22 * 22
                && validHive(bee, hive)
                ? new Vec3d(hive).addVector(0.5D, 0.5D, 0.5D).subtract(bee.getPositionVector()).normalize()
                : bee.getLook(0.0F);
        int radius = bee.getRNG().nextInt(8) + 8;
        double bearing = MathHelper.atan2(look.z, look.x) - HALF_PI;
        int minY = FFDHeightHooks.minY(bee.world), maxY = FFDHeightHooks.maxYExclusive(bee.world) - 1;
        BlockPos air = sample(bee, radius, bearing, 7, 0, false, minY, maxY);
        return air != null ? air : sample(bee, radius, bearing, 6, -4, true, minY, maxY);
    }

    private static boolean validHive(EntityResourcefulBee bee, BlockPos pos) {
        if (!bee.world.isBlockLoaded(pos)) return false;
        TileEntity hive = bee.world.getTileEntity(pos);
        return BeeReturnGoal.isKnownHive(hive) || hive instanceof TileColonyController && !hive.isInvalid()
                && bee.hasCourierAbility();
    }

    @Nullable private static BlockPos sample(EntityResourcefulBee bee, int radius, double bearing, int vertical,
                                              int verticalBias, boolean allowWater, int minY, int maxY) {
        World world = bee.world;
        Random random = bee.getRNG();
        BlockPos home = bee.hasHome() ? bee.getHomePosition() : null;
        double restrictionRange = bee.getMaximumHomeDistance() + radius + 1.0D;
        boolean restricted = home != null && home.distanceSq(bee.getPosition()) < restrictionRange * restrictionRange;
        BlockPos best = null;
        int bestScore = -1;
        for (int attempt = 0; attempt < 10; ++attempt) {
            double angle = bearing + (2 * random.nextFloat() - 1) * HALF_PI;
            double length = random.nextDouble() * SQRT_TWO * radius;
            double x = -length * Math.sin(angle), z = length * Math.cos(angle);
            if (Math.abs(x) > radius || Math.abs(z) > radius) continue;
            int dx = MathHelper.floor(x), dz = MathHelper.floor(z);
            int dy = random.nextInt(2 * vertical + 1) - vertical + verticalBias;
            if (home != null) {
                dx += (bee.posX > home.getX() ? -1 : 1) * random.nextInt(radius / 2);
                dz += (bee.posZ > home.getZ() ? -1 : 1) * random.nextInt(radius / 2);
            }
            BlockPos target = new BlockPos(bee.posX + dx, bee.posY + dy, bee.posZ + dz);
            if (target.getY() < minY || target.getY() > maxY || restricted && !bee.isWithinHomeDistanceFromPosition(target)
                    || !world.isBlockLoaded(target) || world.isAirBlock(target.down())) continue;

            boolean up = random.nextBoolean() && world.isAirBlock(bee.getPosition().up());
            int spacing = random.nextInt(3) + 1;
            target = adjust(world, target, up ? 1 : -1, spacing, up ? maxY : minY);
            if (!world.isAreaLoaded(target, 1) || !allowWater && BeeWanderTerrain.isWater(world, target)
                    || BeeWanderTerrain.malus(bee, target, minY) != 0.0F) continue;
            int score = world.isAirBlock(target) ? 10 : 0;
            if (score > bestScore) {
                bestScore = score;
                best = target;
            }
        }
        return best;
    }

    private static BlockPos adjust(World world, BlockPos target, int step, int spacing, int boundary) {
        if (!BeeWanderTerrain.blocksMotion(world.getBlockState(target))) return target;
        // The initial step is unconditional. The two scans then use a strict bound.
        BlockPos at = target.add(0, step, 0);
        while ((boundary - at.getY()) * step > 0 && BeeWanderTerrain.blocksMotion(world.getBlockState(at))) {
            at = at.add(0, step, 0);
        }
        for (int i = 0; i < spacing && (boundary - at.getY()) * step > 0; ++i) {
            BlockPos next = at.add(0, step, 0);
            if (BeeWanderTerrain.blocksMotion(world.getBlockState(next))) break;
            at = next;
        }
        return at;
    }
}
