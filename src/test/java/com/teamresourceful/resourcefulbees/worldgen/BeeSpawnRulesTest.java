package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.entity.BundledBeeTypes;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class BeeSpawnRulesTest {
    private static final ResourceLocation ORCHARD = id("smokepack:orchard/third_party_bee");
    private static final String UNIFORM = "{\"type\":\"minecraft:uniform\",\"min_inclusive\":2,\"max_inclusive\":4}";
    private static final String CLAMPED_NORMAL = "{\"type\":\"minecraft:clamped_normal\",\"mean\":2,\"deviation\":1,"
            + "\"min_inclusive\":1,\"max_inclusive\":3}";
    private static final String ANCIENT_CITY = "{\"structures\":\"minecraft:ancient_city\"}";
    private static final String HIGH_ONLY = "{\"position\":{\"y\":80}}";
    private static final String META = "{\"pack\":{\"pack_format\":1,\"description\":\"R73 test\"}}";
    private static final EnumCreatureType TEST_CATEGORY = EnumCreatureType.AMBIENT;
    private static final BlockPos NEST = new BlockPos(8, 65, 8);
    private static final BlockPos HIGH = new BlockPos(8, 80, 8);

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();
    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void mysticPackKeepsDimensionSpecificSpeciesOutOfOtherNests() throws IOException {
        Path pack = Paths.get("mystic-star/config/resourcefulbees/pack");
        Map<ResourceLocation, LegacyDataPacks.Resource> modifiers = LegacyDataPacks.load(
                Collections.singletonList(pack), scratch.newFolder().toPath(), BeeSpawnRules.MODIFIERS).get(BeeSpawnRules.MODIFIERS);
        Map<ResourceLocation, Class<? extends EntityLiving>> types = bundled();
        Set<ResourceLocation> custom = new HashSet<>();
        for (LegacyDataPacks.Resource resource : modifiers.values()) {
            ResourceLocation bee = id(resource.object().getAsJsonObject("spawn").get("type").getAsString());
            custom.add(bee);
            types.put(bee, EntityPig.class);
        }
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        ResourceLocation twilight = id("twilightforest:twilight_forest");
        biomes.add(twilight);
        BeeSpawnRules rules = BeeSpawnRules.prepare(modifiers, tags(biomes), biomes, types, false, false);
        assertEquals(18, custom.size());
        assertEquals(12, rules.boundPool(id("plains"), 0).rows.size());
        assertEquals(2, rules.boundPool(id("hell"), -1).rows.size());
        assertEquals(4, rules.boundPool(twilight, 7).rows.size());
        assertEquals(4, rules.pool(twilight).rows.size());
        assertTrue(rules.nestPool(twilight, 0).isEmpty());
        assertTrue(rules.boundPool(id("plains"), 7).isEmpty());
        assertTrue(rules.boundPool(id("deep_ocean"), 0).isEmpty());
        assertFalse(rules.hasDimension(1));
        TestWorld world = new TestWorld(null, Biomes.PLAINS, null, false);
        for (BeeSpawnRules.Row row : rules.pool(twilight).rows) {
            world.provider.setDimension(0);
            assertFalse(rules.position(row.species).matches(world, NEST, Biomes.PLAINS));
            world.provider.setDimension(7);
            assertTrue(rules.position(row.species).matches(world, NEST, Biomes.PLAINS));
        }
    }

    @Test public void noPackMatchesFixedR72RowsAndEveryWeightTicket() throws IOException {
        Map<ResourceLocation, Class<? extends EntityLiving>> types = bundled();
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        for (String name : Arrays.asList("crimson_forest", "warped_forest", "mangrove_swamp", "meadow", "grove",
                "soul_sand_valley", "bamboo_jungle", "deep_cold_ocean")) {
            biomes.add(id("farmers_future_delight:" + name));
        }
        for (boolean rare : new boolean[]{false, true}) {
            BeeSpawnRules rules = BeeSpawnRules.prepare(Collections.emptyMap(), tags(biomes), biomes, types, rare, rare);
            for (ResourceLocation biome : biomes) {
                List<DefaultBeeSpawns.Rule> expected = DefaultBeeSpawns.pool(LegacyBeeBiomes.find(biome), rare ? 15 : 0);
                BeeSpawnRules.Pool pool = rules.pool(biome);
                assertFalse(biome.toString(), pool.changesDefaults);
                assertEquals(biome.toString(), expected.size(), pool.rows.size());
                int totalWeight = expected.stream().mapToInt(row -> row.weight).sum();
                for (int i = 0; i < expected.size(); i++) {
                    DefaultBeeSpawns.Rule old = expected.get(i);
                    assertEquals(new BeeSpawnRules.Row(old.species, old.weight, old.minCount, old.maxCount, old.minCount != old.maxCount), pool.rows.get(i));
                }
                for (int t = 0; t < totalWeight; t++) {
                    assertEquals(DefaultBeeSpawns.choose(expected, rolls(totalWeight, t)).species,
                            pool.choose(rolls(totalWeight, t)));
                }
            }
        }
    }

    @Test public void winningZipReplacesTheModifierRatherThanAppendingOrOverwritingBySpecies() throws IOException {
        Path packs = scratch.newFolder("packs").toPath();
        Path low = packs.resolve("01-directory");
        pack(low, "resourcefulbees:coal", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:plains\"", "", "5", "1", ""));
        Path high = packs.resolve("02-override.zip");
        String replacement = spawn("spawns", "resourcefulbees:emerald_bee", "\"minecraft:deep_ocean\"", "", "17", UNIFORM, "");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(high))) {
            zip(out, "pack.mcmeta", META);
            zip(out, path("resourcefulbees:coal"), replacement);
        }
        pack(low, "smokepack:emerald_also", spawn("spawns", "resourcefulbees:emerald_bee", "\"minecraft:deep_ocean\"", "", "4", "1", ""));
        BeeSpawnRules rules = fromPacks(packs, bundled());
        assertFalse(rules.pool(id("plains")).contains(id("resourcefulbees:coal_bee")));
        assertEquals(Arrays.asList(new BeeSpawnRules.Row(id("resourcefulbees:emerald_bee"), 17, 2, 4, true),
                new BeeSpawnRules.Row(id("resourcefulbees:emerald_bee"), 4, 1, 1, false)), rules.pool(id("deep_ocean")).rows);
        assertFalse(rules.pool(id("ocean")).contains(id("resourcefulbees:emerald_bee")));
        List<Biome.SpawnListEntry> untouched = new ArrayList<>();
        BeeNaturalSpawns.install(TEST_CATEGORY, Collections.singletonList(Biomes.PLAINS), bundled());
        try {
            List<Biome.SpawnListEntry> original = Biomes.PLAINS.getSpawnableList(TEST_CATEGORY);
            untouched.addAll(original);
            List<Biome.SpawnListEntry> overlaid = new ArrayList<>(original);
            BeeNaturalSpawns.overlay(overlaid, rules, id("plains"));
            assertEquals(untouched, original);
            assertEquals(untouched.size() - 1, overlaid.size());
        } finally {
            Biomes.PLAINS.getSpawnableList(TEST_CATEGORY).removeIf(row -> EntityResourcefulBee.class.isAssignableFrom(row.entityClass));
        }
    }

    @Test public void disabledWinnerMasksBothTheLowerPackAndSyntheticDefaultBeforeReadingPayload() throws IOException {
        Path packs = scratch.newFolder("disabled-winner").toPath();
        ResourceLocation coal = id("resourcefulbees:coal_bee"), iron = id("resourcefulbees:iron_bee");
        assertTrue(fromPacks(packs, bundled()).pool(id("plains")).contains(coal));
        pack(packs.resolve("01-low"), "resourcefulbees:coal", spawn("spawns", coal.toString(), "\"minecraft:deep_ocean\"",
                "", "17", "1", "{}"));
        assertTrue(fromPacks(packs, bundled()).pool(id("deep_ocean")).contains(coal));
        pack(packs.resolve("02-high"), "resourcefulbees:coal",
                "{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}],\"neoforge:value\":false,\"type\":[]}");

        BeeSpawnRules rules = fromPacks(packs, bundled());
        assertFalse(rules.pool(id("plains")).contains(coal));
        assertFalse(rules.pool(id("deep_ocean")).contains(coal));
        assertNull(rules.position(coal));
        assertTrue(rules.pool(id("plains")).contains(iron));
    }

    @Test public void disabledModifierAddsNeitherItsRowNorItsSpeciesPredicate() throws IOException {
        Path packs = scratch.newFolder("disabled-predicate").toPath();
        Path pack = packs.resolve("conditions");
        ResourceLocation iron = id("resourcefulbees:iron_bee");
        String active = spawn("spawns", iron.toString(), "\"minecraft:deep_ocean\"", "", "17", "1",
                "{\"position\":{\"y\":80}}");
        pack(pack, "smokepack:a_enabled", "{\"neoforge:conditions\":[{\"type\":\"neoforge:always\"}]," + active.substring(1));
        String disabled = spawn("spawns", iron.toString(), "\"minecraft:deep_ocean\"", "", "31", "1", "{}");
        pack(pack, "smokepack:z_disabled", "{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]," + disabled.substring(1));

        BeeSpawnRules rules = fromPacks(packs, bundled());
        assertEquals(Collections.singletonList(new BeeSpawnRules.Row(iron, 17, 1, 1, false)), rules.pool(id("deep_ocean")).rows);
        TestWorld world = new TestWorld(null, Biomes.PLAINS, null, false);
        assertTrue(rules.position(iron).matches(world, HIGH, Biomes.PLAINS));
        assertFalse(rules.position(iron).matches(world, NEST, Biomes.PLAINS));
    }

    @Test public void vanillaFeatureContextAndConditionalJsonFormsMatchTheFixedRegistryLoader() throws IOException {
        Path packs = scratch.newFolder("conditional-forms").toPath();
        Path pack = packs.resolve("conditions");
        ResourceLocation iron = id("resourcefulbees:iron_bee");
        String row = spawn("spawns", iron.toString(), "\"minecraft:deep_ocean\"", "", "7", "1", "");
        String vanilla = "{\"type\":\"neoforge:feature_flags_enabled\",\"flags\":[\"minecraft:vanilla\"]}";
        String experiment = "{\"type\":\"neoforge:feature_flags_enabled\",\"flags\":[\"minecraft:vanilla\",\"minecraft:minecart_improvements\"]}";
        pack(pack, "smokepack:both_flags", "{\"neoforge:conditions\":[" + experiment + "]," + row.substring(1));
        pack(pack, "smokepack:empty_conditions", "{\"neoforge:conditions\":[],\"neoforge:value\":" + row + "}");
        pack(pack, "smokepack:null_conditions", "{\"neoforge:conditions\":null,\"neoforge:value\":false," + row.substring(1));
        pack(pack, "smokepack:vanilla_and_not_experiment", "{\"neoforge:conditions\":[" + vanilla
                + ",{\"type\":\"neoforge:not\",\"value\":" + experiment + "}],\"neoforge:value\":null," + row.substring(1));
        assertEquals(Collections.nCopies(3, new BeeSpawnRules.Row(iron, 7, 1, 1, false)),
                fromPacks(packs, bundled()).pool(id("deep_ocean")).rows);
    }

    @Test public void unsupportedAndMalformedConditionsAreCandidateErrorsWithSourceAndPath() throws IOException {
        Path packs = scratch.newFolder("invalid-conditions").toPath();
        Path pack = packs.resolve("bad-conditions");
        String row = spawn("spawns", "resourcefulbees:iron_bee", "\"minecraft:deep_ocean\"", "", "7", "1", "");
        String unknown = "{\"type\":\"othermod:condition\"}";
        String[][] cases = {
                {"[{\"type\":\"neoforge:never\"}," + unknown + "]", "neoforge:conditions[1].type", "othermod:condition"},
                {"[{\"type\":\"neoforge:not\",\"value\":" + unknown + "}]", "neoforge:conditions[0].value.type", "othermod:condition"},
                {"[{\"type\":\"neoforge:or\",\"values\":[{\"type\":\"neoforge:always\"}," + unknown + "]}]",
                        "neoforge:conditions[0].values[1].type", "othermod:condition"},
                {"[{\"type\":\"neoforge:never\"},{\"type\":\"neoforge:registered\",\"registry\":\"test:unknown\",\"value\":\"stone\"}]",
                        "neoforge:conditions[1].registry", "Unsupported registry test:unknown"},
                {"[{\"type\":\"neoforge:registered\",\"registry\":false,\"value\":\"stone\"}]",
                        "neoforge:conditions[0].registry", "string for registry"},
                {"[{\"type\":\"neoforge:registered\",\"value\":7}]", "neoforge:conditions[0].value", "string for value"},
                {"[{\"type\":\"neoforge:tag_empty\",\"tag\":\"#test:missing\"}]", "neoforge:conditions[0].tag", "Invalid modern ID"},
                {"[{\"type\":\"neoforge:tag_empty\",\"tag\":\"test:missing\"}]",
                        "neoforge:conditions[0].registry", "No candidate tags for registry minecraft:item"},
                {"[{\"type\":\"neoforge:feature_flags_enabled\",\"flags\":[\"test:unknown\"]}]", "neoforge:conditions[0].flags[0]", "test:unknown"},
                {"[{\"type\":\"neoforge:feature_flags_enabled\",\"flags\":[]}]", "neoforge:conditions[0].flags", "non-empty"},
                {"[{\"type\":\"neoforge:and\",\"values\":[{\"type\":\"neoforge:never\"},false]}]",
                        "neoforge:conditions[0].values[1]", "object"},
                {"{}", "neoforge:conditions", "list"}
        };
        for (String[] fixture : cases) {
            pack(pack, "smokepack:bad", "{\"neoforge:conditions\":" + fixture[0] + "," + row.substring(1));
            IOException failure = assertThrows(fixture[0], IOException.class, () -> fromPacks(packs, bundled()));
            for (String messagePart : Arrays.asList("smokepack:bad", "bad-conditions", fixture[1], fixture[2])) {
                assertTrue(failure.getMessage(), failure.getMessage().contains(messagePart));
            }
        }
        pack(pack, "smokepack:bad", "{\"neoforge:conditions\":[{\"type\":\"neoforge:always\"}],\"type\":[]}");
        assertTrue(assertThrows(IOException.class, () -> fromPacks(packs, bundled())).getMessage().contains("type must be a string"));
    }

    @Test public void tagsAliasesAndMissingBiomesStayExactAndMissingBlacklistsDoNotOpenRules() throws IOException {
        Path packs = scratch.newFolder("pack-tags").toPath();
        Path pack = packs.resolve("biomes");
        pack(pack, "smokepack:tagged", spawn("spawns", "resourcefulbees:coal_bee", "\"#smokepack:two\"",
                "\"minecraft:ocean\"", "7", "2", ""));
        pack(pack, "smokepack:alias", spawn("spawns", "resourcefulbees:coal_bee", "[\"minecraft:the_end\",\"minecraft:pale_garden\"]",
                "", "9", "2", ""));
        pack(pack, "smokepack:unknown_blacklist", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:ocean\"",
                "\"#smokepack:missing\"", "100", "2", ""));
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        Map<ResourceLocation, Set<ResourceLocation>> tags = tags(biomes);
        tags.put(id("smokepack:two"), new HashSet<>(Arrays.asList(id("deep_ocean"), id("ocean"))));
        BeeSpawnRules rules = BeeSpawnRules.prepare(winners(packs), tags, biomes, bundled(), false, false);
        assertEquals(7, rules.pool(id("deep_ocean")).rows.get(0).weight);
        assertTrue(rules.pool(id("ocean")).isEmpty());
        assertTrue(rules.pool(id("pale_garden")).isEmpty());
        assertTrue(rules.pool(id("sky")).contains(id("resourcefulbees:coal_bee")));
    }

    @Test public void skippedRowsDoNotReplaceMissingContentWithVanillaAndOptionalRowsFollowTheirGates() throws IOException {
        Path packs = scratch.newFolder("pack-types").toPath();
        Path pack = packs.resolve("types");
        pack(pack, "resourcefulbees:coal", "{\"type\":\"neoforge:none\"}");
        pack(pack, "smokepack:no_such_bee", spawn("spawns", "minecraft:bee", "\"minecraft:deep_ocean\"", "", "1", "1", ""));
        pack(pack, "smokepack:unsupported_position", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:deep_ocean\"",
                "", "1", "1", "{\"structures\":[\"minecraft:trial_chambers\"]}"));
        pack(pack, "smokepack:unsupported_group", spawn("spawns", "resourcefulbees:iron_bee", "\"minecraft:deep_ocean\"",
                "", "1", CLAMPED_NORMAL, ""));
        pack(pack, "smokepack:dev", spawn("dev_spawns", "resourcefulbees:coal_bee", "\"minecraft:deep_ocean\"", "", "5", "1", ""));
        pack(pack, "smokepack:supporter", spawn("supporter_spawns", "resourcefulbees:iron_bee", "\"minecraft:deep_ocean\"", "", "6", "1", ""));
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        Map<ResourceLocation, LegacyDataPacks.Resource> rules = winners(packs);
        Map<ResourceLocation, Class<? extends EntityLiving>> types = bundled();
        for (boolean dev : new boolean[]{false, true}) for (boolean supporter : new boolean[]{false, true}) {
            BeeSpawnRules result = BeeSpawnRules.prepare(rules, tags(biomes), biomes, types, dev, supporter);
            ResourceLocation coal = id("resourcefulbees:coal_bee"), iron = id("resourcefulbees:iron_bee");
            List<BeeSpawnRules.Row> expected = new ArrayList<>();
            if (dev) expected.add(new BeeSpawnRules.Row(coal, 5, 1, 1, false));
            if (supporter) expected.add(new BeeSpawnRules.Row(iron, 6, 1, 1, false));
            expected.add(new BeeSpawnRules.Row(coal, 1, 1, 1, false)); // The position does not remove this row.
            assertEquals(expected, result.pool(id("deep_ocean")).rows);
            assertFalse(result.position(coal).matches(new TestWorld(null, Biomes.DEEP_OCEAN, null, false), HIGH, Biomes.DEEP_OCEAN));
            assertFalse(result.pool(id("plains")).contains(coal));
        }
    }

    @Test public void malformedFieldAndOverflowAreCandidateErrorsNotCoercions() throws IOException {
        Path packs = scratch.newFolder("bad-packs").toPath();
        Path pack = packs.resolve("bad");
        for (String bad : new String[]{"-1", "1.5", "2147483648", "\"4\"", "true"}) {
            pack(pack, "smokepack:bad", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:deep_ocean\"", "", bad, "1", ""));
            try {
                fromPacks(packs, bundled());
                fail("accepted " + bad);
            } catch (IOException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().contains("smokepack:bad") && expected.getMessage().contains("spawn.weight"));
            }
        }
        pack(pack, "smokepack:bad", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:plains\"", "", "2147483647", "1", ""));
        try {
            fromPacks(packs, bundled());
            fail("Forge cannot accept an overflowing total");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("weight exceeds") && expected.getMessage().contains("minecraft:plains"));
        }
    }

    @Test public void singletonUniformStillRollsAndZeroWeightCannotBeSelected() throws IOException {
        Path packs = scratch.newFolder("count-packs").toPath();
        Path pack = packs.resolve("counts");
        pack(pack, "smokepack:constant", spawn("spawns", "resourcefulbees:emerald_bee", "\"minecraft:ocean\"", "", "3",
                "{\"type\":\"minecraft:constant\",\"value\":2}", ""));
        pack(pack, "smokepack:uniform", spawn("spawns", "resourcefulbees:emerald_bee", "\"minecraft:deep_ocean\"", "", "7",
                "{\"type\":\"minecraft:uniform\",\"min_inclusive\":2,\"max_inclusive\":2}", ""));
        pack(pack, "resourcefulbees:end", spawn("spawns", "resourcefulbees:ender_bee", "\"minecraft:sky\"", "", "0", "1", ""));
        BeeSpawnRules rules = fromPacks(packs, bundled());
        List<Biome.SpawnListEntry> fixed = new ArrayList<>(), uniform = new ArrayList<>();
        BeeNaturalSpawns.overlay(fixed, rules, id("ocean"));
        BeeNaturalSpawns.overlay(uniform, rules, id("deep_ocean"));
        Biome.SpawnListEntry first = fixed.get(0), second = uniform.get(0);
        assertNotEquals(first, second); // SpawnerData compares the count provider, not just its range.
        assertEquals(2, LooseBeeSpawnHooks.selectedCount(4, first, rolls()));
        int[] draws = {0};
        assertEquals(2, LooseBeeSpawnHooks.selectedCount(4, second, new Random() {
            @Override public int nextInt(int bound) { assertEquals(1, bound); draws[0]++; return 0; }
        }));
        assertEquals(1, draws[0]);
        assertTrue(rules.pool(id("sky")).isEmpty());
        assertTrue(rules.pool(id("sky")).changesDefaults);
    }

    @Test public void blockAndFluidTagConditionsAreConjoinedBeforeAmbientAdmission() throws IOException {
        Path packs = scratch.newFolder("r74-location-tags").toPath();
        Path pack = packs.resolve("location");
        ResourceLocation coal = id("resourcefulbees:coal_bee"), ocean = id("deep_ocean");
        String predicate = "{\"block\":{\"blocks\":\"#smokepack:candidate\"},"
                + "\"fluid\":{\"fluids\":\"#smokepack:dry\"},\"position\":{\"y\":{\"min\":65,\"max\":null}},"
                + "\"smokey\":null,\"structures\":null}";
        pack(pack, "smokepack:location", spawn("spawns", coal.toString(), "\"minecraft:deep_ocean\"", "", "17", "1", predicate));
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        Map<ResourceLocation, Set<ResourceLocation>> blocks = Collections.singletonMap(id("smokepack:candidate"),
                Collections.singleton(id("minecraft:air")));
        Map<ResourceLocation, Set<ResourceLocation>> fluids = Collections.singletonMap(id("smokepack:dry"),
                Collections.singleton(id("minecraft:empty")));
        TestWorld world = new TestWorld(null, Biomes.DEEP_OCEAN, null, false);
        Map<ResourceLocation, LegacyDataPacks.Resource> resources = winners(packs);
        BeeSpawnRules good = BeeSpawnRules.prepare(resources, tags(biomes), biomes, bundled(), false, false,
                new BeeSpawnRules.LocationTags(blocks, fluids, Collections.emptyMap()));
        assertEquals(17, good.pool(ocean).rows.get(0).weight);
        assertTrue(good.position(coal).matches(world, HIGH, Biomes.DEEP_OCEAN));
        assertFalse(good.position(coal).matches(world, NEST.down(), Biomes.DEEP_OCEAN));
        assertFalse(good.position(coal).matches(world, HIGH.down(), Biomes.DEEP_OCEAN));
        Map<ResourceLocation, Set<ResourceLocation>> removed = Collections.singletonMap(id("smokepack:dry"), Collections.emptySet());
        BeeSpawnRules next = BeeSpawnRules.prepare(resources, tags(biomes), biomes, bundled(), false, false,
                new BeeSpawnRules.LocationTags(blocks, removed, Collections.emptyMap()));
        assertEquals(good.pool(ocean).rows, next.pool(ocean).rows);
        assertTrue(good.position(coal).matches(world, HIGH, Biomes.DEEP_OCEAN));
        assertFalse(next.position(coal).matches(world, HIGH, Biomes.DEEP_OCEAN));
    }

    @Test public void oneEntityPredicateAppliesAcrossRowsButNeverFiltersTheBiomePool() throws IOException {
        Path packs = scratch.newFolder("position-packs").toPath();
        Path pack = packs.resolve("locations");
        pack(pack, "smokepack:above", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:deep_ocean\"", "", "17", "1",
                "{\"position\":{\"x\":8,\"y\":{\"min\":80},\"z\":{\"min\":7.5,\"max\":8.5}},\"light\":{\"light\":{\"min\":3,\"max\":7}},\"dimension\":\"minecraft:overworld\",\"biomes\":[\"minecraft:plains\",\"minecraft:deep_ocean\"],\"can_see_sky\":false}"));
        // No predicate here must not erase the earlier entity predicate, even in the other biome.
        pack(pack, "smokepack:elsewhere", spawn("spawns", "resourcefulbees:coal_bee", "\"minecraft:plains\"", "", "17", "1", ""));
        // Replace the fixed dungeon row using the shipped shape: top-level y is not read by the donor's codec.
        pack(pack, "resourcefulbees:dungeon", spawn("spawns", "resourcefulbees:dungeon_bee", "\"minecraft:plains\"", "", "8", "1",
                "{\"y\":{\"max\":45},\"light\":{\"light\":{\"max\":7}}}"));
        BeeSpawnRules rules = fromPacks(packs, bundled());
        TestWorld plains = new TestWorld(null, Biomes.PLAINS, null, false);
        BeeSpawnPosition conditional = rules.position(id("resourcefulbees:coal_bee"));
        assertTrue(conditional.matches(plains, HIGH, Biomes.PLAINS));
        assertFalse(conditional.matches(plains, HIGH.down(), Biomes.PLAINS));
        assertFalse(conditional.matches(plains, HIGH.east(), Biomes.PLAINS));
        assertFalse(conditional.matches(plains, HIGH, Biomes.OCEAN));
        plains.light = 8;
        assertFalse(conditional.matches(plains, HIGH, Biomes.PLAINS));
        plains.light = 7;
        plains.sky = true;
        assertFalse(conditional.matches(plains, HIGH, Biomes.PLAINS));
        assertTrue(rules.position(id("resourcefulbees:dungeon_bee")).matches(plains, HIGH, Biomes.PLAINS));
        assertEquals(id("resourcefulbees:coal_bee"), rules.pool(id("deep_ocean")).choose(rolls(17, 16)));
    }

    @Test public void unprojectableLocationDeniesDefaultAndAddedRowsOfOnlyThatSpeciesAtCheckSpawn() throws Exception {
        Path work = scratch.newFolder("species-gate").toPath();
        Path packs = work.resolve("datapacks");
        Path pack = packs.resolve("location");
        ResourceLocation iron = id("resourcefulbees:iron_bee"), coal = id("resourcefulbees:coal_bee");
        ResourceLocation plains = id("plains"), ocean = id("deep_ocean");
        String whitelist = "\"minecraft:deep_ocean\"";
        pack(pack, "test:added_iron", spawn("spawns", iron.toString(), whitelist, "", "17", "1", ""));
        BeeSpawnRules before = fromPacks(packs, bundled());
        assertTrue(before.pool(plains).contains(iron));
        pack(pack, "test:added_iron", spawn("spawns", iron.toString(), whitelist, "", "17", "1", ANCIENT_CITY));
        BeeSpawnRules restricted = fromPacks(packs, bundled());
        assertEquals(before.pool(plains).rows, restricted.pool(plains).rows);
        assertEquals(before.pool(ocean).rows, restricted.pool(ocean).rows);
        assertEquals(iron, restricted.pool(ocean).choose(rolls(17, 16)));

        Field category = BeeNaturalSpawns.class.getDeclaredField("creatureType");
        category.setAccessible(true);
        Object previous = category.get(null);
        Field catalog = BeeContent.class.getDeclaredField("catalog");
        catalog.setAccessible(true);
        BundledDefaults previousCatalog = (BundledDefaults) catalog.get(null);
        try {
            category.set(null, TEST_CATEGORY);
            BeeContent.load(BundledDefaults.load());
            MinecraftServer owner = new UnstartedServer(work.toFile());
            TestWorld land = new TestWorld(owner, Biomes.PLAINS, null, false);
            TestWorld sea = new TestWorld(owner, Biomes.DEEP_OCEAN, null, false);
            BeeNaturalSpawns.publish(owner, before);
            assertEquals(Event.Result.ALLOW, check(land, HIGH, iron));
            assertEquals(Event.Result.ALLOW, check(sea, HIGH, iron));
            BeeNaturalSpawns.publish(owner, restricted);
            assertEquals(Event.Result.DENY, check(land, HIGH, iron));
            assertEquals(Event.Result.DENY, check(sea, HIGH, iron));
            assertEquals(Event.Result.ALLOW, check(land, HIGH, coal));
            BeeNaturalSpawns.publish(owner, before);
            assertEquals(Event.Result.ALLOW, check(land, HIGH, iron));
        } finally {
            BeeNaturalSpawns.clearWorldRules();
            category.set(null, previous);
            BeeContent.load(previousCatalog == null ? BundledDefaults.load() : previousCatalog);
        }
    }

    @Test public void theLastPresentPredicateWinsInRegistryFileOrderIncludingTheJsonSuffix() throws IOException {
        Path packs = scratch.newFolder("predicate-order").toPath();
        Path pack = packs.resolve("merge");
        ResourceLocation iron = id("resourcefulbees:iron_bee");
        String whitelist = "\"minecraft:deep_ocean\"";
        TestWorld world = new TestWorld(null, Biomes.PLAINS, null, false);
        pack(pack, "zz:fold-extra", spawn("spawns", iron.toString(), whitelist, "", "0", "1", HIGH_ONLY));
        assertTrue(fromPacks(packs, bundled()).position(iron).matches(world, HIGH, Biomes.PLAINS));
        // 26.3 registers fold-extra.json before fold.json, regardless of namespace or pack precedence.
        pack(pack, "aa:fold", spawn("spawns", iron.toString(), whitelist, "", "0", "1", ANCIENT_CITY));
        pack(pack, "test:fold0_absent", spawn("spawns", iron.toString(), whitelist, "", "0", "1", ""));
        pack(pack, "test:fold1_null", spawn("spawns", iron.toString(), whitelist, "", "0", "1", "null"));
        BeeSpawnRules denied = fromPacks(packs, bundled());
        assertFalse(denied.position(iron).matches(world, HIGH, Biomes.PLAINS));
        assertFalse(denied.position(iron).matches(world, NEST, Biomes.PLAINS));
        assertTrue(denied.pool(id("plains")).contains(iron));
        assertTrue(denied.pool(id("deep_ocean")).isEmpty());

        pack(pack, "test:fold2_supported", spawn("spawns", iron.toString(), whitelist, "", "0", "1", HIGH_ONLY));
        BeeSpawnRules permitted = fromPacks(packs, bundled());
        assertTrue(permitted.position(iron).matches(world, HIGH, Biomes.PLAINS));
        assertFalse(permitted.position(iron).matches(world, NEST, Biomes.PLAINS));
        assertFalse(denied.position(iron).matches(world, HIGH, Biomes.PLAINS)); // An older candidate stays immutable.
        pack(pack, "test:fold3_empty", spawn("spawns", iron.toString(), whitelist, "", "0", "1", "{}"));
        assertTrue(fromPacks(packs, bundled()).position(iron).matches(world, NEST, Biomes.PLAINS));
    }

    @Test public void rowGatesAndAnUnprojectableGroupCountDoNotDiscardTheSpeciesPredicate() throws IOException {
        Path packs = scratch.newFolder("predicate-without-row").toPath();
        Path pack = packs.resolve("merge");
        ResourceLocation iron = id("resourcefulbees:iron_bee");
        String deepOcean = "\"minecraft:deep_ocean\"";
        TestWorld world = new TestWorld(null, Biomes.PLAINS, null, false);
        for (String[] row : new String[][]{{"dev_spawns", "1", "17", ""}, {"spawns", CLAMPED_NORMAL, "17", ""},
                {"spawns", "1", "0", ""}, {"spawns", "1", "17", deepOcean}}) {
            pack(pack, "test:another_iron", spawn(row[0], iron.toString(), deepOcean, row[3], row[2], row[1], HIGH_ONLY));
            BeeSpawnRules projected = fromPacks(packs, bundled());
            assertTrue(projected.pool(id("deep_ocean")).isEmpty());
            assertTrue(projected.pool(id("plains")).contains(iron));
            assertTrue(projected.position(iron).matches(world, HIGH, Biomes.PLAINS));
            assertFalse(projected.position(iron).matches(world, NEST, Biomes.PLAINS));
        }
        pack(pack, "test:another_iron", spawn("spawns", iron.toString(), deepOcean, "", "17", CLAMPED_NORMAL,
                "{\"structures\":[false]}"));
        IOException error = assertThrows(IOException.class, () -> fromPacks(packs, bundled()));
        assertTrue(error.getMessage(), error.getMessage().contains("spawnPredicate.structures"));
    }

    @Test public void externalBeeUsesTheForgeHooksAndSeedsANestBelowItsAmbientHeightLimit() throws Exception {
        Path work = scratch.newFolder("external-registered-bee").toPath();
        Path mod = work.resolve("fixture-mod");
        write(mod.resolve("data/smokepack/resourcefulbees/bees/orchard/Third Party.json"),
                "{\"resourcefulbees:core/v1\":{\"flower\":\"minecraft:cobblestone\",\"maxTimeInHive\":1467},"
                        + "\"resourcefulbees:rendering/v1\":{\"texture\":\"ores/coal/coal_bee\",\"model\":\"resourcefulbees:ore\"}}");
        BundledDefaults fixture = BundledDefaults.loadStartup(work.resolve("config"), true, false, false, Collections.singletonList(mod));
        Path packs = work.resolve("datapacks");
        pack(packs.resolve("r73-wild-bees"), "smokepack:r73_orchard", spawn("spawns", ORCHARD.toString(),
                "[\"minecraft:deep_ocean\",\"minecraft:ocean\"]", "\"minecraft:ocean\"", "17", UNIFORM,
                "{\"position\":{\"y\":{\"min\":80}}}"));
        Field category = BeeNaturalSpawns.class.getDeclaredField("creatureType");
        category.setAccessible(true);
        Object previous = category.get(null);
        Field catalog = BeeContent.class.getDeclaredField("catalog");
        catalog.setAccessible(true);
        BundledDefaults previousCatalog = (BundledDefaults) catalog.get(null);
        int oldMax = WorldGenConfig.hiveMaxBees;
        try {
            WorldGenConfig.hiveMaxBees = 2;
            category.set(null, TEST_CATEGORY); // No FML registry event or game launch in JUnit.
            BeeContent.load(fixture);
            assertEquals(1467, BeeContent.definition(ORCHARD).hiveTime());
            Map<ResourceLocation, Class<? extends EntityLiving>> species = new HashMap<>();
            BeeContent.forEachType((id, discriminator, type) -> species.put(id, type));
            BeeSpawnRules rules = fromPacks(packs, species);
            MinecraftServer owner = new UnstartedServer(work.toFile());
            MinecraftServer next = new UnstartedServer(work.toFile());
            BeeNaturalSpawns.publish(owner, rules);
            if (TileEntity.getKey(TileResourcefulNest.class) == null) GameRegistry.registerTileEntity(TileResourcefulNest.class,
                    id("resourcefulbees:tiered_beehive"));
            TestWorld positive = new TestWorld(owner, Biomes.DEEP_OCEAN, new TileResourcefulNest(), false);
            TestWorld blacklisted = new TestWorld(owner, Biomes.OCEAN, new TileResourcefulNest(), false);
            TestWorld remote = new TestWorld(owner, Biomes.DEEP_OCEAN, null, true);
            TestWorld differentServer = new TestWorld(next, Biomes.DEEP_OCEAN, null, false);
            Biome.SpawnListEntry nonOwned = new Biome.SpawnListEntry(EntityPig.class, 1, 1, 1);
            List<Biome.SpawnListEntry> original = new ArrayList<>(Collections.singletonList(nonOwned));
            List<Biome.SpawnListEntry> positiveRows = potential(positive, TEST_CATEGORY, original);
            assertEquals(2, positiveRows.size());
            Biome.SpawnListEntry beeRow = positiveRows.get(1);
            assertSame(species.get(ORCHARD), beeRow.entityClass);
            assertSame(nonOwned, positiveRows.get(0));
            assertEquals(17, beeRow.itemWeight);
            assertEquals(2, beeRow.minGroupCount);
            assertEquals(4, beeRow.maxGroupCount);
            Biome.SpawnListEntry anotherQuery = potential(positive, TEST_CATEGORY, original).get(1);
            assertNotSame(beeRow, anotherQuery);
            assertEquals(beeRow, anotherQuery); // WorldServer's destination-biome List.contains check.
            beeRow.itemWeight = 77;
            assertEquals(17, potential(positive, TEST_CATEGORY, original).get(1).itemWeight);
            assertEquals(1, original.size());
            assertEquals(original, potential(positive, EnumCreatureType.CREATURE, original));
            assertFalse(potential(blacklisted, TEST_CATEGORY, original).contains(beeRow));
            assertEquals(original, potential(remote, TEST_CATEGORY, original));
            assertEquals(original, potential(differentServer, TEST_CATEGORY, original));
            assertFalse(Biomes.DEEP_OCEAN.getSpawnableList(TEST_CATEGORY).stream().anyMatch(row -> row.entityClass == beeRow.entityClass));
            assertNotNull(rules.nestHabitat(id("deep_ocean"), LegacyBeeBiomes.Region.OVERWORLD));
            assertTrue(rules.pool(id("ocean")).isEmpty());
            assertEquals(Event.Result.ALLOW, check(positive, HIGH));
            assertEquals(Event.Result.DENY, check(positive, NEST));
            assertEquals(Event.Result.DEFAULT, check(blacklisted, HIGH));

            // The same species denied as a live bee at NEST must be seeded through the real tile NBT path.
            NaturalBeeNests.seedOccupants(positive, NEST, rolls(2, 1, 17, 16, 1467, 321));
            NBTTagCompound saved = positive.nest.writeToNBT(new NBTTagCompound());
            NBTTagList bees = saved.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
            assertEquals("pack row must seed the fresh nest", 1, bees.tagCount());
            NBTTagCompound bee = bees.getCompoundTagAt(0);
            assertEquals(ORCHARD.toString(), bee.getCompoundTag("EntityData").getString("id"));
            assertFalse(bee.getCompoundTag("EntityData").getBoolean("HasNectar"));
            assertEquals(321, bee.getInteger("TicksInHive"));
            assertEquals(2934, bee.getInteger("MinOccupationTicks"));
            assertEquals(1, positive.dirtied);
            NaturalBeeNests.seedOccupants(blacklisted, NEST, rolls(2, 1));
            assertEquals(0, blacklisted.dirtied);

            BeeNaturalSpawns.publish(owner, fromPacks(work.resolve("missing-pack-root"), species));
            assertEquals(original, potential(positive, TEST_CATEGORY, original));
            BeeNaturalSpawns.clearWorldRules();
            assertEquals(original, potential(positive, TEST_CATEGORY, original));
            TileResourcefulNest reread = new TileResourcefulNest();
            reread.readFromNBT(saved);
            assertEquals(saved, reread.writeToNBT(new NBTTagCompound()));
        } finally {
            BeeNaturalSpawns.clearWorldRules();
            category.set(null, previous);
            WorldGenConfig.hiveMaxBees = oldMax;
            BeeContent.load(previousCatalog == null ? BundledDefaults.load() : previousCatalog);
        }
    }

    private static Event.Result check(TestWorld world, BlockPos pos) { return check(world, pos, ORCHARD); }

    private static Event.Result check(TestWorld world, BlockPos pos, ResourceLocation species) {
        EntityResourcefulBee bee = new EntityResourcefulBee(world, BeeContent.definition(species)) {
            @Override public boolean isNotColliding() { return true; }
        };
        bee.setPosition(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        LivingSpawnEvent.CheckSpawn event = new LivingSpawnEvent.CheckSpawn(bee, world,
                (float) bee.posX, (float) bee.posY, (float) bee.posZ, null);
        BeeNaturalSpawns.checkSpawn(event);
        return event.getResult();
    }

    private static List<Biome.SpawnListEntry> potential(TestWorld world, EnumCreatureType category, List<Biome.SpawnListEntry> initial) {
        WorldEvent.PotentialSpawns event = new WorldEvent.PotentialSpawns(world, category, NEST, initial);
        BeeNaturalSpawns.potentialSpawns(event);
        return event.getList();
    }

    private static ResourceLocation id(String name) { return new ResourceLocation(name); }

    private static Map<ResourceLocation, Class<? extends EntityLiving>> bundled() {
        Map<ResourceLocation, Class<? extends EntityLiving>> classes = new HashMap<>();
        BundledBeeTypes.register(true, true, (path, i, type) -> classes.put(id("resourcefulbees:" + path), type));
        return classes;
    }

    private static BeeSpawnRules fromPacks(Path packs, Map<ResourceLocation, Class<? extends EntityLiving>> types) throws IOException {
        Set<ResourceLocation> biomes = new HashSet<>(Biome.REGISTRY.getKeys());
        return BeeSpawnRules.prepare(winners(packs), tags(biomes), biomes, types, false, false);
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> tags(Set<ResourceLocation> biomes) {
        Map<ResourceLocation, Set<ResourceLocation>> tags = new HashMap<>();
        BeeSpawnRules.projectedTags(biomes).forEach((tag, members) -> tags.put(tag, new HashSet<>(members)));
        BeeSpawnRules.projectedTagReferences().forEach((tag, references) -> {
            Set<ResourceLocation> values = tags.computeIfAbsent(tag, key -> new HashSet<>());
            references.forEach(ref -> values.addAll(tags.get(ref)));
        });
        return tags;
    }

    private static Map<ResourceLocation, LegacyDataPacks.Resource> winners(Path packs) throws IOException {
        return LegacyDataPacks.load(Collections.emptyList(), packs, BeeSpawnRules.MODIFIERS).get(BeeSpawnRules.MODIFIERS);
    }

    private static String spawn(String kind, String type, String whitelist, String blacklist, String weight, String count, String predicate) {
        return "{\"type\":\"resourcefulbees:" + kind + "\",\"whitelist\":" + whitelist
                + (blacklist.isEmpty() ? "" : ",\"blacklist\":" + blacklist)
                + ",\"spawn\":{\"type\":\"" + type + "\",\"weight\":" + weight + ",\"count\":" + count + "}"
                + (predicate.isEmpty() ? "" : ",\"spawnPredicate\":" + predicate) + "}";
    }

    private static String path(String id) {
        ResourceLocation key = id(id);
        return "data/" + key.getResourceDomain() + "/" + BeeSpawnRules.MODIFIERS + "/" + key.getResourcePath() + ".json";
    }

    private static void pack(Path root, String id, String json) throws IOException {
        write(root.resolve("pack.mcmeta"), META);
        write(root.resolve(path(id)), json);
    }

    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void zip(ZipOutputStream out, String path, String text) throws IOException {
        out.putNextEntry(new ZipEntry(path));
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static Random rolls(int... pairs) {
        return new Random(0) {
            private int at;
            @Override public int nextInt(int bound) {
                assertTrue("unexpected nextInt(" + bound + ")", at < pairs.length);
                assertEquals("draw " + at / 2, pairs[at++], bound);
                return pairs[at++];
            }
            @Override protected int next(int bits) { throw new AssertionError("unexpected next(" + bits + ")"); }
        };
    }

    private static final class TestWorld extends World {
        private final MinecraftServer server;
        private final Biome biome;
        private final TileResourcefulNest nest;
        int dirtied, light = 7;
        boolean sky;

        TestWorld(MinecraftServer server, Biome biome, TileResourcefulNest nest, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "r73-unit"),
                    new WorldProviderSurface() { { hasSkyLight = true; } }, new Profiler(), remote);
            this.server = server;
            this.biome = biome;
            this.nest = nest;
            if (nest != null) { nest.setPos(NEST); nest.setWorld(this); }
        }

        @Override public MinecraftServer getMinecraftServer() { return server; }
        @Override public Biome getBiome(BlockPos pos) { return biome; }
        @Override public boolean canSeeSky(BlockPos pos) { return sky; }
        @Override public int getLight(BlockPos pos, boolean checkNeighbors) { return light; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return (NEST.down().equals(pos) || HIGH.down().equals(pos) ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }
        @Override public TileEntity getTileEntity(BlockPos pos) { return NEST.equals(pos) ? nest : null; }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { assertSame(nest, tile); dirtied++; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File directory) { super(directory, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null); }
        @Override public boolean init() { throw new AssertionError("JUnit must not launch the game"); }
        @Override public boolean canStructuresSpawn() { return false; }
        @Override public GameType getGameType() { return GameType.SURVIVAL; }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public boolean isHardcore() { return false; }
        @Override public int getOpPermissionLevel() { return 0; }
        @Override public boolean shouldBroadcastRconToOps() { return false; }
        @Override public boolean shouldBroadcastConsoleToOps() { return false; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean shouldUseNativeTransport() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public String shareToLAN(GameType type, boolean cheats) { throw new UnsupportedOperationException(); }
    }
}
