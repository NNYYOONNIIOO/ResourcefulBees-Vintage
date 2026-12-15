package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** The locator consumes the native RB spawn pool, never the nest rules or a live entity list. */
public final class LocatorHabitats {
    private LocatorHabitats() {}

    public static Biome sample(WorldServer world, BlockPos pos) {
        if (world.provider.isNether() && NetherGeneration.isModern(world)) {
            // FFD reads the loaded vertical biome palette first and samples the seed for missing chunks.
            return NetherBiomeSource.legacy(FFDVerticalBiomeManager.getBiome(world, pos));
        }
        return world.getBiome(pos);
    }

    public static boolean spawns(Biome biome, ResourceLocation bee) {
        for (Biome.SpawnListEntry entry : BeeNaturalSpawns.entries(biome)) {
            if (bee.equals(EntityList.getKey(entry.entityClass))) return true;
        }
        return false;
    }

    public static List<ResourceLocation> candidates(WorldServer world) {
        Set<ResourceLocation> ids = new TreeSet<>();
        BiomeProvider provider = world.getBiomeProvider();
        BeeSpawnRules rules = BeeNaturalSpawns.rulesFor(world);
        int dimension = world.provider.getDimension();
        DimensionType type = world.provider.getDimensionType();
        boolean customSurface = rules != null && rules.hasDimension(dimension) && type != DimensionType.OVERWORLD
                && type != DimensionType.NETHER && type != DimensionType.THE_END;
        if (world.provider.isNether() && NetherGeneration.source(world) != null) {
            // The legacy fixed-biome provider alone cannot describe FFD's modern Nether.
            for (FFDVerticalBiome biome : new FFDVerticalBiome[]{FFDVerticalBiome.NETHER_WASTES,
                    FFDVerticalBiome.CRIMSON_FOREST, FFDVerticalBiome.WARPED_FOREST,
                    FFDVerticalBiome.SOUL_SAND_VALLEY, FFDVerticalBiome.BASALT_DELTAS}) {
                add(ids, NetherBiomeSource.legacy(biome));
            }
        } else if (customSurface) {
            for (Biome biome : ForgeRegistries.BIOMES) {
                if (provider.isFixedBiome() && biome != provider.getFixedBiome()) continue;
                for (BeeSpawnRules.Row row : rules.boundPool(biome.getRegistryName(), dimension).rows) ids.add(row.species);
            }
        } else if (provider.isFixedBiome()) {
            add(ids, provider.getFixedBiome());
        } else {
            // 1.12 has no BiomeSource.possibleBiomes; getBiomesToSpawnIn only means player spawn.
            // For variable providers project the installed spawn pools onto the backport's dimension habitats.
            LegacyBeeBiomes.Region region = world.provider.isNether() ? LegacyBeeBiomes.Region.NETHER
                    : world.provider.getDimensionType() == DimensionType.THE_END ? LegacyBeeBiomes.Region.END
                    : LegacyBeeBiomes.Region.OVERWORLD;
            for (Biome biome : ForgeRegistries.BIOMES) {
                LegacyBeeBiomes.Habitat habitat = LegacyBeeBiomes.find(biome.getRegistryName());
                if (habitat != null && habitat.region == region) add(ids, biome);
            }
        }
        if (rules != null) ids.removeIf(id -> !rules.allowsDimension(id, dimension));
        return new ArrayList<>(ids);
    }

    private static void add(Set<ResourceLocation> ids, Biome biome) {
        if (biome == null) return;
        for (Biome.SpawnListEntry spawn : BeeNaturalSpawns.entries(biome)) {
            ResourceLocation id = EntityList.getKey(spawn.entityClass);
            if (id != null && BeeContent.isDefined(id)) ids.add(id);
        }
    }
}
