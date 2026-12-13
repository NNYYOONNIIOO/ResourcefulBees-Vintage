package com.teamresourceful.resourcefulbees.generator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class BlockHoneyGenerator extends BlockHorizontal {
    public static final PropertyBool ACTIVE = PropertyBool.create("active");
    private static final Map<EnumFacing, AxisAlignedBB[]> PARTS = new EnumMap<>(EnumFacing.class);

    static {
        int[][] north = {{0,0,0,16,4,16}, {4,4,13,12,12,16}, {10,5,0,16,13,12}, {11,4,1,15,5,3},
                {11,4,9,15,5,11}, {1,4,1,8,5,3}, {1,4,9,8,5,11}, {0,5,0,9,16,12}, {9,6,1,11,8,3},
                {5,14,12,6,15,14}, {7,14,12,8,15,14}, {5,12,13,6,14,14}, {7,12,13,8,14,14}};
        AxisAlignedBB[] boxes = new AxisAlignedBB[north.length];
        for (int i = 0; i < boxes.length; i++) {
            int[] b = north[i];
            boxes[i] = new AxisAlignedBB(b[0]/16D, b[1]/16D, b[2]/16D, b[3]/16D, b[4]/16D, b[5]/16D);
        }
        EnumFacing direction = EnumFacing.NORTH;
        for (int n = 0; n < 4; n++) {
            PARTS.put(direction, boxes);
            AxisAlignedBB[] rotated = new AxisAlignedBB[boxes.length];
            for (int i = 0; i < boxes.length; i++) {
                AxisAlignedBB b = boxes[i];
                rotated[i] = new AxisAlignedBB(1 - b.maxZ, b.minY, b.minX, 1 - b.minZ, b.maxY, b.maxX);
            }
            boxes = rotated;
            direction = direction.rotateY();
        }
    }

    public BlockHoneyGenerator() {
        super(new Material(MapColor.IRON));
        setSoundType(SoundType.METAL);
        setHardness(2F);
        setResistance(2F);
        setHarvestLevel("pickaxe", 0);
        setLightOpacity(0);
        setCreativeTab(CreativeTabs.REDSTONE);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(ACTIVE, false));
    }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.generator.tooltip.info"));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, ACTIVE); }
    @Override public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getHorizontalIndex() | (state.getValue(ACTIVE) ? 4 : 0); }
    @Override public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(FACING, EnumFacing.getHorizontal(meta & 3)).withProperty(ACTIVE, (meta & 4) != 0);
    }
    @Override public IBlockState withRotation(IBlockState state, Rotation rotation) { return state.withProperty(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override public IBlockState withMirror(IBlockState state, Mirror mirror) { return state.withRotation(mirror.toRotation(state.getValue(FACING))); }
    @Override public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing facing, float hitX, float hitY, float hitZ,
                                                       int meta, EntityLivingBase placer, EnumHand hand) {
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite());
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileHoneyGenerator(); }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    // The generator atlas uses binary alpha at the window, not translucent pixels.
    @Override public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.CUTOUT_MIPPED; }
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing side) {
        return side == EnumFacing.DOWN ? BlockFaceShape.SOLID : BlockFaceShape.UNDEFINED;
    }
    @Override public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB entityBox,
                                                List<AxisAlignedBB> boxes, @Nullable Entity entity, boolean actualState) {
        for (AxisAlignedBB part : PARTS.get(state.getValue(FACING))) addCollisionBoxToList(pos, entityBox, boxes, part);
    }
    @Nullable @Override public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
        RayTraceResult nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (AxisAlignedBB part : PARTS.get(state.getValue(FACING))) {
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
        if (!(tile instanceof TileHoneyGenerator)) return false;
        if (!world.isRemote) {
            TileHoneyGenerator gen = (TileHoneyGenerator) tile;
            if (!HoneyTransfers.bucket(gen.tank(), player, hand) && !HoneyTransfers.bottle(gen.tank(), player, hand) && !player.isSneaking()) {
                player.openGui(ResourcefulBees.MOD_ID, PortGui.HONEY_GENERATOR, world, pos.getX(), pos.getY(), pos.getZ());
            }
        }
        return true;
    }
}
