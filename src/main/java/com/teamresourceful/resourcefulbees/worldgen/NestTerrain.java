package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockSilverfish;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Region;
import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Tag;

final class NestTerrain {
    private static final NestMaterial[] COMMON_NESTS = {NestMaterial.GRASS, NestMaterial.OAK, NestMaterial.DARK_OAK,
            NestMaterial.SPRUCE, NestMaterial.BIRCH, NestMaterial.RED_MUSHROOM, NestMaterial.BROWN_MUSHROOM};
    private static final int[] COMMON_WEIGHTS = {10, 10, 7, 7, 5, 3, 3};

    // Expanded 26.3 nest_placeable_on tags intersected with the terrain shipped by FFD 9963505.
    // Nylium, wart blocks and polished deepslate aren't in the upstream tag.
    private static final Set<String> FFD_GROUND = new HashSet<>(Arrays.asList((
            "azalea_leaves flowering_azalea_leaves rooted_dirt blue_ice powder_snow deepslate tuff cobbled_deepslate "
            + "basalt polished_basalt blackstone polished_blackstone soul_soil tinted_glass crying_obsidian "
            + "copper_ore nether_gold_ore ancient_debris deepslate_coal_ore deepslate_copper_ore deepslate_diamond_ore "
            + "deepslate_emerald_ore deepslate_gold_ore deepslate_iron_ore deepslate_lapis_ore deepslate_redstone_ore "
            + "crimson_stem warped_stem crimson_hyphae warped_hyphae crimson_planks warped_planks "
            + "stripped_crimson_stem stripped_warped_stem stripped_crimson_hyphae stripped_warped_hyphae "
            + "cherry_leaves cherry_log cherry_planks cherry_wood stripped_cherry_log stripped_cherry_wood "
            + "mangrove_leaves mangrove_log mangrove_planks mangrove_wood stripped_mangrove_log stripped_mangrove_wood "
            + "bamboo_planks mud_bricks packed_mud suspicious_sand").split(" ")));
    static {
        for (String wood : new String[]{"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"}) {
            FFD_GROUND.add(wood + "_wood");
            FFD_GROUND.add("stripped_" + wood + "_log");
            FFD_GROUND.add("stripped_" + wood + "_wood");
        }
    }

    enum Fluid {
        NONE, WATER, LAVA;

        static Fluid at(@Nullable IBlockState state) {
            if (state == null) return NONE;
            Block block = state.getBlock();
            if (block == Blocks.WATER || block == Blocks.FLOWING_WATER) return WATER;
            if (block == Blocks.LAVA || block == Blocks.FLOWING_LAVA) return LAVA;
            return NONE;
        }
    }

    private NestTerrain() {}

    static boolean supports(@Nullable IBlockState state) {
        if (state == null) return false;
        Block block = state.getBlock();
        if (block == Blocks.STONE) return state.getValue(BlockStone.VARIANT).isNatural();
        if (block == Blocks.MONSTER_EGG) return state.getValue(BlockSilverfish.VARIANT) == BlockSilverfish.EnumType.COBBLESTONE;
        if (block == Blocks.SANDSTONE) return state.getValue(BlockSandStone.TYPE) == BlockSandStone.EnumType.DEFAULT;
        if (block == Blocks.RED_SANDSTONE) return state.getValue(BlockRedSandstone.TYPE) == BlockRedSandstone.EnumType.DEFAULT;
        if (block == Blocks.LOG || block == Blocks.LOG2 || block == Blocks.PLANKS || block == Blocks.SAND
                || block == Blocks.LEAVES || block == Blocks.LEAVES2 || block == Blocks.GRASS || block == Blocks.MYCELIUM
                || block == Blocks.DIRT || block == Blocks.ICE || block == Blocks.PACKED_ICE || block == Blocks.FROSTED_ICE
                || block == Blocks.SNOW || block == Blocks.SNOW_LAYER || block == Blocks.STONEBRICK
                || block == Blocks.COBBLESTONE || block == Blocks.MOSSY_COBBLESTONE || block == Blocks.GLASS
                || block == Blocks.STAINED_GLASS || block == Blocks.GRAVEL || block == Blocks.END_STONE
                || block == Blocks.NETHERRACK || block == Blocks.OBSIDIAN || block == Blocks.SOUL_SAND
                || block == Blocks.CLAY || block == Blocks.GLOWSTONE || block == Blocks.MAGMA
                || block == Blocks.COAL_ORE || block == Blocks.DIAMOND_ORE || block == Blocks.EMERALD_ORE
                || block == Blocks.GOLD_ORE || block == Blocks.IRON_ORE || block == Blocks.LAPIS_ORE
                || block == Blocks.QUARTZ_ORE || block == Blocks.REDSTONE_ORE || block == Blocks.LIT_REDSTONE_ORE
                || Fluid.at(state) != Fluid.NONE) return true;
        ResourceLocation id = block.getRegistryName();
        // Fixed 26.3 adds both Resourceful Bees logs to #minecraft:logs, which the nest support tag includes.
        if (id != null && ResourcefulBees.MOD_ID.equals(id.getResourceDomain())) {
            String path = id.getResourcePath();
            return "waxed_log".equals(path) || "stripped_waxed_log".equals(path);
        }
        return supportsFfd(id);
    }

