package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** Client half of the upstream entity slide/landing events, scoped to Resourceful Bees blocks. */
public final class HoneyContactParticles {
    private HoneyContactParticles() {}

    public static void render(@Nullable Entity entity, boolean landing) {
        if (entity == null || !entity.world.isRemote || (landing && !(entity instanceof EntityLivingBase))) return;
        IBlockState state = contactState(entity, () -> FFDItems.effectiveBlock(FFDBlocks.HONEY_BLOCK).getDefaultState());
        if (state.getMaterial() == Material.AIR) return;
        int stateId = Block.getStateId(state);
        int count = landing ? 10 : 5;
        for (int i = 0; i < count; i++) {
            entity.world.spawnParticle(EnumParticleTypes.BLOCK_CRACK, entity.posX, entity.posY, entity.posZ,
                    0D, 0D, 0D, stateId);
        }
    }

    static IBlockState contactState(Entity entity, Supplier<IBlockState> fallback) {
        World world = entity.world;
        AxisAlignedBB box = entity.getEntityBoundingBox().grow(0.1D);
        BlockPos min = new BlockPos(box.minX, box.minY, box.minZ);
        BlockPos max = new BlockPos(box.maxX, box.maxY, box.maxZ);
        for (BlockPos pos : BlockPos.getAllInBoxMutable(min, max)) {
            IBlockState state = world.getBlockState(pos);
            if (state.getBlock() instanceof BlockCustomHoney) return state;
        }
        // 1.12 lacks the later cached supporting position. Fall back to the block directly beneath the feet.
        BlockPos feet = new BlockPos(entity.posX, entity.posY - 1.0E-5F, entity.posZ);
        IBlockState support = world.getBlockState(feet);
        return support.getBlock().isAir(support, world, feet) ? fallback.get() : support;
    }
}
