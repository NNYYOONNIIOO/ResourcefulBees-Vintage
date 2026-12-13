package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IStringSerializable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Random;

/** Both legacy block IDs correspond to the upstream slab's type property. */
public abstract class BlockWaxedSlab extends BlockSlab {
    public enum Wood implements IStringSerializable {
        WAXED;
        @Override public String getName() { return "waxed"; }
    }
    public static final PropertyEnum<Wood> VARIANT = PropertyEnum.create("variant", Wood.class);

    protected BlockWaxedSlab() {
        super(Material.WOOD, MapColor.WOOD);
        useNeighborBrightness = !isDouble();
        IBlockState state = blockState.getBaseState().withProperty(VARIANT, Wood.WAXED);
        setDefaultState(isDouble() ? state : state.withProperty(HALF, EnumBlockHalf.BOTTOM));
        setSoundType(SoundType.WOOD);
        setHardness(2F);
        setResistance(3F);
        setHarvestLevel("axe", 0);
    }

    @Override protected BlockStateContainer createBlockState() {
        return isDouble() ? new BlockStateContainer(this, VARIANT) : new BlockStateContainer(this, HALF, VARIANT);
    }

    @Override public int getMetaFromState(IBlockState state) { return !isDouble() && state.getValue(HALF) == EnumBlockHalf.TOP ? 8 : 0; }
    @Override public IBlockState getStateFromMeta(int meta) {
        return isDouble() ? getDefaultState() : getDefaultState().withProperty(HALF, (meta & 8) == 0 ? EnumBlockHalf.BOTTOM : EnumBlockHalf.TOP);
    }

    @Override public String getUnlocalizedName(int meta) { return getUnlocalizedName(); }
    @Override public IProperty<Wood> getVariantProperty() { return VARIANT; }
    @Override public Wood getTypeForItem(ItemStack stack) { return Wood.WAXED; }
    @Override public Item getItemDropped(IBlockState state, Random rand, int fortune) { return Item.getItemFromBlock(WaxContent.block("waxed_slab")); }
    @Override public ItemStack getItem(World world, BlockPos pos, IBlockState state) { return new ItemStack(WaxContent.block("waxed_slab")); }

    public static final class Half extends BlockWaxedSlab {
        @Override public boolean isDouble() { return false; }
    }

    public static final class Double extends BlockWaxedSlab {
        @Override public boolean isDouble() { return true; }
    }
}
