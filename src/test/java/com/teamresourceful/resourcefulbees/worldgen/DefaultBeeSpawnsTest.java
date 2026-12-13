package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

public class DefaultBeeSpawnsTest {
    static final Path UPSTREAM = Paths.get("upstream/26.3/main/data/resourcefulbees");

    static JsonObject read(Path path) throws IOException {
        try (Reader in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(in).getAsJsonObject();
        }
    }

    @Test
    public void optionalRareEntriesKeepOriginalWeightsCountsAndBothFlags() throws IOException {
        Path modifiers = UPSTREAM.resolve("neoforge/biome_modifier");
        LegacyBeeBiomes.Habitat rare = LegacyBeeBiomes.find(new ResourceLocation("minecraft:mutated_forest"));
        LegacyBeeBiomes.Habitat common = LegacyBeeBiomes.find(new ResourceLocation("minecraft:forest"));
        for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.RARE_RULES) {
            JsonObject modifier = read(modifiers.resolve(rule.modifier + ".json"));
            JsonObject spawn = modifier.getAsJsonObject("spawn");
            assertEquals(rule.species.toString(), spawn.get("type").getAsString());
            assertEquals(rule.weight, spawn.get("weight").getAsInt());
            assertEquals(rule.minCount, spawn.get("count").getAsInt());
            assertEquals(rule.maxCount, spawn.get("count").getAsInt());
            assertEquals("#c:is_rare", modifier.get("whitelist").getAsString());
            assertFalse(modifier.has("spawnPredicate"));
            assertEquals(15, rule.maxLight);
        }
        for (boolean dev : Arrays.asList(false, true)) for (boolean supporter : Arrays.asList(false, true)) {
            Set<ResourceLocation> enabled = BundledDefaults.load(dev, supporter).ids(BundledDefaults.Kind.BEE);
            int mask = DefaultBeeSpawns.rareMask(enabled::contains);
            assertEquals(20 + (dev ? 3 : 0) + (supporter ? 1 : 0), DefaultBeeSpawns.activeRules(mask).size());
            for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.RARE_RULES) {
                assertEquals(enabled.contains(rule.species), DefaultBeeSpawns.pool(rare, mask).contains(rule));
                assertFalse(DefaultBeeSpawns.pool(common, mask).contains(rule));
            }
        }
    }

    @Test
    public void matchesFixedArchivedUnconditionalModifiersAndOnlyUsesBaseSpecies() throws IOException {
        Path modifiers = UPSTREAM.resolve("neoforge/biome_modifier");
        Set<String> unrepresented = new HashSet<>();
        Set<String> actual = new HashSet<>();
        Set<ResourceLocation> catalog = BundledDefaults.load().ids(BundledDefaults.Kind.BEE);
        try (Stream<Path> paths = Files.list(modifiers)) {
            for (Path file : paths.collect(Collectors.toList())) {
                JsonObject modifier = read(file);
                String type = modifier.get("type").getAsString();
                if (type.equals("resourcefulbees:spawns")) actual.add(file.getFileName().toString());
                if (type.equals("resourcefulbees:dev_spawns") || type.equals("resourcefulbees:supporter_spawns")) {
                    ResourceLocation species = new ResourceLocation(modifier.getAsJsonObject("spawn").get("type").getAsString());
                    unrepresented.add(species.getResourcePath());
                    assertFalse(catalog.contains(species));
                }
            }
        }
        assertEquals(new HashSet<>(Arrays.asList("abbee_bee", "kitten_bee", "oreo_bee", "yeti_bee")), unrepresented);
        for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.RULES) {
            assertTrue(actual.remove(rule.modifier + ".json"));
            JsonObject modifier = read(modifiers.resolve(rule.modifier + ".json"));
            JsonObject spawn = modifier.getAsJsonObject("spawn");
            assertEquals(spawn.get("type").getAsString(), rule.species.toString());
            assertTrue(catalog.contains(rule.species));
            assertEquals(spawn.get("weight").getAsInt(), rule.weight);
            JsonElement count = spawn.get("count");
            if (count.isJsonObject()) {
                assertEquals("minecraft:uniform", count.getAsJsonObject().get("type").getAsString());
                assertEquals(count.getAsJsonObject().get("min_inclusive").getAsInt(), rule.minCount);
                assertEquals(count.getAsJsonObject().get("max_inclusive").getAsInt(), rule.maxCount);
            } else {
                assertEquals(count.getAsInt(), rule.minCount);
                assertEquals(count.getAsInt(), rule.maxCount);
            }
            String whitelist = modifier.get("whitelist").getAsString();
            String blacklist = modifier.has("blacklist") ? modifier.get("blacklist").getAsString() : "";
            switch (rule.selector) {
                case LAND: assertEquals("#minecraft:is_overworld #minecraft:is_ocean", whitelist + " " + blacklist); break;
                case COLD: assertEquals("#c:is_cold/overworld #minecraft:is_ocean", whitelist + " " + blacklist); break;
                case EMERALD: assertEquals("#resourcefulbees:emerald_spawn", whitelist + blacklist); break;
                case SPOOKY_MUSHROOM: assertEquals("#resourcefulbees:spooky_mushroom", whitelist + blacklist); break;
                case NETHER: assertEquals("#minecraft:is_nether", whitelist + blacklist); break;
                case END: assertEquals("#minecraft:is_end", whitelist + blacklist); break;
                case CRIMSON: assertEquals("minecraft:crimson_forest", whitelist + blacklist); break;
                case WARPED: assertEquals("minecraft:warped_forest", whitelist + blacklist); break;
                default: throw new AssertionError(rule.selector);
            }
            if (modifier.has("spawnPredicate")) {
                JsonObject predicate = modifier.getAsJsonObject("spawnPredicate");
                assertFalse(predicate.has("position"));
                if (rule.modifier.equals("dungeon")) assertTrue(predicate.has("y"));
                assertEquals(predicate.getAsJsonObject("light").getAsJsonObject("light").get("max").getAsInt(), rule.maxLight);
            } else assertEquals(15, rule.maxLight);
        }
        assertTrue(actual.toString(), actual.isEmpty());
    }

    @Test
    public void projectsActualTagsRatherThanBroadForgeTypes() {
        assertEquals(10, pool("minecraft:plains").size());
        assertContains("minecraft:beaches", "coal_bee");
        assertContains("minecraft:stone_beach", "icy_bee");
        assertContains("minecraft:taiga", "icy_bee");
        assertContains("minecraft:extreme_hills_with_trees", "emerald_bee");
        assertContains("minecraft:mushroom_island_shore", "red_mushroom_bee");
        assertContains("minecraft:roofed_forest", "brown_mushroom_bee");
        assertContains("farmers_future_delight:meadow", "emerald_bee");
        assertContains("farmers_future_delight:cherry_grove", "emerald_bee");
        assertEquals(pool("minecraft:plains"), pool("farmers_future_delight:mangrove_swamp"));
        assertContains("farmers_future_delight:frozen_peaks", "icy_bee");
        assertContains("farmers_future_delight:crimson_forest", "crimson_fungus_bee");
        assertContains("farmers_future_delight:warped_forest", "warped_fungus_bee");
        assertEquals(3, pool("minecraft:hell").size());
        assertEquals(pool("minecraft:hell"), pool("farmers_future_delight:soul_sand_valley"));
        assertEquals(pool("minecraft:hell"), pool("farmers_future_delight:basalt_deltas"));
        assertEquals(1, pool("minecraft:sky").size());
        assertContains("minecraft:sky", "ender_bee");
        for (String id : Arrays.asList("minecraft:deep_ocean", "minecraft:frozen_ocean", "minecraft:void",
                "farmers_future_delight:deep_frozen_ocean", "example:plains")) {
            assertTrue(id, pool(id).isEmpty());
        }
    }

    private static void assertContains(String biome, String bee) {
        assertTrue(biome + " lacks " + bee, pool(biome).stream().anyMatch(rule -> rule.species.getResourcePath().equals(bee)));
    }

    private static List<DefaultBeeSpawns.Rule> pool(String biome) {
        return DefaultBeeSpawns.pool(LegacyBeeBiomes.find(new ResourceLocation(biome)));
    }
}
