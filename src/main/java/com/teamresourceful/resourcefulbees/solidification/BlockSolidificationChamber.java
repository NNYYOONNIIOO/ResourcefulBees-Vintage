package com.teamresourceful.resourcefulbees.solidification;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockSolidificationChamber extends Block {
    private static final AxisAlignedBB BASE = new AxisAlignedBB(1 / 16D, 0, 1 / 16D, 15 / 16D, 4 / 16D, 15 / 16D);
    private static final AxisAlignedBB SHAFT = new AxisAlignedBB(3 / 16D, 4 / 16D, 3 / 16D, 13 / 16D, 1, 13 / 16D);
    private static final AxisAlignedBB BOUNDS = BASE.union(SHAFT);

    public BlockSolidificationChamber() {
        super(Material.ROCK);
        setSoundType(SoundType.GLASS);
        setHardness(1.5F);
        setResistance(1.5F);
        setHarvestLevel("pickaxe", 0);
        setLightOpacity(0);
        setCreativeTab(CreativeTabs.REDSTONE);
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileSolidificationChamber(); }
    @Override public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.TRANSLUCENT; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) { return BlockFaceShape.UNDEFINED; }
    @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) { return BOUNDS; }

    @Override
    public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB mask,
                                      List<AxisAlignedBB> hits, @Nullable Entity entity, boolean actualState) {
        addCollisionBoxToList(pos, mask, hits, BASE);
        addCollisionBoxToList(pos, mask, hits, SHAFT);
    }

    @Override
    @Nullable
    public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
        RayTraceResult base = rayTrace(pos, start, end, BASE);
        RayTraceResult shaft = rayTrace(pos, start, end, SHAFT);
        if (base == null) return shaft;
        if (shaft == null) return base;
        return base.hitVec.squareDistanceTo(start) < shaft.hitVec.squareDistanceTo(start) ? base : shaft;
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                    EnumFacing side, float x, float y, float z) {
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileSolidificationChamber)) return false;
        if (!world.isRemote) {
            TileSolidificationChamber chamber = (TileSolidificationChamber) tile;
            if (HoneyTransfers.bucket(chamber.tank(), player, hand) || HoneyTransfers.bottle(chamber.tank(), player, hand)) return true;
            if (!player.isSneaking()) player.openGui(ResourcefulBees.MOD_ID, PortGui.SOLIDIFICATION, world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }
}
