package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.item.ItemHiveUpgrade;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;

public final class BlockResourcefulNest extends BlockHorizontal {
    public static final PropertyInteger HONEY_LEVEL = PropertyInteger.create("honey_level", 0, 5);
    private final NestMaterial nestMaterial;
    private final HiveTier tier;

    public BlockResourcefulNest(NestMaterial nestMaterial, HiveTier tier) {
        super(nestMaterial.material(), nestMaterial.color());
        this.nestMaterial = nestMaterial;
        this.tier = tier;
        setHardness(1.0F);
        setSoundType(nestMaterial.sound());
        setCreativeTab(CreativeTabs.DECORATIONS);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(HONEY_LEVEL, 0));
    }

    public NestMaterial nestMaterial() { return nestMaterial; }
    public HiveTier tier() { return tier; }

    @Override
    protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, HONEY_LEVEL); }

    // Six levels times four directions do not fit in 1.12 block metadata.
    @Override
    public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.getHorizontal(meta & 3)); }

    @Override
    public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getHorizontalIndex(); }

    @Override
    public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        return state.withProperty(HONEY_LEVEL, tile instanceof TileResourcefulNest ? ((TileResourcefulNest) tile).honeyLevel() : 0);
    }

    @Override
    public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing facing, float x, float y, float z,
                                            int meta, EntityLivingBase placer, EnumHand hand) {
        EnumFacing direction = placer.getHorizontalFacing();
        return getDefaultState().withProperty(FACING, placer.isSneaking() ? direction : direction.getOpposite());
    }

    @Override
    public IBlockState withRotation(IBlockState state, Rotation rotation) {
        return state.withProperty(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public IBlockState withMirror(IBlockState state, Mirror mirror) { return withRotation(state, mirror.toRotation(state.getValue(FACING))); }

    @Override
    public boolean canHarvestBlock(IBlockAccess world, BlockPos pos, EntityPlayer player) { return true; }

    @Override
    public boolean hasTileEntity(IBlockState state) { return true; }

    @Override
    public TileEntity createTileEntity(World world, IBlockState state) { return new TileResourcefulNest(); }

    @Override
    public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.CUTOUT; }

    @Override
    public boolean hasComparatorInputOverride(IBlockState state) { return true; }

    @Override
    public int getComparatorInputOverride(IBlockState state, World world, BlockPos pos) {
        return getActualState(state, world, pos).getValue(HONEY_LEVEL);
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                    EnumFacing facing, float x, float y, float z) {
        TileEntity tile = world.getTileEntity(pos);
        ItemStack held = player.getHeldItem(hand);
        if (!(tile instanceof TileResourcefulNest)) return false;
        TileResourcefulNest nest = (TileResourcefulNest) tile;
        if (held.getItem() instanceof ItemHiveUpgrade) {
            ItemHiveUpgrade upgrade = (ItemHiveUpgrade) held.getItem();
            if (upgrade.source() != tier) {
                if (!world.isRemote) player.sendMessage(new TextComponentTranslation("block.resourcefulbees.beehive.upgrade.invalid"));
                return false;
            }
            BlockResourcefulNest replacement = PortContent.nest(nestMaterial, upgrade.target());
            if (replacement == null) return false;
            if (world.isRemote) return true;
            IBlockState upgraded = replacement.getDefaultState().withProperty(FACING, state.getValue(FACING));
            if (!nest.replaceWith(upgraded)) return false;
            if (PortConfig.consumeHiveUpgrade) held.shrink(1);
            return true;
        }
        boolean scrape = held.getItem() == HiveTools.scraper();
        if ((!scrape && (!PortConfig.allowShears || held.getItem() != Items.SHEARS)) || nest.honeyLevel() < 5) return false;
        if (world.isRemote) return true;
        world.playSound(null, player.posX, player.posY, player.posZ, FFDSounds.BEEHIVE_SHEAR, SoundCategory.NEUTRAL, 1, 1);
        boolean emptied = nest.harvest(player, state, scrape);
        held.damageItem(1, player);
        return emptied;
    }

    public boolean dispenseHarvest(World world, BlockPos pos, IBlockState state, boolean scrape) {
        TileEntity tile = world.getTileEntity(pos);
        if (world.isRemote || !(tile instanceof TileResourcefulNest)) return false;
        TileResourcefulNest nest = (TileResourcefulNest) tile;
        if (nest.honeyLevel() < 5) return false;
        nest.harvest(null, state, scrape);
        return true;
    }

    @Override
    public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos from) {
        if (!world.isRemote && world.getBlockState(from).getMaterial() == Material.FIRE) {
            TileEntity tile = world.getTileEntity(pos);
            if (tile instanceof TileResourcefulNest) ((TileResourcefulNest) tile).releaseEmergency(state, null);
        }
    }

    @Override
    public void onBlockHarvested(World world, BlockPos pos, IBlockState state, EntityPlayer player) {
        if (world.isRemote) return;
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileResourcefulNest)) return;
        TileResourcefulNest nest = (TileResourcefulNest) tile;
        if (player.capabilities.isCreativeMode || EnchantmentHelper.getEnchantmentLevel(Enchantments.SILK_TOUCH, player.getHeldItemMainhand()) > 0) {
            nest.preserveOnBreak();
            if (player.capabilities.isCreativeMode) {
                ItemStack retained = preserve(nest);
                if (retained.hasTagCompound()) dropOutput(world, pos, retained);
            }
        } else {
            if (!(player instanceof FakePlayer)) nest.angerNearby(player);
            nest.releaseEmergency(state, player);
        }
    }

    @Override
    public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, @Nullable TileEntity tile, ItemStack tool) {
        if (tile instanceof TileResourcefulNest && ((TileResourcefulNest) tile).isPreserved()) {
            player.addStat(StatList.getBlockStats(this));
            player.addExhaustion(0.005F);
            dropOutput(world, pos, preserve((TileResourcefulNest) tile));
        } else {
            super.harvestBlock(world, player, pos, state, tile, tool);
        }
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        TileEntity tile = world.getTileEntity(pos);
        if (!world.isRemote && tile instanceof TileResourcefulNest && !((TileResourcefulNest) tile).isPreserved()) {
            ((TileResourcefulNest) tile).releaseEmergency(state, null);
        }
        super.breakBlock(world, pos, state);
        world.removeTileEntity(pos);
    }

    private ItemStack preserve(TileResourcefulNest nest) {
        ItemStack item = new ItemStack(this);
        NBTTagCompound contents = nest.writeItemContents(tier);
        if (!contents.hasNoTags()) item.setTagInfo("BlockEntityTag", contents);
        return item;
    }

    static void dropOutput(World world, BlockPos pos, ItemStack stack) { spawnAsEntity(world, pos, stack); }

    static void dropHarvestComb(World world, BlockPos pos, ItemStack stack) {
        if (world.isRemote) return;
        // 26.3 popResource draws the position before checking whether the item may spawn.
        // Forge spawnAsEntity uses floats, which would shift the subsequent Resolve roll.
        double x = pos.getX() + 0.5D + HiveHarvest.dropOffset(world.rand);
        double y = pos.getY() + 0.5D + HiveHarvest.dropOffset(world.rand) - 0.125D; // Half the item height.
        double z = pos.getZ() + 0.5D + HiveHarvest.dropOffset(world.rand);
        if (stack.isEmpty() || !world.getGameRules().getBoolean("doTileDrops") || world.restoringBlockSnapshots) return;
        if (captureDrops.get()) {
            capturedDrops.get().add(stack);
            return;
        }
        EntityItem item = new EntityItem(world, x, y, z, stack);
        item.setDefaultPickupDelay();
        world.spawnEntity(item);
    }
}
