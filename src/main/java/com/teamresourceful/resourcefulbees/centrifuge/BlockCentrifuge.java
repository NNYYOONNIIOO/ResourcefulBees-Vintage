package com.teamresourceful.resourcefulbees.centrifuge;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Explosion;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fluids.FluidUtil;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockCentrifuge extends Block {
    public static final PropertyInteger ROTATION = PropertyInteger.create("rotation", 1, 8);
    public static final PropertyBool USABLE = PropertyBool.create("usable");
    private static final AxisAlignedBB BASE = new AxisAlignedBB(0, 0, 0, 1, 4 / 16D, 1);
    private static final AxisAlignedBB BODY = new AxisAlignedBB(2 / 16D, 4 / 16D, 2 / 16D, 14 / 16D, 1, 14 / 16D);

    public BlockCentrifuge() {
        super(Material.IRON);
        setSoundType(SoundType.METAL);
        setHardness(2F);
        setResistance(2F);
        setCreativeTab(CreativeTabs.REDSTONE);
        setDefaultState(blockState.getBaseState().withProperty(ROTATION, 1).withProperty(USABLE, false));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, ROTATION, USABLE); }
    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(ROTATION, (meta & 7) + 1).withProperty(USABLE, (meta & 8) != 0); }
    @Override public int getMetaFromState(IBlockState state) { return (state.getValue(ROTATION) - 1) | (state.getValue(USABLE) ? 8 : 0); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileCentrifuge(); }
    @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.ENTITYBLOCK_ANIMATED; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }

    @Override
    public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) {
        return face == EnumFacing.DOWN ? BlockFaceShape.SOLID : BlockFaceShape.UNDEFINED;
    }

    @Override
    public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB check,
                                      List<AxisAlignedBB> hits, @Nullable Entity entity, boolean actualState) {
        addCollisionBoxToList(pos, check, hits, BASE);
        addCollisionBoxToList(pos, check, hits, BODY);
    }

    @Override
    @Nullable
    public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
        RayTraceResult base = rayTrace(pos, start, end, BASE);
        RayTraceResult body = rayTrace(pos, start, end, BODY);
        if (base == null) return body;
        if (body == null) return base;
        return base.hitVec.squareDistanceTo(start) < body.hitVec.squareDistanceTo(start) ? base : body;
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                    EnumFacing side, float x, float y, float z) {
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileCentrifuge)) return false;
        TileCentrifuge centrifuge = (TileCentrifuge) tile;
        ItemStack held = player.getHeldItem(hand);
        if (!held.isEmpty()) {
            if (world.isRemote) return FluidUtil.getFluidHandler(held) != null;
            return centrifuge.interactWithContainer(player, hand);
        }
        if (!player.isSneaking() && !world.isRemote) player.openGui(ResourcefulBees.MOD_ID, PortGui.CENTRIFUGE, world, pos.getX(), pos.getY(), pos.getZ());
        return true;
    }

    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, @Nullable EntityLivingBase placer, ItemStack stack) {
        if (world.isRemote || stack.getSubCompound("BlockEntityTag") == null) return;
        TileEntity tile = world.getTileEntity(pos);
        // ItemBlock has already loaded the payload, but deserialization does not rearm a valid input for the crank.
        if (tile instanceof TileCentrifuge) ((TileCentrifuge) tile).inventoryChanged();
    }

    @Override
    public boolean canHarvestBlock(IBlockAccess world, BlockPos pos, EntityPlayer player) {
        // 26.3 does not require a correct tool for its loot; 1.12's IRON material does by default.
        return true;
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!world.isRemote) {
            TileEntity tile = world.getTileEntity(pos);
            if (tile instanceof TileCentrifuge) {
                // Player loot samples the retained tile after this; World.destroyBlock samples it before.
                for (ItemStack stack : ((TileCentrifuge) tile).takeInventoryForRemoval()) {
                    if (!stack.isEmpty()) spawnAsEntity(world, pos, stack.copy());
                }
            }
        }
        super.breakBlock(world, pos, state);
    }

    @Override
    public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos, IBlockState state, int fortune) {
        drops.add(portableDrop(world.getTileEntity(pos)));
    }

    @Override
    public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, @Nullable TileEntity tile, ItemStack tool) {
        if (world.isRemote) return;
        player.addStat(StatList.getBlockStats(this));
        player.addExhaustion(0.005F);
        // Forge retains the removed tile: breakBlock emptied its inventory but left its live tanks alone.
        NonNullList<ItemStack> drops = NonNullList.create();
        drops.add(portableDrop(tile));
        int fortune = EnchantmentHelper.getEnchantmentLevel(Enchantments.FORTUNE, tool);
        float chance = ForgeEventFactory.fireBlockHarvesting(drops, world, pos, state, fortune, 1F, false, player);
        for (ItemStack drop : drops) if (world.rand.nextFloat() <= chance) spawnAsEntity(world, pos, drop);
    }

    @Override public boolean canDropFromExplosion(Explosion explosion) { return false; }

    @Override
    public void onBlockExploded(World world, BlockPos pos, Explosion explosion) {
        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() != this) return;
        // Evaluate the loot once, before removal, with no explosion-decay condition.
        dropBlockAsItemWithChance(world, pos, state, 1F, 0);
        super.onBlockExploded(world, pos, explosion);
    }

    private ItemStack portableDrop(@Nullable TileEntity tile) {
        ItemStack stack = new ItemStack(this);
        if (tile instanceof TileCentrifuge) {
            // ItemBlock applies the items and the portable (not live) tank record on placement.
            stack.setTagInfo("BlockEntityTag", ((TileCentrifuge) tile).portableContents());
        }
        return stack;
    }
}
