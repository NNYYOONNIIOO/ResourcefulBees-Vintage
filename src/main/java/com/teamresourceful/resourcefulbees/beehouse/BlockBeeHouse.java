package com.teamresourceful.resourcefulbees.beehouse;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;

import javax.annotation.Nullable;

/** The lower half owns the only item, tile, and GUI. The roof is a linked collision block. */
public abstract class BlockBeeHouse extends BeeHousePart {
    private final int gui;

    protected BlockBeeHouse(float hardness, float resistance, int gui) {
        super(false, hardness, resistance);
        this.gui = gui;
        setCreativeTab(CreativeTabs.DECORATIONS);
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public abstract TileEntity createTileEntity(World world, IBlockState state);
    @Override public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.CUTOUT; }

    @Override public boolean canPlaceBlockAt(World world, BlockPos pos) {
        BlockPos above = pos.up();
        if (!world.isValid(above) || !world.getWorldBorder().contains(above) || !super.canPlaceBlockAt(world, pos)) return false;
        Block block = world.getBlockState(above).getBlock();
        return block == BeeHouseContent.ROOF || block.isReplaceable(world, above);
    }

    @Override public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing side, float x, float y, float z,
                                                     int meta, EntityLivingBase placer, EnumHand hand) {
        EnumFacing face = placer.getHorizontalFacing();
        return getDefaultState().withProperty(FACING, placer.isSneaking() ? face : face.getOpposite());
    }

    @Override public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, @Nullable EntityLivingBase placer, ItemStack stack) {
        world.setBlockState(pos.up(), BeeHouseContent.ROOF.getDefaultState().withProperty(FACING, state.getValue(FACING)), 3);
    }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                               EnumFacing side, float x, float y, float z) {
        // Let specialized items handle the click (e.g. a dipper assigning a bee's home).
        if (player.isSneaking() || !player.getHeldItem(hand).isEmpty()) return false;
        return open(world, pos, player);
    }

    public boolean open(World world, BlockPos pos, EntityPlayer player) {
        if (!world.isRemote && !player.isSneaking()) player.openGui(ResourcefulBees.MOD_ID, gui, world, pos.getX(), pos.getY(), pos.getZ());
        return true;
    }

    @Override public void breakBlock(World world, BlockPos pos, IBlockState state) {
        super.breakBlock(world, pos, state);
        world.removeTileEntity(pos);
        BlockPos above = pos.up();
        if (world.getBlockState(above).getBlock() == BeeHouseContent.ROOF) world.setBlockToAir(above);
    }

    protected abstract ItemStack drop(@Nullable TileEntity tile);

    @Override public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos, IBlockState state, int fortune) {
        drops.add(drop(world.getTileEntity(pos)));
    }

    @Override public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, @Nullable TileEntity tile, ItemStack tool) {
        player.addStat(StatList.getBlockStats(this));
        player.addExhaustion(.005F);
        NonNullList<ItemStack> drops = NonNullList.create();
        drops.add(drop(tile));
        int fortune = EnchantmentHelper.getEnchantmentLevel(Enchantments.FORTUNE, tool);
        float chance = ForgeEventFactory.fireBlockHarvesting(drops, world, pos, state, fortune, 1F, false, player);
        for (ItemStack stack : drops) if (world.rand.nextFloat() <= chance) spawnAsEntity(world, pos, stack);
    }
}
