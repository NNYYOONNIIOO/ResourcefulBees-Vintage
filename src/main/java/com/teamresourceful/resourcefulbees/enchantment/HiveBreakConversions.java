package com.teamresourceful.resourcefulbees.enchantment;

import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHugeMushroom;
import net.minecraft.block.BlockPrismarine;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

final class HiveBreakConversions {
    private static final Map<String, NestMaterial> FFD_INPUTS = ImmutableMap.<String, NestMaterial>builder()
            .put("stripped_acacia_log", NestMaterial.ACACIA)
            .put("stripped_birch_log", NestMaterial.BIRCH)
            .put("stripped_dark_oak_log", NestMaterial.DARK_OAK)
            .put("stripped_jungle_log", NestMaterial.JUNGLE)
            .put("stripped_oak_log", NestMaterial.OAK)
            .put("stripped_spruce_log", NestMaterial.SPRUCE)
            .put("crimson_stem", NestMaterial.CRIMSON)
            .put("crimson_nylium", NestMaterial.CRIMSON_NYLIUM)
            .put("warped_stem", NestMaterial.WARPED)
            .put("warped_nylium", NestMaterial.WARPED_NYLIUM)
            .build();

    private HiveBreakConversions() {}

    @Nullable
    static NestMaterial target(IBlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.BROWN_MUSHROOM_BLOCK || block == Blocks.RED_MUSHROOM_BLOCK) {
            // Legacy cap blocks also encode the stem of both giants. Modern mushroom_stem is not an input.
            BlockHugeMushroom.EnumType part = state.getValue(BlockHugeMushroom.VARIANT);
            if (part == BlockHugeMushroom.EnumType.STEM || part == BlockHugeMushroom.EnumType.ALL_STEM) return null;
            return block == Blocks.BROWN_MUSHROOM_BLOCK ? NestMaterial.BROWN_MUSHROOM : NestMaterial.RED_MUSHROOM;
        }
        if (block == Blocks.GRASS) return NestMaterial.GRASS;
        if (block == Blocks.NETHERRACK) return NestMaterial.NETHERRACK;
        if (block == Blocks.CHORUS_FLOWER) return NestMaterial.CHORUS;
        // Modern prismarine bricks and dark prismarine are distinct blocks, not inputs.
        if (block == Blocks.PRISMARINE) {
            return state.getValue(BlockPrismarine.VARIANT) == BlockPrismarine.EnumType.ROUGH ? NestMaterial.PRISMARINE : null;
        }
        return ffdTarget(block);
    }

    static boolean hasRequiredHarvestTool(IBlockState state, EntityPlayer player, ItemStack tool) {
        NestMaterial target = ffdTarget(state.getBlock());
        // FFD's grass material short-circuits Forge's harvest-level check. Both 26.3 nyliums
        // require a pickaxe (including wood) before the game calls the tool-bearing drop event.
        // Enforce that gate for the enchantment only, leaving ordinary FFD drops to Forge.
        return (target != NestMaterial.CRIMSON_NYLIUM && target != NestMaterial.WARPED_NYLIUM)
                || tool.getItem().getHarvestLevel(tool, "pickaxe", player, state) >= 0;
    }

    @Nullable
    private static NestMaterial ffdTarget(Block block) {
        ResourceLocation id = block.getRegistryName();
        return id != null && "farmers_future_delight".equals(id.getResourceDomain()) ? FFD_INPUTS.get(id.getResourcePath()) : null;
    }
}
