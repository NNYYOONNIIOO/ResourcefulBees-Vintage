package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.core.FFDGameplayHooks;

/** One sign item; its clicked face chooses the standing or wall block. */
public final class ItemWaxedSign extends ItemBlock {
    private final BlockWaxedSign.Wall wall;

    public ItemWaxedSign(BlockWaxedSign.Standing standing, BlockWaxedSign.Wall wall) {
        super(standing); // Upstream keeps the BlockItem limit of 64, not the legacy ItemSign limit of 16.
        this.wall = wall;
    }

    private Block blockForFace(EnumFacing face) {
        return face == EnumFacing.UP ? getBlock() : wall;
    }

    private static BlockPos placementPos(World world, BlockPos clicked, EnumFacing face) {
        return world.getBlockState(clicked).getBlock().isReplaceable(world, clicked) ? clicked : clicked.offset(face);
    }

    private boolean canPlaceAt(World world, BlockPos pos, EnumFacing face, EntityPlayer player, ItemStack stack) {
        return face != EnumFacing.DOWN && !stack.isEmpty() && player.canPlayerEdit(pos, face, stack)
                && world.mayPlace(blockForFace(face), pos, false, face, player);
    }

    @Override
    public boolean canPlaceBlockOnSide(World world, BlockPos pos, EnumFacing face, EntityPlayer player, ItemStack stack) {
        // The client checks ItemBlock before sending a placement packet, including on unsupported floors.
        return canPlaceAt(world, placementPos(world, pos, face), face, player, stack);
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                      EnumFacing face, float hitX, float hitY, float hitZ) {
        BlockPos target = placementPos(world, pos, face);
        ItemStack stack = player.getHeldItem(hand);
        if (!canPlaceAt(world, target, face, player, stack)) return EnumActionResult.FAIL;
        if (world.isRemote) return EnumActionResult.SUCCESS;

        IBlockState state = blockForFace(face).getDefaultState();
        if (face == EnumFacing.UP) {
            int rotation = MathHelper.floor((player.rotationYaw + 180.0F) * 16.0F / 360.0F + 0.5D) & 15;
            state = state.withProperty(BlockStandingSign.ROTATION, rotation);
        } else {
            state = state.withProperty(BlockWallSign.FACING, face);
        }
        if (!world.setBlockState(target, FFDGameplayHooks.waterlogPlacedBlockState(state, world, target), 11)) {
            return EnumActionResult.FAIL;
        }
        TileEntity tile = world.getTileEntity(target);
        if (tile instanceof TileEntitySign && !setTileEntityNBT(world, player, target, stack)) {
            player.openEditSign((TileEntitySign) tile);
        }
        if (player instanceof EntityPlayerMP) CriteriaTriggers.PLACED_BLOCK.trigger((EntityPlayerMP) player, target, stack);
        if (!player.capabilities.isCreativeMode) stack.shrink(1);
        return EnumActionResult.SUCCESS;
    }
}
