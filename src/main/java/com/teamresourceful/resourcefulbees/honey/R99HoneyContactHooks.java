package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.entity.EntityBee;

/** R99 supplements only Forge's missed full-body contact with eligible honey. */
public final class R99HoneyContactHooks {
    private static final double EDGE = 0.001D;
    private static final double LEGACY_WATER_INSET = (double) 0.4F;

    private R99HoneyContactHooks() {}

    /** Keep Forge's hit unchanged; add honey only when its shortened query missed it. */
    public static boolean includeMissedContact(boolean forgeHit, Entity entity) {
        if (forgeHit) return true;
        if (!(entity instanceof EntityLivingBase) || entity instanceof EntityBee) return false;
        return intersectsHoneyForLegacyWetness(entity.world, entity.getEntityBoundingBox());
    }

    private static boolean intersectsHoneyForLegacyWetness(World world, AxisAlignedBB body) {
        AxisAlignedBB box = body.shrink(EDGE);
        int minX = MathHelper.floor(box.minX), maxX = MathHelper.ceil(box.maxX);
        int minY = MathHelper.floor(box.minY), maxY = MathHelper.ceil(box.maxY);
        int minZ = MathHelper.floor(box.minZ), maxZ = MathHelper.ceil(box.maxZ);
        AxisAlignedBB legacy = body.grow(0D, -LEGACY_WATER_INSET, 0D).shrink(EDGE);
        int legacyMinY = MathHelper.floor(legacy.minY), legacyMaxY = MathHelper.ceil(legacy.maxY);
        // The R98 block callback already handles rows visited by the native query.
        if ((minY >= legacyMinY && maxY <= legacyMaxY) || minX >= maxX || minY >= maxY || minZ >= maxZ
                || !world.isAreaLoaded(
                new BlockPos(minX - 1, minY, minZ - 1), new BlockPos(maxX, maxY - 1, maxZ), false)) return false;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                if (y >= legacyMinY && y < legacyMaxY) continue;
                for (int z = minZ; z < maxZ; z++) {
                    pos.setPos(x, y, z);
                    IBlockState state = world.getBlockState(pos);
                    if (!(state.getBlock() instanceof BlockHoneyLiquid)) continue;
                    BlockHoneyLiquid honey = (BlockHoneyLiquid) state.getBlock();
                    if (honey.allowsSupplementalWetness() && y + (double) honey.surfaceHeight(state, world, pos) >= box.minY) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
