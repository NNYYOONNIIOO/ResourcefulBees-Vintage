package com.teamresourceful.resourcefulbees.goldrose;

import net.minecraft.block.BlockBush;
import net.minecraft.block.IGrowable;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.Random;

import static net.minecraft.block.BlockDoublePlant.EnumBlockHalf.LOWER;
import static net.minecraft.block.BlockDoublePlant.EnumBlockHalf.UPPER;
import static net.minecraft.block.BlockDoublePlant.HALF;

/** The 26.3 tall flower is its own block, with no vanilla double-plant variant or facing. */
final class BlockGoldRoseBush extends BlockBush implements IGrowable {
    BlockGoldRoseBush() {
        setDefaultState(blockState.getBaseState().withProperty(HALF, LOWER));
        setSoundType(SoundType.PLANT);
        setHardness(0);
        setTickRandomly(false);
    }

    @Override
    protected BlockStateContainer createBlockState() {
        return new BlockStateContainer(this, HALF);
    }

    @Override
    public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(HALF, (meta & 8) == 0 ? LOWER : UPPER);
    }

    @Override
    public int getMetaFromState(IBlockState state) {
        return state.getValue(HALF) == UPPER ? 8 : 0;
    }

    @Override
    public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
        return FULL_BLOCK_AABB;
    }

    @Override
    public EnumOffsetType getOffsetType() {
        return EnumOffsetType.XZ;
    }

    @Override
    protected boolean canSustainBush(IBlockState soil) {
        // Dirt covers the legacy coarse dirt and podzol metadata; the 26.3 tag also includes mycelium.
        return super.canSustainBush(soil) || soil.getBlock() == Blocks.MYCELIUM;
    }

    @Override
    public boolean canPlaceBlockAt(World world, BlockPos pos) {
        BlockPos upper = pos.up();
        return !world.isOutsideBuildHeight(pos) && !world.isOutsideBuildHeight(upper)
                && super.canPlaceBlockAt(world, pos)
                && world.getBlockState(upper).getBlock().isReplaceable(world, upper);
    }

    IBlockState upperState() {
        return getDefaultState().withProperty(HALF, UPPER);
    }

    @Override
    public boolean canBlockStay(World world, BlockPos pos, IBlockState state) {
        if (state.getBlock() != this) return super.canBlockStay(world, pos, state);
        if (state.getValue(HALF) == UPPER) return hasLower(world, pos.down());
        IBlockState upper = world.getBlockState(pos.up());
        return upper.getBlock() == this && upper.getValue(HALF) == UPPER && super.canBlockStay(world, pos, state);
    }

    private boolean hasLower(World world, BlockPos pos) {
        IBlockState lower = world.getBlockState(pos);
        return lower.getBlock() == this && lower.getValue(HALF) == LOWER;
    }

    @Override
    public void onBlockHarvested(World world, BlockPos pos, IBlockState state, EntityPlayer player) {
        // Otherwise removing the upper half would make the lower half drop from the neighbor update.
        if (player.capabilities.isCreativeMode && state.getValue(HALF) == UPPER && hasLower(world, pos.down())) {
            world.setBlockState(pos.down(), Blocks.AIR.getDefaultState(), 2);
        }
    }

    @Override
    public Item getItemDropped(IBlockState state, Random random, int fortune) {
        return state.getValue(HALF) == LOWER ? Item.getItemFromBlock(this) : Items.AIR;
    }

    @Override
    public boolean canGrow(World world, BlockPos pos, IBlockState state, boolean isClient) {
        return true;
    }

    @Override
    public boolean canUseBonemeal(World world, Random random, BlockPos pos, IBlockState state) {
        return true;
    }

    @Override
    public void grow(World world, Random random, BlockPos pos, IBlockState state) {
        // TallFlowerBlock drops exactly one copy at the bone meal target, without changing the plant.
        spawnAsEntity(world, pos, new ItemStack(this));
    }
}
