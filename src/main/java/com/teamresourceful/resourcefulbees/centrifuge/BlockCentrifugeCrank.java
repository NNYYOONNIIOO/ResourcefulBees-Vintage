package com.teamresourceful.resourcefulbees.centrifuge;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

public final class BlockCentrifugeCrank extends Block {
    private static final AxisAlignedBB SHAPE = new AxisAlignedBB(2 / 16D, 0, 2 / 16D, 14 / 16D, 6 / 16D, 14 / 16D);

    public BlockCentrifugeCrank() {
        super(Material.WOOD);
        setSoundType(SoundType.WOOD);
        setHardness(2F);
        setResistance(2F);
        setCreativeTab(CreativeTabs.REDSTONE);
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileCentrifugeCrank(); }
    @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.ENTITYBLOCK_ANIMATED; }
    @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) { return SHAPE; }
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) { return BlockFaceShape.UNDEFINED; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }

    @Override
    public boolean canPlaceBlockAt(World world, BlockPos pos) {
        return world.getBlockState(pos.down()).getBlock() instanceof BlockCentrifuge && super.canPlaceBlockAt(world, pos);
    }

    @Override
    public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos from) {
        if (!world.isRemote && !(world.getBlockState(pos.down()).getBlock() instanceof BlockCentrifuge)) world.destroyBlock(pos, true);
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                    EnumFacing side, float x, float y, float z) {
        if (!player.getHeldItem(hand).isEmpty()) return false;
        IBlockState below = world.getBlockState(pos.down());
        if (!(below.getBlock() instanceof BlockCentrifuge) || !below.getValue(BlockCentrifuge.USABLE)) return false;
        TileEntity tile = world.getTileEntity(pos.down());
        if (!world.isRemote && tile instanceof TileCentrifuge) ((TileCentrifuge) tile).crank();
        return true;
    }
}
