package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.NonNullList;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;

import javax.annotation.Nullable;

public final class BlockColonyController extends BlockHorizontal {
    public BlockColonyController() {
        super(Material.WOOD);
        setHardness(3F);
        setResistance(6F);
        setSoundType(SoundType.WOOD);
        setHarvestLevel("axe", 0);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH));
        setCreativeTab(CreativeTabs.REDSTONE);
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileColonyController(); }
    @Override public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getHorizontalIndex(); }
    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.getHorizontal(meta)); }
    @Override public IBlockState withRotation(IBlockState state, Rotation rotation) { return state.withProperty(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override public IBlockState withMirror(IBlockState state, Mirror mirror) { return withRotation(state, mirror.toRotation(state.getValue(FACING))); }

    @Override public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing side, float x, float y, float z,
                                                      int meta, EntityLivingBase placer, EnumHand hand) {
        EnumFacing direction = placer.getHorizontalFacing();
        return getDefaultState().withProperty(FACING, placer.isSneaking() ? direction : direction.getOpposite());
    }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                               EnumFacing face, float x, float y, float z) {
        if (!player.getHeldItem(hand).isEmpty()) return false;
        if (!world.isRemote && !player.isSneaking() && world.getTileEntity(pos) instanceof TileColonyController) {
            player.openGui(ResourcefulBees.MOD_ID, PortGui.COLONY, world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }

    @Override public void breakBlock(World world, BlockPos pos, IBlockState state) {
        TileEntity tile = world.getTileEntity(pos);
        if (!world.isRemote && tile instanceof TileColonyController) {
            TileColonyController colony = (TileColonyController) tile;
            for (int i = 0; i < TileColonyController.SLOT_COUNT; ++i) {
                ItemStack installed = colony.upgrades().getStackInSlot(i).copy();
                if (!installed.isEmpty()) InventoryHelper.spawnItemStack(world, pos.getX(), pos.getY(), pos.getZ(), installed);
            }
        }
        super.breakBlock(world, pos, state);
    }

    private ItemStack drop(@Nullable TileEntity tile) {
        return tile instanceof TileColonyController ? ((TileColonyController) tile).recoveryDrop() : new ItemStack(this);
    }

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
