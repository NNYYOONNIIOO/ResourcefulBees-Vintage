package com.teamresourceful.resourcefulbees.beehouse;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;

import java.util.Random;

public final class BlockBeeHouseTop extends BeeHousePart {
    public BlockBeeHouseTop() { super(true, 5F, 6F); }

    @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.INVISIBLE; }
    @Override public Item getItemDropped(IBlockState state, Random random, int fortune) { return Items.AIR; }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                               EnumFacing side, float x, float y, float z) {
        BlockPos below = pos.down();
        Block base = world.getBlockState(below).getBlock();
        return base instanceof BlockBeeHouse && ((BlockBeeHouse) base).open(world, below, player);
    }

    @Override public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos from) {
        if (!(world.getBlockState(pos.down()).getBlock() instanceof BlockBeeHouse)) world.setBlockToAir(pos);
    }

    @Override public void breakBlock(World world, BlockPos pos, IBlockState state) {
        super.breakBlock(world, pos, state);
        BlockPos below = pos.down();
        // Neighbor removal sees the already-replaced state, preventing recursive teardown/drops.
        if (!world.isRemote && world.getBlockState(below).getBlock() instanceof BlockBeeHouse) world.destroyBlock(below, true);
    }

    @Override public ItemStack getPickBlock(IBlockState state, RayTraceResult target, World world, BlockPos pos, EntityPlayer player) {
        BlockPos below = pos.down();
        IBlockState base = world.getBlockState(below);
        return base.getBlock() instanceof BlockBeeHouse ? base.getBlock().getPickBlock(base, target, world, below, player) : ItemStack.EMPTY;
    }
}