    static boolean supportsFfd(@Nullable ResourceLocation id) {
        return id != null && ResourcefulBees.FFD_MOD_ID.equals(id.getResourceDomain()) && FFD_GROUND.contains(id.getResourcePath());
    }

    static NestMaterial material(LegacyBeeBiomes.Habitat biome, boolean snow, Random random) {
        if (biome.region == Region.END) return NestMaterial.CHORUS;
        if (biome.has(Tag.WARPED_FOREST)) return choose(random, NestMaterial.WARPED, NestMaterial.WARPED_NYLIUM);
        if (biome.has(Tag.CRIMSON_FOREST)) return choose(random, NestMaterial.CRIMSON, NestMaterial.CRIMSON_NYLIUM);
        if (biome.region == Region.NETHER) return choose(random, NestMaterial.NETHERRACK, NestMaterial.WITHER);
        if (biome.has(Tag.SAVANNA)) return NestMaterial.ACACIA;
        if (biome.has(Tag.JUNGLE)) return NestMaterial.JUNGLE;
        if (biome.has(Tag.BEACH) || biome.has(Tag.OCEAN)) return NestMaterial.PRISMARINE;
        if (biome.has(Tag.TAIGA) || snow) return NestMaterial.SPRUCE;
        if (biome.has(Tag.MUSHROOM)) return choose(random, NestMaterial.RED_MUSHROOM, NestMaterial.BROWN_MUSHROOM);
        if (biome.has(Tag.SWAMP_HUT)) return NestMaterial.OAK;
        if (biome.has(Tag.FOREST)) return choose(random, NestMaterial.BIRCH, NestMaterial.DARK_OAK);
        int draw = random.nextInt(45);
        for (int i = 0; i < COMMON_WEIGHTS.length; i++) {
            draw -= COMMON_WEIGHTS[i];
            if (draw < 0) return COMMON_NESTS[i];
        }
        throw new AssertionError("Invalid common nest weight");
    }

    private static NestMaterial choose(Random random, NestMaterial first, NestMaterial second) {
        return random.nextBoolean() ? first : second;
    }

    @Nullable
    static IBlockState platform(LegacyBeeBiomes.Habitat biome, boolean snow, EnumFacing facing) {
        if (biome.region == Region.END) return Blocks.END_STONE.getDefaultState();
        if (biome.region == Region.NETHER) return Blocks.OBSIDIAN.getDefaultState();
        String wood;
        if (biome.has(Tag.SAVANNA)) wood = "acacia_wood";
        else if (biome.has(Tag.JUNGLE)) wood = "jungle_wood";
        else if (biome.has(Tag.BEACH) || biome.has(Tag.OCEAN)) {
            if (snow) return Blocks.PACKED_ICE.getDefaultState();
            wood = "stripped_oak_wood";
        } else if (biome.has(Tag.TAIGA) || snow) {
            return Blocks.PACKED_ICE.getDefaultState();
        } else {
            wood = biome.has(Tag.SWAMP_HUT) ? "stripped_spruce_wood" : "oak_wood";
        }
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, wood));
        return block instanceof BlockRotatedPillar ? block.getDefaultState().withProperty(BlockRotatedPillar.AXIS, facing.getAxis()) : null;
    }
}
