package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.entity.BundledBeeTypes;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.core.FFDGameplayHooks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class BeeNaturalSpawnsTest {
    @BeforeClass
    public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void installsForgeSpawnEntriesInASeparateCategoryWithoutDuplicatingThem() {
        Map<ResourceLocation, Class<? extends EntityLiving>> registered = new HashMap<>();
        BundledBeeTypes.register((path, id, type) -> registered.put(new ResourceLocation("resourcefulbees", path), type));
        int originalCategoryCount = EnumCreatureType.values().length;
        EnumCreatureType category = BeeNaturalSpawns.createCategory();
        assertEquals(0, FFDGameplayHooks.biomeCreatureTypeSwitch(new int[originalCategoryCount], category.ordinal()));
        assertTrue(Arrays.asList(EnumCreatureType.values()).contains(category));
        assertEquals(20, category.getMaxNumberOfCreature());
        assertTrue(category.getPeacefulCreature());
        assertFalse(category.getAnimal());
        assertSame(EntityResourcefulBee.class, category.getCreatureClass());

        // Use private lists for the appended category, just as FFD does in a transformed JVM.
        // The raw Biome enum switch table may have already been initialized by another JUnit class.
        Biome plains = biome("plains", category);
        Biome deepOcean = biome("deep_ocean", category);
        Biome hell = biome("hell", category);
        Biome sky = biome("sky", category);
        Biome ffdWarped = biome("farmers_future_delight:warped_forest", category);
        List<Biome> biomes = Arrays.asList(plains, deepOcean, hell, sky, ffdWarped);
        List<Biome.SpawnListEntry> vanilla = new ArrayList<>(plains.getSpawnableList(EnumCreatureType.CREATURE));
        assertFalse(vanilla.isEmpty());
        BeeNaturalSpawns.install(category, biomes, registered);
        BeeNaturalSpawns.install(category, biomes, registered);
        assertEquals(vanilla, plains.getSpawnableList(EnumCreatureType.CREATURE));
        assertEquals(10, plains.getSpawnableList(category).size());
        assertTrue(deepOcean.getSpawnableList(category).isEmpty());
        assertEquals(3, hell.getSpawnableList(category).size());
        assertEquals(1, sky.getSpawnableList(category).size());
        assertEquals(4, ffdWarped.getSpawnableList(category).size());
        assertSpawn(plains, category, registered.get(id("dungeon")), 1);
        assertSpawn(sky, category, registered.get(id("ender")), 3);
        assertSpawn(ffdWarped, category, registered.get(id("warped_fungus")), 3);
    }

    @Test
    public void loosePackCanContinueIntoAnotherEligibleBiomeWithoutSharingMutableRows() {
        Map<ResourceLocation, Class<? extends EntityLiving>> registered = new HashMap<>();
        BundledBeeTypes.register((path, id, type) -> registered.put(new ResourceLocation("resourcefulbees", path), type));
        EnumCreatureType category = BeeNaturalSpawns.createCategory();
        Biome plains = biome("plains", category);
        Biome forest = biome("forest", category);
        Biome ocean = biome("deep_ocean", category);
        BeeNaturalSpawns.install(category, Arrays.asList(plains, forest, ocean), registered);

        Class<? extends EntityLiving> coal = registered.get(id("coal"));
        List<Biome.SpawnListEntry> forestRows = forest.getSpawnableList(category);
        Biome.SpawnListEntry fromPlains = spawn(plains, category, coal);
        Biome.SpawnListEntry fromForest = spawn(forest, category, coal);
        assertNotSame(fromPlains, fromForest);
        // List.contains is the actual WorldServer.canCreatureTypeSpawnHere membership check.
        assertTrue(forestRows.contains(fromPlains));
        assertTrue(plains.getSpawnableList(category).contains(fromForest));
        assertEquals(fromPlains.hashCode(), fromForest.hashCode());
        assertFalse(ocean.getSpawnableList(category).contains(fromPlains));
        assertNotEquals(fromPlains, spawn(forest, category, registered.get(id("iron"))));

        Biome.SpawnListEntry foreign = new Biome.SpawnListEntry(coal, 8, 1, 3);
        assertNotEquals(fromPlains, foreign);
        assertNotEquals(foreign, fromPlains);
        fromForest.itemWeight = 4;
        assertEquals(8, fromPlains.itemWeight);
        assertTrue(forestRows.contains(fromPlains)); // Only selection weight changed.
        fromForest.maxGroupCount = 2;
        assertEquals(3, fromPlains.maxGroupCount);
        assertFalse(forestRows.contains(fromPlains)); // Different count provider no longer matches.
    }

    @Test
    public void ambientPredicateUsesOnlyTheEffectiveLocationAndBiomeRules() {
        LegacyBeeBiomes.Habitat plains = LegacyBeeBiomes.find(Biomes.PLAINS.getRegistryName());
        assertEquals(7, BeeNaturalSpawns.ruleAt(plains, id("dungeon")).maxLight);
        assertEquals(7, BeeNaturalSpawns.ruleAt(plains, id("beeper")).maxLight);
        assertEquals(15, BeeNaturalSpawns.ruleAt(plains, id("coal")).maxLight);
        assertNull(BeeNaturalSpawns.ruleAt(plains, id("ender")));
        assertNull(BeeNaturalSpawns.ruleAt(plains, id("courier")));
    }

    private static ResourceLocation id(String stem) { return new ResourceLocation("resourcefulbees", stem + "_bee"); }

    private static Biome biome(String path, EnumCreatureType category) {
        Biome biome = new Biome(new Biome.BiomeProperties(path)) {
            private final List<SpawnListEntry> customRows = new ArrayList<>();

            @Override public List<SpawnListEntry> getSpawnableList(EnumCreatureType type) {
                // Plain JUnit does not run the FFD transformer for newer enum ordinals.
                return type == category ? customRows : super.getSpawnableList(type);
            }
        };
        biome.setRegistryName(new ResourceLocation(path));
        return biome;
    }

    private static Biome.SpawnListEntry spawn(Biome biome, EnumCreatureType category, Class<? extends EntityLiving> type) {
        return biome.getSpawnableList(category).stream().filter(candidate -> candidate.entityClass == type)
                .findFirst().orElseThrow(() -> new AssertionError("Spawn not found: " + type));
    }

    private static void assertSpawn(Biome biome, EnumCreatureType category, Class<? extends EntityLiving> type, int maxGroupCount) {
        Biome.SpawnListEntry entry = spawn(biome, category, type);
        assertEquals(8, entry.itemWeight);
        assertEquals(1, entry.minGroupCount);
        assertEquals(maxGroupCount, entry.maxGroupCount);
    }
}
