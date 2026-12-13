package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

/** Projection of the 26.3 vanilla/NeoForge biome tags onto the known 1.12 and FFD registries. */
final class LegacyBeeBiomes {
    enum Region { OVERWORLD, NETHER, END }

    enum Tag {
        OCEAN, BEACH, FOREST, TAIGA, JUNGLE, SAVANNA, SWAMP_HUT, MUSHROOM,
        CRIMSON_FOREST, WARPED_FOREST, COLD_OVERWORLD, EMERALD_SPAWN, SPOOKY_MUSHROOM, RARE
    }

    static final class Habitat {
        final Region region;
        private final EnumSet<Tag> tags;

        Habitat(Region region, Tag... tags) {
            this.region = region;
            this.tags = EnumSet.noneOf(Tag.class);
            for (Tag tag : tags) this.tags.add(tag);
        }

        boolean has(Tag tag) { return tags.contains(tag); }

        boolean hasPrecipitatingSnow(Biome biome) {
            return (biome.canRain() || biome.getEnableSnow()) && biome.getDefaultTemperature() < 0.15F;
        }
    }

    private static final Map<ResourceLocation, Habitat> HABITATS = new HashMap<>();

    static {
        // Tags are not interchangeable with the similarly named Forge BiomeDictionary types.
        // In particular, stony shore is cold but not a beach, and taiga can be cold without snow.
        overworld("plains desert desert_hills mutated_desert mesa mesa_rock mesa_clear_rock mutated_mesa_rock mutated_mesa_clear_rock river");
        overworld("mutated_plains mutated_mesa", Tag.RARE); // Sunflower Plains, Eroded Badlands
        overworld("ocean deep_ocean", Tag.OCEAN);
        overworld("frozen_ocean", Tag.OCEAN, Tag.COLD_OVERWORLD);
        overworld("beaches", Tag.BEACH);
        overworld("cold_beach", Tag.BEACH, Tag.COLD_OVERWORLD);
        overworld("ice_flats ice_mountains frozen_river stone_beach", Tag.COLD_OVERWORLD);
        overworld("mutated_ice_flats", Tag.COLD_OVERWORLD, Tag.RARE); // Ice Spikes
        overworld("extreme_hills smaller_extreme_hills extreme_hills_with_trees", Tag.COLD_OVERWORLD, Tag.EMERALD_SPAWN);
        overworld("mutated_extreme_hills mutated_extreme_hills_with_trees", Tag.COLD_OVERWORLD, Tag.EMERALD_SPAWN, Tag.RARE);
        overworld("swampland mutated_swampland", Tag.SWAMP_HUT);
        overworld("mushroom_island mushroom_island_shore", Tag.MUSHROOM, Tag.SPOOKY_MUSHROOM, Tag.RARE);
        overworld("forest forest_hills birch_forest birch_forest_hills", Tag.FOREST);
        overworld("mutated_forest mutated_birch_forest mutated_birch_forest_hills", Tag.FOREST, Tag.RARE);
        overworld("roofed_forest mutated_roofed_forest", Tag.FOREST, Tag.SPOOKY_MUSHROOM);
        overworld("taiga taiga_hills mutated_taiga taiga_cold taiga_cold_hills mutated_taiga_cold redwood_taiga redwood_taiga_hills",
                Tag.TAIGA, Tag.COLD_OVERWORLD);
        overworld("mutated_redwood_taiga mutated_redwood_taiga_hills", Tag.TAIGA, Tag.COLD_OVERWORLD, Tag.RARE);
        overworld("jungle jungle_hills mutated_jungle", Tag.JUNGLE);
        overworld("jungle_edge mutated_jungle_edge", Tag.JUNGLE, Tag.RARE);
        overworld("savanna", Tag.SAVANNA);
        overworld("savanna_rock mutated_savanna mutated_savanna_rock", Tag.SAVANNA, Tag.RARE);
        add("minecraft", "hell", Region.NETHER);
        add("minecraft", "sky", Region.END);

        ffd("bamboo_jungle", Region.OVERWORLD, Tag.JUNGLE, Tag.RARE);
        ffd("grove", Region.OVERWORLD, Tag.FOREST, Tag.COLD_OVERWORLD);
        ffd("meadow stony_peaks cherry_grove", Region.OVERWORLD, Tag.EMERALD_SPAWN);
        // 26.3 mangrove swamps are Overworld, but not a swamp-hut biome.
        ffd("mangrove_swamp", Region.OVERWORLD);
        ffd("snowy_slopes frozen_peaks jagged_peaks", Region.OVERWORLD, Tag.EMERALD_SPAWN, Tag.COLD_OVERWORLD);
        ffd("warm_ocean lukewarm_ocean deep_lukewarm_ocean", Region.OVERWORLD, Tag.OCEAN);
        ffd("cold_ocean frozen_ocean deep_cold_ocean deep_frozen_ocean", Region.OVERWORLD, Tag.OCEAN, Tag.COLD_OVERWORLD);
        ffd("crimson_forest", Region.NETHER, Tag.CRIMSON_FOREST);
        ffd("warped_forest", Region.NETHER, Tag.WARPED_FOREST);
        ffd("soul_sand_valley basalt_deltas", Region.NETHER);
    }

