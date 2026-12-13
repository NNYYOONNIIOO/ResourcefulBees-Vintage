package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.Block;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

/** The fixed 26.3 liquid block property, independent of fluid contact, level and attributes. */
public final class HoneyHorizontalHooks {
    private static final float SPEED_FACTOR = 0.15F;

    private HoneyHorizontalHooks() {}

    public static void afterMove(Entity entity) {
        if (entity.isDead || entity.noClip || (entity.motionX == 0 && entity.motionZ == 0)) return;
        if (entity instanceof EntityPlayer
                && (((EntityPlayer) entity).capabilities.isFlying || ((EntityPlayer) entity).isElytraFlying())) return;

        World world = entity.world;
        BlockPos pos = new BlockPos(entity.posX, entity.posY, entity.posZ); // Forge getPosition() adds +0.5 Y.
        if (!world.isBlockLoaded(pos, false)) return;
        IBlockState state = world.getBlockState(pos);
        Block here = state.getBlock();
        if (!(here instanceof BlockHoneyLiquid)) {
            // Modern grounded entities can prefer a different supporting column. 1.12 has no
            // such support-position tracker; do not infer honey under a solid overhang.
            if (entity.onGround) return;
            float offset = entity instanceof EntityItem || entity instanceof EntityXPOrb ? 0.999999F : 0.500001F;
            if (MathHelper.floor(entity.posY - offset) == pos.getY()) return;
            if (here == Blocks.WATER || here == Blocks.FLOWING_WATER || here == FFDBlocks.BUBBLE_COLUMN) return;
            if (entity instanceof EntityMinecart && BlockRailBase.isRailBlock(state)) return;
            // Leave the existing solid-block movement hooks alone; never stack a second honey factor on them.
            if (here == Blocks.SOUL_SAND || here == FFDBlocks.HONEY_BLOCK || here instanceof BlockCustomHoney) return;
            if (!(world.getBlockState(pos.down()).getBlock() instanceof BlockHoneyLiquid)) return;
        }

        entity.motionX *= SPEED_FACTOR;
        entity.motionZ *= SPEED_FACTOR;
    }
}
