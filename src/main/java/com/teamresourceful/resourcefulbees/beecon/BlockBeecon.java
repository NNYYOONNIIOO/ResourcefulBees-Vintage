package com.teamresourceful.resourcefulbees.beecon;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.Block;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.api.IWaterloggableBlock;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockBeecon extends Block implements IWaterloggableBlock {
    public static final PropertyBool BEAM = PropertyBool.create("beam");
    public static final PropertyBool SOUND = PropertyBool.create("sound");
    public static final PropertyBool WATERLOGGED = PropertyBool.create("waterlogged");

    public BlockBeecon() {
        super(Material.ROCK, MapColor.PURPLE);
        setSoundType(FFDSounds.LODESTONE);
        setHardness(5F);
        setHarvestLevel("pickaxe", 0);
        setLightLevel(1F);
        setLightOpacity(0);
        setCreativeTab(CreativeTabs.DECORATIONS);
        setDefaultState(blockState.getBaseState().withProperty(BEAM, true).withProperty(SOUND, true).withProperty(WATERLOGGED, false));
    }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        tooltip.add(TextFormatting.LIGHT_PURPLE + I18n.format("block.resourcefulbees.beecon.tooltip.info"));
        tooltip.add(TextFormatting.LIGHT_PURPLE + I18n.format("block.resourcefulbees.beecon.tooltip.info.1"));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, BEAM, SOUND, WATERLOGGED); }
    @Override public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(BEAM, (meta & 1) == 0).withProperty(SOUND, (meta & 2) == 0).withProperty(WATERLOGGED, (meta & 4) != 0);
    }
    @Override public int getMetaFromState(IBlockState state) {
        return (state.getValue(BEAM) ? 0 : 1) | (state.getValue(SOUND) ? 0 : 2) | (state.getValue(WATERLOGGED) ? 4 : 0);
    }

    @Override public boolean isWaterloggedState(IBlockState state) { return state.getValue(WATERLOGGED); }
    @Override public IBlockState setWaterloggedState(IBlockState state, boolean wet) { return state.withProperty(WATERLOGGED, wet); }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
    @Override public boolean isFullCube(IBlockState state) { return false; }
    @Override @SideOnly(Side.CLIENT) public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.CUTOUT; }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileBeecon(); }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                              EnumFacing side, float hitX, float hitY, float hitZ) {
        TileEntity found = world.getTileEntity(pos);
        if (!(found instanceof TileBeecon)) return false;
        ItemStack stack = player.getHeldItem(hand);
        boolean wool = stack.getItem() == Item.getItemFromBlock(Blocks.WOOL);
        boolean stick = stack.getItem() == Items.STICK;
        // Let FFD handle water buckets instead of intercepting their right click as a menu action.
        if (stack.getItem() == Items.WATER_BUCKET || stack.getItem() == Items.BUCKET && state.getValue(WATERLOGGED)
                && ((TileBeecon) found).tank().getFluidAmount() < 1000) return false;
        if (!world.isRemote) {
            if (wool || stick) world.setBlockState(pos, state.cycleProperty(wool ? SOUND : BEAM));
            else {
                TileBeecon tile = (TileBeecon) found;
                if (!HoneyTransfers.bucket(tile.tank(), player, hand) && !HoneyTransfers.bottle(tile.tank(), player, hand) && !player.isSneaking()) {
                    player.openGui(ResourcefulBees.MOD_ID, PortGui.BEECON, world, pos.getX(), pos.getY(), pos.getZ());
                }
            }
        }
        return true;
    }
}
