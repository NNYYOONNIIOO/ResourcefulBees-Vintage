package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockDirt;
import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockSand;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockStone;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Pinned 26.3 level sculk block tags, projected to existing 1.12.2/FFD states (bee cursor only). */
final class LegacySculkSubstrates {
    static final ResourceLocation TAG = mc("sculk_replaceable");
    private static final Set<String> FFD_TERRAIN = new HashSet<>(Arrays.asList("basalt", "blackstone", "calcite",
            "crimson_nylium", "deepslate", "dripstone_block", "moss_block", "mud", "muddy_mangrove_roots",
            "rooted_dirt", "smooth_basalt", "soul_soil", "tuff", "warped_nylium"));
    private static final Predicate<IBlockState> WHOLE_BLOCK = state -> true;

    private LegacySculkSubstrates() {}

    static void addDefaults(Map<ResourceLocation, List<ResourceLocation>> values,
                            Map<ResourceLocation, List<ResourceLocation>> references,
                            Predicate<ResourceLocation> available) {
        // Keep tag-to-tag edges: e.g. a pack replacing #minecraft:dirt must affect the root transitively.
        references.put(TAG, ids("base_stone_overworld", "substrate_overworld", "terracotta", "nylium", "base_stone_nether"));
        references.put(mc("substrate_overworld"), ids("dirt", "mud", "moss_blocks", "grass_blocks"));
        values.put(TAG, ids("sand", "red_sand", "gravel", "soul_sand", "soul_soil", "calcite", "smooth_basalt",
                "clay", "dripstone_block", "end_stone", "red_sandstone", "sandstone", "sulfur", "cinnabar"));
        values.put(mc("base_stone_overworld"), ids("stone", "granite", "diorite", "andesite", "tuff", "deepslate"));
        values.put(mc("dirt"), ids("dirt", "coarse_dirt", "rooted_dirt"));
        values.put(mc("mud"), ids("mud", "muddy_mangrove_roots"));
        values.put(mc("moss_blocks"), ids("moss_block", "pale_moss_block"));
        values.put(mc("grass_blocks"), ids("grass_block", "podzol", "mycelium"));
        List<ResourceLocation> terracotta = ids("terracotta");
        for (EnumDyeColor dye : EnumDyeColor.values()) terracotta.add(mc(terracotta(dye)));
        values.put(mc("terracotta"), terracotta);
        values.put(mc("nylium"), ids("crimson_nylium", "warped_nylium"));
        values.put(mc("base_stone_nether"), ids("netherrack", "basalt", "blackstone"));
        // Only the donor defaults are optional on the legacy runtime; never invent a state for missing IDs.
        for (ResourceLocation tag : ids("sculk_replaceable", "base_stone_overworld", "dirt", "mud", "moss_blocks",
                "grass_blocks", "terracotta", "nylium", "base_stone_nether")) {
            values.get(tag).removeIf(available.negate());
        }
    }

    private static String terracotta(EnumDyeColor dye) {
        return (dye == EnumDyeColor.SILVER ? "light_gray" : dye.getName()) + "_terracotta";
    }

    private static ResourceLocation mc(String id) { return new ResourceLocation("minecraft", id); }

    private static List<ResourceLocation> ids(String... names) {
        return Arrays.stream(names).map(LegacySculkSubstrates::mc).collect(Collectors.toCollection(ArrayList::new));
    }

    /** Per-prepare lookup cache; the finished predicate does not touch the registry or this cache. */
    static final class Projector {
        private final Map<ResourceLocation, Projection> projected = new HashMap<>();

        boolean isSculkAlias(ResourceLocation id) {
            return "minecraft".equals(id.getResourceDomain())
                    && (Variants.MAPPED.containsKey(id.getResourcePath()) || FFD_TERRAIN.contains(id.getResourcePath()))
                    && supports(id);
        }

        boolean supports(ResourceLocation id) { return projection(id) != null; }

