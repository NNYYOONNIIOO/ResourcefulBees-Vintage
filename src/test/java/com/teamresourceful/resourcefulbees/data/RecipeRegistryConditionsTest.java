package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public final class RecipeRegistryConditionsTest {
    private static final String TYPE = "resourcefulbees:honey_gen";
    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void registeredUsesTheDefaultItemRegistryAndRealLegacyProjections() throws Throwable { check("registeredValues"); }
    @Test public void registryConditionFieldsAndUnsupportedRegistriesFailClosed() throws Throwable { check("invalid"); }
    @Test public void tagEmptyUsesAnUnpublishedLayeredItemCandidateAndMasksTheBundledId() throws Throwable { check("itemCandidate"); }
    @Test public void tagEmptyUsesFluidTagMembershipBeforeTheMachineIngredientProjection() throws Throwable { check("fluidCandidate"); }

    @Test public void allEightReadersUseTheFullBlockAndEntityCandidate() throws Throwable { check("allReaders"); }
    @Test public void brewingUsesCandidatePotionLayersAndRetainsTheAcceptedGenerationOnFailure() throws Throwable {
        check("brewingCandidate");
    }

    private void check(String method) throws Throwable {
        // Bootstrap the actual mapped Forge/FFD registries without contaminating the rest of the suite.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> checks = isolated.loadClass(Checks.class.getName());
                checks.getMethod(method).invoke(checks.getConstructor(Path.class).newInstance(scratch.getRoot().toPath()));
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private final Path root;
        private int files;

        public Checks(Path root) throws ReflectiveOperationException {
            this.root = root;
            Bootstrap.register();
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            remapper("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            remapper("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            remapper("methodNameMaps", ImmutableMap.of());
        }

        public void registeredValues() {
            assertTrue(selected(registered(null, "charcoal")));
            assertTrue(selected(registered(":item", ":charcoal")));
            assertTrue(selected("{\"type\":\"neoforge:registered\",\"registry\":null,\"value\":\"charcoal\"}"));
            assertTrue(selected(registered("item", "minecraft:air")));
            assertFalse(selected(registered(null, "r80:no_such_item")));
            assertFalse(selected(registered(null, "minecraft:cactus_flower")));
            assertFalse(selected(registered("minecraft:block", "r80:no_such_block")));
            assertFalse(selected(registered("minecraft:fluid", "r80:water")));
            assertFalse(selected(registered("minecraft:entity_type", "r80:no_such_entity")));
            assertTrue(selected(registered("minecraft:block", "minecraft:poppy")));
            assertTrue(selected(registered("minecraft:fluid", "minecraft:empty")));
            assertTrue(selected(registered("minecraft:fluid", "minecraft:flowing_water")));
            assertFalse(selected(registered("minecraft:entity_type", "minecraft:bee")));
            assertFalse(selected(registered("minecraft:block", "minecraft:sculk_catalyst")));
            assertFalse(selected(registered(null, "minecraft:sculk_catalyst")));

            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(FFDEntities.BEE_ID));
            ForgeRegistries.BLOCKS.register(FFDBlocks.SCULK_CATALYST);
            assertTrue(selected(registered("minecraft:entity_type", "minecraft:bee")));
            assertTrue(selected(registered("minecraft:block", "minecraft:sculk_catalyst")));
            assertFalse(selected(registered(null, "minecraft:sculk_catalyst"))); // a block alone is not an item
            ForgeRegistries.ITEMS.register(FFDItems.SCULK_CATALYST);
            assertTrue(selected(registered(null, "minecraft:sculk_catalyst")));
        }

        public void invalid() {
            reject(registered("r80:item", "minecraft:stone"), "Unsupported registry r80:item");
            reject(tagEmpty("minecraft:worldgen/biome", "r80:probe"), "Unsupported registry minecraft:worldgen/biome");
            reject(tagEmpty(null, "r80:probe"), "No candidate tags for registry minecraft:item");
            reject(registered("minecraft:ITEM", "minecraft:stone"), "Invalid modern ID");
            reject(registered(null, "minecraft:STONE"), "Invalid modern ID");
            reject(registered(null, "..:stone"), "Invalid modern ID");
            reject(tagEmpty(null, "#r80:probe"), "Invalid modern ID");
            reject("{\"type\":\"neoforge:registered\",\"value\":12}", "string for value");
            reject("{\"type\":\"neoforge:tag_empty\"}", "string for tag");
            reject("{\"type\":\"neoforge:registered\",\"registry\":[],\"value\":\"stone\"}", "string for registry");
        }

        public void itemCandidate() throws IOException {
            recipeRegistries();
            ResourceLocation child = id("r80:child"), probe = id("r80:probe");
            ResourceLocation bundled = id("resourcefulbees:honeygen/rbee_honey"), replacement = id("r80:empty_item");
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> itemLayers = new LinkedHashMap<>();
            LegacyDataPacks.Resource lower = file("{\"values\":[\"minecraft:charcoal\"]}");
            itemLayers.put(child, Collections.singletonList(lower));
            itemLayers.put(probe, Collections.singletonList(file("{\"values\":[\"#r80:child\"]}")));
            RecipeItemTags filled = RecipeItemTags.prepare(itemLayers);
            prepare(Collections.emptyMap(), Collections.emptyMap(), filled).publish();
            assertTrue("bundled control", HoneyGeneratorRecipes.current().ids().contains(bundled));

            String empty = tagEmpty(null, "r80:probe");
            Map<ResourceLocation, LegacyDataPacks.Resource> recipes = new LinkedHashMap<>();
            recipes.put(bundled, file(recipe(not(empty))));
            recipes.put(replacement, file(recipe(empty)));
            prepare(recipes, Collections.emptyMap(), filled).publish();
            HoneyGeneratorRecipes.Prepared previous = HoneyGeneratorRecipes.current();
            assertTrue(previous.ids().contains(bundled));
            assertFalse(previous.ids().contains(replacement));

            itemLayers.put(child, Arrays.asList(lower, file("{\"replace\":true,\"values\":[]}")));
            RecipeItemTags cleared = RecipeItemTags.prepare(itemLayers);
            assertTrue(cleared.contains(probe));
            MachineRecipeRuntime.Snapshot candidate = prepare(recipes, Collections.emptyMap(), cleared);
            assertSame(previous, HoneyGeneratorRecipes.current());
            assertTrue(RecipeItemTags.matchesActive(probe, LegacyItemIds.requireItem(id("charcoal"))));

            ResourceLocation broken = id("r80:unsupported_registry");
            recipes.put(broken, file(recipe("{\"type\":\"neoforge:never\"}," + tagEmpty("r80:custom", "r80:probe"))));
            IOException failure = assertThrows(IOException.class, () -> prepare(recipes, Collections.emptyMap(), cleared).publish());
            assertTrue(failure.getMessage(), failure.getMessage().contains("data/r80/recipe/" + broken.getResourcePath() + ".json"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("Unsupported registry r80:custom"));
            assertSame(previous, HoneyGeneratorRecipes.current());
            assertTrue(RecipeItemTags.matchesActive(probe, LegacyItemIds.requireItem(id("charcoal"))));

            recipes.remove(broken);
            candidate.publish();
            assertFalse("disabled winner still shadows the bundled recipe", HoneyGeneratorRecipes.current().ids().contains(bundled));
            assertTrue(HoneyGeneratorRecipes.current().ids().contains(replacement));
            assertFalse(RecipeItemTags.matchesActive(probe, LegacyItemIds.requireItem(id("charcoal"))));
        }

        public void fluidCandidate() throws IOException {
            recipeRegistries();
            ResourceLocation probe = id("r80:probe"), marker = id("r80:fluid_marker");
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> fluids = new LinkedHashMap<>();
            fluids.put(id("r80:nested"), Collections.singletonList(file("{\"values\":[\"minecraft:water\"]}")));
            fluids.put(probe, Arrays.asList(file("{\"values\":[\"#r80:nested\"]}"),
                    file("{\"values\":[],\"remove\":[\"minecraft:water\"]}")));
            fluids.put(id("r80:literal_empty"), Collections.singletonList(file("{\"values\":[\"minecraft:empty\"]}")));
            // The recipe ingredient view keeps the nested water; it cannot be used for NeoForge conditions.
            assertFalse(MachineRecipeRuntime.prepareFluidTagIds(fluids).get(probe).isEmpty());
            String guard = tagEmpty("fluid", "r80:probe") + "," + not(tagEmpty("fluid", "r80:literal_empty"))
                    + "," + tagEmpty("minecraft:fluid", "r80:absent");
            Map<ResourceLocation, LegacyDataPacks.Resource> recipes = Collections.singletonMap(marker, file(recipe(guard)));
            prepare(recipes, fluids, RecipeItemTags.none()).publish();
            assertTrue(HoneyGeneratorRecipes.current().ids().contains(marker));
        }

        public void allReaders() throws IOException {
            recipeRegistries();
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(FFDEntities.BEE_ID));
            // Register native hive outputs when the native bee is present in this isolated fixture.
            ForgeRegistries.ITEMS.register(FFDItems.HONEYCOMB);
            ForgeRegistries.ITEMS.register(FFDItems.HONEYCOMB_BLOCK);
            ResourceLocation probe = id("r80:probe"), marker = id("r80:block_entity_marker");
            LegacyBeeIngredients.PreparedBlockTags blocks = LegacyBeeIngredients.prepareBlockTags(Collections.singletonMap(probe,
                    Collections.singletonList(file("{\"values\":[\"minecraft:air\"]}"))));
            assertTrue("air is filtered out of the pollination view", blocks.flowers.get(probe).isEmpty());
            Map<ResourceLocation, Set<ResourceLocation>> entities = RecipeEntityTags.prepare(Collections.singletonMap(probe,
                    Collections.singletonList(file("{\"values\":[\"minecraft:bee\"]}"))));

            Map<ResourceLocation, LegacyDataPacks.Resource> recipes = new LinkedHashMap<>();
            String noBlocks = tagEmpty("block", "r80:probe");
            String noEntities = tagEmpty("entity_type", "r80:probe");
            recipes.put(marker, file(recipe(not(noBlocks) + "," + not(noEntities) + "," + tagEmpty(null, "r80:probe"))));
            // Type routing must still work when a false condition deliberately hides a malformed recipe body.
            for (String type : Arrays.asList("solidification", "honey_gen", "breeder", "flow_hive", "centrifuge", "hive", "mutation", "potion_ingredient_brewing")) {
                recipes.put(id("r80:" + type), file(wrap(noBlocks,
                        "{\"type\":\"resourcefulbees:" + type + "\"}")));
            }
            MachineRecipeRuntime.prepareWithFluidTagIds(recipes, MachineRecipeRuntime.prepareFluidTagIds(Collections.emptyMap()),
                    RecipeItemTags.none(), entities, blocks, MachineRecipeRuntime.prepareSpawnFluidTagIds(Collections.emptyMap()),
                    LegacyRecipeOrder.FILE_ORDER).publish();
            assertTrue(HoneyGeneratorRecipes.current().ids().contains(marker));
        }

        public void brewingCandidate() throws IOException {
            recipeRegistries();
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BOTTLE);
            MachineRecipeRuntime.initialize();
            BrewingRecipeRuntime.Snapshot defaults = BrewingRecipeRuntime.server();
            ItemStack honey = new ItemStack(FFDItems.HONEY_BOTTLE), stick = new ItemStack(Items.STICK);
            assertTrue(defaults.view().admits(honey));
            assertFalse(defaults.view().admits(stick));
            assertSame(defaults.view(), BeeTraitRuntime.clientBrewing());

            ResourceLocation tag = id("rbtest:stand_input");
            ResourceLocation custom = id("rbtest:another_directory/test_brew");
            ResourceLocation stock = id("resourcefulbees:brewing/calming_potion");
            Map<ResourceLocation, LegacyDataPacks.Resource> winners = new LinkedHashMap<>();
            // A higher file of another serializer masks the original ID, not just the brewing body.
            winners.put(stock, file("{\"type\":\"minecraft:crafting_shapeless\"}"));
            String test = "{\"type\":\"resourcefulbees:potion_ingredient_brewing\","
                    + "\"input\":{\"potions\":\"#rbtest:stand_input\"},\"reagent\":\"minecraft:stick\",\"output\":\"%s\"}";
            winners.put(custom, file(String.format(test, "minecraft:strength")));
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> potionLayers = Collections.singletonMap(tag, Arrays.asList(
                    file("{\"values\":[\"minecraft:awkward\"]}"),
                    file("{\"replace\":true,\"values\":[\"minecraft:swiftness\"]}")));
            MachineRecipeRuntime.Snapshot candidate = prepareBrewing(winners, potionLayers);
            assertSame("preparation cannot publish anything", defaults, BrewingRecipeRuntime.server());
            candidate.publish();
            BrewingRecipeRuntime.Snapshot accepted = BrewingRecipeRuntime.server();
            ItemStack swift = PotionUtils.addPotionToItemStack(new ItemStack(Items.POTIONITEM), PotionTypes.SWIFTNESS);
            ItemStack awkward = PotionUtils.addPotionToItemStack(new ItemStack(Items.POTIONITEM), PotionTypes.AWKWARD);
            assertNull(accepted.lookup(awkward, stick, null));
            BrewingRecipeRuntime.Match match = accepted.lookup(swift, stick, null);
            assertNotNull(match);
            assertEquals(custom, match.id);
            assertSame(PotionTypes.STRENGTH, PotionUtils.getPotionFromItem(match.output));
            assertFalse(accepted.view().admits(honey));
            assertSame("integrated client without a packet sees only the defaults", defaults.view(), BeeTraitRuntime.clientBrewing());

            winners.put(custom, file(String.format(test, "rbtest:no_such_potion")));
            IOException invalid = assertThrows(IOException.class, () -> prepareBrewing(winners, potionLayers));
            assertTrue(invalid.getMessage(), invalid.getMessage().contains("another_directory/test_brew"));
            assertSame(accepted, BrewingRecipeRuntime.server());
            assertNotNull(accepted.lookup(swift, stick, null));
            MachineRecipeRuntime.reset();
            assertSame(defaults, BrewingRecipeRuntime.server());
        }

        private static MachineRecipeRuntime.Snapshot prepareBrewing(Map<ResourceLocation, LegacyDataPacks.Resource> winners,
                Map<ResourceLocation, List<LegacyDataPacks.Resource>> potionLayers) throws IOException {
            return MachineRecipeRuntime.prepareWithConditions(winners,
                    MachineRecipeRuntime.prepareFluidTagIds(Collections.emptyMap()), RecipeItemTags.prepare(Collections.emptyMap()),
                    Collections.emptyMap(), potionLayers, LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags());
        }

        private static void recipeRegistries() throws IOException {
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEY_BLOCK);
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }

        private static MachineRecipeRuntime.Snapshot prepare(Map<ResourceLocation, LegacyDataPacks.Resource> recipes,
                Map<ResourceLocation, List<LegacyDataPacks.Resource>> fluids, RecipeItemTags items) throws IOException {
            return MachineRecipeRuntime.prepare(recipes, fluids, items, Collections.emptyMap(), LegacyRecipeOrder.FILE_ORDER);
        }

        private LegacyDataPacks.Resource file(String json) throws IOException {
            String name = "r80-" + files++ + ".json";
            Files.write(root.resolve(name), json.getBytes(UTF_8));
            return LegacyDataPacks.readConfigFile(root, name);
        }

        private static void remapper(String name, Object mapping) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, mapping);
        }
    }

    private static ResourceLocation id(String value) { return BeeTraits.modernId(value); }

    private static String registered(String registry, String value) { return leaf("registered", registry, "value", value); }

    private static String tagEmpty(String registry, String tag) { return leaf("tag_empty", registry, "tag", tag); }

    private static String leaf(String type, String registry, String field, String value) {
        return "{\"type\":\"neoforge:" + type + "\",\"" + field + "\":\"" + value + "\""
                + (registry == null ? "" : ",\"registry\":\"" + registry + "\"") + "}";
    }

    private static String not(String condition) { return "{\"type\":\"neoforge:not\",\"value\":" + condition + "}"; }

    private static String recipe(String conditions) {
        return wrap(conditions, "{\"type\":\"" + TYPE + "\",\"honey\":\"minecraft:water\"}");
    }

    private static String wrap(String conditions, String body) {
        return "{\"neoforge:conditions\":[" + conditions + "],\"neoforge:value\":" + body + "}";
    }

    private static boolean selected(String conditions) {
        JsonObject json = new JsonParser().parse(recipe(conditions)).getAsJsonObject();
        return LegacyRecipeConditions.select(json, TYPE) != null;
    }

    private static void reject(String condition, String message) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> selected(condition));
        assertTrue(error.getMessage(), error.getMessage().contains(message));
    }
}
