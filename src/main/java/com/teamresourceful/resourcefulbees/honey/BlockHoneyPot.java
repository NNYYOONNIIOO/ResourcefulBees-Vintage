package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.IStringSerializable;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockHoneyPot extends Block {
    public enum Lid implements IStringSerializable {
        CLOSED("closed"), OPEN("open");
        private final String name;
        Lid(String name) { this.name = name; }
        @Override public String getName() { return name; }
    }
    public static final PropertyEnum<Lid> LID = PropertyEnum.create("lid", Lid.class);
    private static final AxisAlignedBB BODY = new AxisAlignedBB(0.125, 0, 0.125, 0.875, 0.625, 0.875);
    private static final AxisAlignedBB NECK = new AxisAlignedBB(0.3125, 0.625, 0.3125, 0.6875, 0.6875, 0.6875);
    private static final AxisAlignedBB TOP = new AxisAlignedBB(0.1875, 0.6875, 0.1875, 0.8125, 0.8125, 0.8125);
    private static final AxisAlignedBB KNOB = new AxisAlignedBB(0.4375, 0.8125, 0.4375, 0.5625, 0.9375, 0.5625);
    private static final AxisAlignedBB[] OPEN = { BODY, NECK };
    private static final AxisAlignedBB[] CLOSED = { BODY, NECK, TOP, KNOB };
    private static final AxisAlignedBB OPEN_BOUNDS = BODY.union(NECK), CLOSED_BOUNDS = BODY.union(KNOB);

    public BlockHoneyPot() {
        super(Material.ROCK);
        setSoundType(SoundType.STONE);
        setHardness(1.5F);
        setResistance(1.5F);
        setHarvestLevel("pickaxe", 0);
        setLightOpacity(0);
        setDefaultState(blockState.getBaseState().withProperty(LID, Lid.CLOSED));
        setCreativeTab(CreativeTabs.DECORATIONS);
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, LID); }
    @Override public int getMetaFromState(IBlockState state) { return state.getValue(LID) == Lid.OPEN ? 1 : 0; }
    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(LID, (meta & 1) == 1 ? Lid.OPEN : Lid.CLOSED); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileHoneyPot(); }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing side) {
        return BlockFaceShape.UNDEFINED;
    }

    @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
        return state.getValue(LID) == Lid.OPEN ? OPEN_BOUNDS : CLOSED_BOUNDS;
    }

    private static AxisAlignedBB[] shape(IBlockState state) { return state.getValue(LID) == Lid.OPEN ? OPEN : CLOSED; }

    @Override public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB entityBox,
                                                List<AxisAlignedBB> boxes, @Nullable Entity entity, boolean actualState) {
        for (AxisAlignedBB part : shape(state)) addCollisionBoxToList(pos, entityBox, boxes, part);
    }

    @Nullable @Override public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
        RayTraceResult nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (AxisAlignedBB part : shape(state)) {
            RayTraceResult hit = rayTrace(pos, start, end, part);
            if (hit != null && hit.hitVec.squareDistanceTo(start) < distance) {
                nearest = hit;
                distance = hit.hitVec.squareDistanceTo(start);
            }
        }
        return nearest;
    }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                              EnumFacing side, float hitX, float hitY, float hitZ) {
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileHoneyPot)) return false;
        if (!world.isRemote) {
            if (player.getHeldItem(hand).getItem() instanceof ItemHoneyDipper) {
                world.setBlockState(pos, state.withProperty(LID, state.getValue(LID) == Lid.CLOSED ? Lid.OPEN : Lid.CLOSED));
            } else {
                TileHoneyPot pot = (TileHoneyPot) tile;
                if (!HoneyTransfers.bucket(pot.tank(), player, hand) && !HoneyTransfers.bottle(pot.tank(), player, hand) && !player.isSneaking()) {
                    player.openGui(ResourcefulBees.MOD_ID, PortGui.HONEY_POT, world, pos.getX(), pos.getY(), pos.getZ());
                }
            }
        }
        return true;
    }

    @Override public boolean removedByPlayer(IBlockState state, World world, BlockPos pos, EntityPlayer player, boolean willHarvest) {
        // Forge obtains loot after removing a block by default. Leave the tile until the loot copies its tank data.
        return willHarvest || super.removedByPlayer(state, world, pos, player, false);
    }

    @Override public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, @Nullable TileEntity tile, ItemStack tool) {
        super.harvestBlock(world, player, pos, state, tile, tool);
        world.setBlockToAir(pos);
    }

    @Override public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos, IBlockState state, int fortune) {
        int first = drops.size();
        super.getDrops(drops, world, pos, state, fortune);
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileHoneyPot)) return;
        NBTTagCompound snapshot = ((TileHoneyPot) tile).tank().writeToNBT(new NBTTagCompound());
        snapshot.setInteger("capacity", TileHoneyPot.CAPACITY);
        // This is the upstream SINGLE_TANK_DATA presentation snapshot, not BlockEntityTag.
        // The source applies it only to tankData, not to the live tank, on placement.
        for (int i = first; i < drops.size(); i++) drops.get(i).setTagInfo("single_tank_data", snapshot.copy());
    }
}