    private LegacyBeeBiomes() {}

    private static void overworld(String paths, Tag... tags) {
        add("minecraft", paths, Region.OVERWORLD, tags);
    }

    private static void ffd(String paths, Region region, Tag... tags) {
        add(ResourcefulBees.FFD_MOD_ID, paths, region, tags);
    }

    private static void add(String namespace, String paths, Region region, Tag... tags) {
        Habitat habitat = new Habitat(region, tags);
        for (String path : paths.split(" ")) {
            ResourceLocation id = new ResourceLocation(namespace, path);
            if (HABITATS.put(id, habitat) != null) throw new IllegalStateException("Duplicate bee habitat " + id);
        }
    }

    @Nullable
    static Habitat find(@Nullable ResourceLocation id) { return HABITATS.get(id); }

    @Nullable
    static ResourceLocation alias(ResourceLocation id) {
        if (!"minecraft".equals(id.getResourceDomain())) return null;
        switch (id.getResourcePath()) {
            case "the_end": return new ResourceLocation("minecraft", "sky");
            case "nether_wastes": return new ResourceLocation("minecraft", "hell");
            case "snowy_plains": return new ResourceLocation("minecraft", "ice_flats");
            case "ice_spikes": return new ResourceLocation("minecraft", "mutated_ice_flats");
            case "sunflower_plains": return new ResourceLocation("minecraft", "mutated_plains");
            case "swamp": return new ResourceLocation("minecraft", "swampland");
            case "dark_forest": return new ResourceLocation("minecraft", "roofed_forest");
            case "mushroom_fields": return new ResourceLocation("minecraft", "mushroom_island");
            case "beach": return new ResourceLocation("minecraft", "beaches");
            case "snowy_beach": return new ResourceLocation("minecraft", "cold_beach");
            case "stony_shore": return new ResourceLocation("minecraft", "stone_beach");
            case "badlands": return new ResourceLocation("minecraft", "mesa");
            case "eroded_badlands": return new ResourceLocation("minecraft", "mutated_mesa");
            case "snowy_taiga": return new ResourceLocation("minecraft", "taiga_cold");
            case "old_growth_pine_taiga": return new ResourceLocation("minecraft", "redwood_taiga");
            case "old_growth_spruce_taiga": return new ResourceLocation("minecraft", "mutated_redwood_taiga");
            case "old_growth_birch_forest": return new ResourceLocation("minecraft", "mutated_birch_forest");
            case "flower_forest": return new ResourceLocation("minecraft", "mutated_forest");
            case "windswept_hills": return new ResourceLocation("minecraft", "extreme_hills");
            case "windswept_forest": return new ResourceLocation("minecraft", "extreme_hills_with_trees");
            case "windswept_gravelly_hills": return new ResourceLocation("minecraft", "mutated_extreme_hills");
            case "windswept_savanna": return new ResourceLocation("minecraft", "mutated_savanna");
            case "savanna_plateau": return new ResourceLocation("minecraft", "savanna_rock");
            case "sparse_jungle": return new ResourceLocation("minecraft", "jungle_edge");
            default:
                ResourceLocation ffd = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, id.getResourcePath());
                return HABITATS.containsKey(ffd) ? ffd : null;
        }
    }

    static Biome biomeAt(World world, BlockPos pos) {
        // The 1.12 column biome cannot distinguish FFD's Nether variants at different Y levels.
        if (world.provider.isNether() && NetherGeneration.isModern(world)) {
            return NetherBiomeSource.legacy(FFDVerticalBiomeManager.getBiome(world, pos));
        }
        return world.getBiome(pos);
    }
}