        Predicate<IBlockState> freeze(Set<ResourceLocation> members) {
            Map<Block, Predicate<IBlockState>> selected = new HashMap<>();
            for (ResourceLocation id : members) {
                Projection p = projection(id);
                selected.merge(p.block, p.matches, (a, b) -> a == WHOLE_BLOCK || b == WHOLE_BLOCK ? WHOLE_BLOCK : a.or(b));
            }
            Map<Block, Predicate<IBlockState>> immutable = Collections.unmodifiableMap(selected);
            return state -> {
                Predicate<IBlockState> matches = immutable.get(state.getBlock());
                return matches != null && matches.test(state);
            };
        }

        @Nullable private Projection projection(ResourceLocation id) {
            if (!projected.containsKey(id)) projected.put(id, bind(id));
            return projected.get(id);
        }

        @Nullable private static Projection bind(ResourceLocation id) {
            boolean vanilla = "minecraft".equals(id.getResourceDomain());
            if (vanilla) {
                Projection variant = Variants.MAPPED.get(id.getResourcePath());
                if (variant != null) return variant;
            }
            Block block = ForgeRegistries.BLOCKS.getValue(id);
            if ((block == null || block == Blocks.AIR) && vanilla && FFD_TERRAIN.contains(id.getResourcePath())) {
                block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, id.getResourcePath()));
            }
            return block == null || block == Blocks.AIR ? null : new Projection(block, WHOLE_BLOCK);
        }
    }

    private static final class Projection {
        final Block block;
        final Predicate<IBlockState> matches;

        Projection(Block block, Predicate<IBlockState> matches) {
            this.block = block;
            this.matches = matches;
        }
    }

    private static final class Variants {
        // Initialized when server resources are prepared, not during registry construction.
        private static final Map<String, Projection> MAPPED = new HashMap<>();

        static {
            MAPPED.put("grass_block", new Projection(Blocks.GRASS, WHOLE_BLOCK));
            MAPPED.put("terracotta", new Projection(Blocks.HARDENED_CLAY, WHOLE_BLOCK));
            for (BlockStone.EnumType type : BlockStone.EnumType.values()) {
                String name = type.getName();
                variant(type.isNatural() ? name : "polished_" + name.substring("smooth_".length()),
                        Blocks.STONE, BlockStone.VARIANT, type);
            }
            for (BlockDirt.DirtType type : BlockDirt.DirtType.values()) variant(type.getName(), Blocks.DIRT, BlockDirt.VARIANT, type);
            for (BlockSand.EnumType type : BlockSand.EnumType.values()) variant(type.getName(), Blocks.SAND, BlockSand.VARIANT, type);
            for (EnumDyeColor dye : EnumDyeColor.values()) variant(terracotta(dye), Blocks.STAINED_HARDENED_CLAY, BlockColored.COLOR, dye);
            // The old "smooth" metadata is modern cut sandstone, not modern smooth sandstone.
            variant("sandstone", Blocks.SANDSTONE, BlockSandStone.TYPE, BlockSandStone.EnumType.DEFAULT);
            variant("cut_sandstone", Blocks.SANDSTONE, BlockSandStone.TYPE, BlockSandStone.EnumType.SMOOTH);
            variant("chiseled_sandstone", Blocks.SANDSTONE, BlockSandStone.TYPE, BlockSandStone.EnumType.CHISELED);
            variant("red_sandstone", Blocks.RED_SANDSTONE, BlockRedSandstone.TYPE, BlockRedSandstone.EnumType.DEFAULT);
            variant("cut_red_sandstone", Blocks.RED_SANDSTONE, BlockRedSandstone.TYPE, BlockRedSandstone.EnumType.SMOOTH);
            variant("chiseled_red_sandstone", Blocks.RED_SANDSTONE, BlockRedSandstone.TYPE, BlockRedSandstone.EnumType.CHISELED);
        }

        private static <T extends Comparable<T>> void variant(String id, Block block, IProperty<T> property, T value) {
            MAPPED.put(id, new Projection(block, state -> value.equals(state.getValue(property))));
        }
    }
}
