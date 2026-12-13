package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.HoneycombDefinition;
import com.teamresourceful.resourcefulbees.item.LegacyNamedFood;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraftforge.registries.IForgeRegistry;
import net.minecraftforge.registries.IForgeRegistryEntry;

import javax.annotation.Nullable;
import java.util.Random;

public final class CombContent {
    private final HoneycombDefinition definition;
    @Nullable private final Block block;
    private Item item;

    CombContent(HoneycombDefinition definition, IForgeRegistry<Block> registry) {
        this.definition = definition;
        if (definition.blockId() == null) block = null;
        else {
            block = new CombBlock(definition).setRegistryName(definition.blockId())
                    .setUnlocalizedName(PortContent.translationPath(definition.blockId())).setCreativeTab(CreativeTabs.BUILDING_BLOCKS);
            register(registry, block);
        }
    }

    void registerItem(IForgeRegistry<Item> registry) {
        PortConfig.Honeycomb config = PortConfig.honeycomb;
        if (definition.edible() && config.honeycombsEdible) {
            item = new LegacyNamedFood(config.honeycombHunger, (float) config.honeycombSaturation, false) {
                @Override @SideOnly(Side.CLIENT) public boolean hasEffect(ItemStack stack) {
                    return definition.enchanted() || super.hasEffect(stack);
                }
            }.setAlwaysEdible();
        } else item = new LegacyNamedItem() {
            @Override @SideOnly(Side.CLIENT) public boolean hasEffect(ItemStack stack) {
                return definition.enchanted() || super.hasEffect(stack);
            }
        };
        item.setRegistryName(definition.itemId()).setUnlocalizedName(PortContent.translationPath(definition.itemId()))
                .setCreativeTab(CreativeTabs.MATERIALS);
        register(registry, item);
        if (block != null) register(registry, new ItemBlock(block) {
            @Override @SideOnly(Side.CLIENT) public boolean hasEffect(ItemStack stack) {
                return definition.enchanted() || super.hasEffect(stack);
            }
        }.setRegistryName(block.getRegistryName()));
    }

    private static <T extends IForgeRegistryEntry<T>> void register(IForgeRegistry<T> registry, T value) {
        if (registry.containsKey(value.getRegistryName())) throw new IllegalStateException("Honeycomb ID already registered: " + value.getRegistryName());
        registry.register(value);
    }

    public HoneycombDefinition definition() { return definition; }
    @Nullable public Block block() { return block; }
    public Item item() { return item; }

    private static final class CombBlock extends Block {
        private final HoneycombDefinition definition;

        private CombBlock(HoneycombDefinition definition) {
            super(Material.CLAY, MapColor.ADOBE);
            this.definition = definition;
            setHardness(0.6F);
            setSoundType(SoundType.GROUND);
        }

        @SideOnly(Side.CLIENT)
        @Override
        public void randomDisplayTick(IBlockState state, World world, BlockPos pos, Random random) {
            if (definition.tint().animated()) world.markBlockRangeForRenderUpdate(pos, pos);
        }
    }
}
