package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/** The fixed 26.3 registers every RB honey as water-like, including non-swimmable honey. */
public final class HoneyFallHooks {
    private static final double MARGIN = 0.001D;

    private HoneyFallHooks() {}

    /** Supplement the legacy wet scan only on the native entity base tick. */
    public static void resetDistanceOnContact(Entity entity) {
        // Preserve 1.12's existing exclusion of passengers from boat-water interaction.
        if (entity.fallDistance != 0F && !(entity.getRidingEntity() instanceof EntityBoat)
                && intersectsHoney(entity.world, entity.getEntityBoundingBox())) {
            entity.fallDistance = 0F;
        }
    }

    /** For living entities, the modern movement check can refresh fluid contact before counting the step. */
    public static boolean skipAirborneDistance(Entity entity) {
        // Use current contact, not Forge's swim-gated WATER flag; do not clear any previous distance here.
        return entity instanceof EntityLivingBase && !(entity.getRidingEntity() instanceof EntityBoat)
                && intersectsHoney(entity.world, entity.getEntityBoundingBox());
    }

    static boolean intersectsHoney(World world, AxisAlignedBB body) {
        AxisAlignedBB box = body.shrink(MARGIN);
        int minX = MathHelper.floor(box.minX), maxX = MathHelper.ceil(box.maxX);
        int minY = MathHelper.floor(box.minY), maxY = MathHelper.ceil(box.maxY);
        int minZ = MathHelper.floor(box.minZ), maxZ = MathHelper.ceil(box.maxZ);
        // Project the modern loaded-chunk border without asking the legacy provider to generate it.
        if (minX >= maxX || minY >= maxY || minZ >= maxZ || !world.isAreaLoaded(
                new BlockPos(minX - 1, minY, minZ - 1), new BlockPos(maxX + 1, maxY - 1, maxZ + 1), false)) return false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = minZ; z < maxZ; z++) {
                    pos.setPos(x, y, z);
                    IBlockState state = world.getBlockState(pos);
                    if (state.getBlock() instanceof BlockHoneyLiquid && y + (double)
                            ((BlockHoneyLiquid) state.getBlock()).surfaceHeight(state, world, pos) >= box.minY) return true;
                }
            }
        }
        return false;
    }
}
