package com.teamresourceful.resourcefulbees.generator;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class HoneyGeneratorRecipesTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void register() throws Throwable {
        forge = new URLClassLoader(((URLClassLoader) HoneyGeneratorRecipesTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void startupKeepsUpstreamIdsEnergyAndDrain() throws Throwable { run("startup"); }
    @Test public void freshCandidatesReplaceAndRemovePackFuelsWithoutTouchingLive() throws Throwable { run("reload"); }
    @Test public void tagsAndCompoundIngredientsResolveWithRecipeOrder() throws Throwable { run("tags"); }
    @Test public void invalidCandidateDoesNotReplaceLastGoodFuels() throws Throwable { run("rollback"); }
    @Test public void holderSetUnionDistinguishesEmptyTagsFromInvalidInputs() throws Throwable { run("holderUnionBounds"); }
    @Test public void emptyPartialComponentsResolveTheirFluidHolders() throws Throwable { run("partialComponents"); }
    @Test public void unsupportedComponentFuelsLeaveThePublishedSnapshotIntact() throws Throwable { run("componentBounds"); }

    private static void run(String method) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(forge);
        try {
            checks.getMethod(method).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation HONEY = key("rbee_honey");
        private static final ResourceLocation RAINBOW = key("rainbow_honey");
        private static final ResourceLocation STAR = key("starry_honey");
        private static final ResourceLocation CATNIP = key("catnip_honey");
        private static final ResourceLocation PACK = new ResourceLocation("garden", "power/alternate");

        public static void register() throws IOException {
            Bootstrap.register();
            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        }

        public static void startup() throws IOException {
            HoneyGeneratorRecipes.load();
            assertEquals(Arrays.asList(CATNIP, RAINBOW, HONEY, STAR), new ArrayList<>(HoneyGeneratorRecipes.current().ids()));
            assertFuel(HONEY, honey("honey"), 125, 5);
            assertFuel(RAINBOW, honey("rainbow_honey"), 125, 5);
            assertFuel(STAR, honey("starry_honey"), 1500, 20);
            assertFuel(CATNIP, honey("catnip_honey"), 100, 1);
            assertNull(HoneyGeneratorRecipes.find(FluidRegistry.WATER));
        }

        public static void reload() throws IOException {
            HoneyGeneratorRecipes.load();
            HoneyGeneratorRecipes.Prepared startup = HoneyGeneratorRecipes.current();
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            JsonObject override = fuel("\"resourcefulbees:honey_fluid_flowing\"", ",\"energyFillRate\":600,\"honeyDrainRate\":0");
            pack.put(HONEY, override);
            pack.put(PACK, fuel("\"minecraft:water\"", ",\"energyFillRate\":0"));
            pack.put(STAR, json("{\"type\":\"resourcefulbees:solidification\"}"));
            HoneyGeneratorRecipes.Prepared next = HoneyGeneratorRecipes.prepare(pack);
            assertSame(startup, HoneyGeneratorRecipes.current());
            assertFuel(HONEY, honey("honey"), 125, 5);
            assertFuel(STAR, honey("starry_honey"), 1500, 20);
            assertNull(HoneyGeneratorRecipes.find(FluidRegistry.WATER));
            assertTrue(next.ids().contains(PACK));
            assertFalse(next.ids().contains(STAR));
            override.addProperty("energyFillRate", 900);
            pack.clear();
            HoneyGeneratorRecipes.publish(next);
            assertSame(next, HoneyGeneratorRecipes.current());
            assertFuel(HONEY, honey("honey"), 600, 0);
            assertFuel(PACK, FluidRegistry.WATER, 0, 5);
            assertNull(HoneyGeneratorRecipes.find(honey("starry_honey")));

            HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(pack));
            assertNull(HoneyGeneratorRecipes.find(FluidRegistry.WATER));
            assertFuel(HONEY, honey("honey"), 125, 5);
            assertFuel(STAR, honey("starry_honey"), 1500, 20);
        }

        public static void tags() throws IOException {
            ResourceLocation tag = new ResourceLocation("c", "honey");
            ResourceLocation competing = new ResourceLocation("other", "zzz");
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(competing, fuel("\"minecraft:water\"", ",\"energyFillRate\":1000"));
            pack.put(PACK, fuel("{\"neoforge:ingredient_type\":\"neoforge:compound\",\"ingredients\":["
                    + "\"#c:honey\",[\"minecraft:lava\"]]}", ",\"honeyDrainRate\":17"));
            List<Fluid> members = new ArrayList<>(Collections.singletonList(FluidRegistry.WATER));
            Map<ResourceLocation, List<Fluid>> tags = Collections.singletonMap(tag, members);
            HoneyGeneratorRecipes.Prepared next = HoneyGeneratorRecipes.prepare(pack, tags);
            members.clear();
            HoneyGeneratorRecipes.publish(next);
            assertFuel(PACK, FluidRegistry.WATER, 125, 17);
            assertFuel(PACK, FluidRegistry.LAVA, 125, 17);
            assertFuel(CATNIP, honey("catnip_honey"), 100, 1); // The tag did not inherit registered honeys.

            HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(pack, tags));
            assertFuel(competing, FluidRegistry.WATER, 1000, 5);
            assertFuel(PACK, FluidRegistry.LAVA, 125, 17);
        }

        public static void rollback() throws IOException {
            HoneyGeneratorRecipes.Prepared prior = HoneyGeneratorRecipes.prepare(
                    Collections.singletonMap(PACK, fuel("\"minecraft:water\"", ",\"energyFillRate\":1350,\"honeyDrainRate\":12")));
            HoneyGeneratorRecipes.publish(prior);
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(HONEY, fuel("\"resourcefulbees:honey_fluid_source\"", ",\"energyFillRate\":130"));
            for (JsonObject bad : Arrays.asList(
                    fuel("\"minecraft:water\"", ",\"energyFillRate\":-1"),
                    fuel("\"minecraft:water\"", ",\"honeyDrainRate\":-1"),
                    fuel("\"minecraft:water\"", ",\"honeyDrainRate\":\"10\""),
                    fuel("\"#garden:absent\"", ""),
                    fuel("\"garden:water\"", ""),
                    fuel("{\"neoforge:ingredient_type\":\"neoforge:components\",\"fluids\":\"minecraft:water\"}", ""))) {
                pack.put(PACK, bad);
                IOException failure = assertThrows(IOException.class, () -> HoneyGeneratorRecipes.prepare(pack));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/garden/recipe/power/alternate.json"));
                assertSame(prior, HoneyGeneratorRecipes.current());
                assertFuel(PACK, FluidRegistry.WATER, 1350, 12);
                assertFuel(HONEY, honey("honey"), 125, 5);
            }
        }

        public static void holderUnionBounds() throws IOException {
            ResourceLocation recipe = new ResourceLocation("r67", "honeygen/aaa_holder_union");
            ResourceLocation seasonal = new ResourceLocation("r67", "seasonal_fuels");
            Map<ResourceLocation, List<Fluid>> tags = Collections.singletonMap(seasonal, Collections.emptyList());
            String union = "{\"type\":\"neoforge:or\",\"values\":";
            HoneyGeneratorRecipes.Prepared empty = HoneyGeneratorRecipes.prepare(Collections.singletonMap(recipe,
                    fuel(union + "[[],\"#r67:seasonal_fuels\"]}", ",\"energyFillRate\":340,\"honeyDrainRate\":7")), tags);
            assertTrue(empty.ids().contains(recipe));
            HoneyGeneratorRecipes.publish(empty);
            assertFuel(HONEY, honey("honey"), 125, 5);
            assertNull(HoneyGeneratorRecipes.find(FluidRegistry.WATER));

            for (String values : Arrays.asList("[]", "[[]]", "{}", "[\"#r67:missing\"]",
                    "[{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[\"minecraft:water\"]}]")) {
                IOException failure = assertThrows(IOException.class, () -> HoneyGeneratorRecipes.prepare(
                        Collections.singletonMap(recipe, fuel(union + values + "}", "")), tags));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/r67/recipe/honeygen/aaa_holder_union.json"));
                assertSame(empty, HoneyGeneratorRecipes.current());
            }
        }

        public static void partialComponents() throws IOException {
            ResourceLocation direct = new ResourceLocation("r69", "honeygen/aaa_direct");
            ResourceLocation list = new ResourceLocation("r69", "honeygen/aaa_list");
            ResourceLocation emptyList = new ResourceLocation("r69", "honeygen/aaa_empty_list");
            ResourceLocation emptyTag = new ResourceLocation("r69", "honeygen/aaa_empty_tag");
            ResourceLocation tag = new ResourceLocation("r69", "seasonal_fuels");
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(direct, componentFuel("\"resourcefulbees:honey_fluid_source\"", ",\"components\":{}"));
            pack.put(list, componentFuel("[\"resourcefulbees:rainbow_honey_fluid_source\",\"resourcefulbees:catnip_honey_fluid_source\"]",
                    ",\"components\":{},\"strict\":false"));
            pack.put(emptyList, componentFuel("[]", ",\"components\":{}"));
            pack.put(emptyTag, componentFuel("\"#r69:seasonal_fuels\"", ",\"components\":{}"));
            HoneyGeneratorRecipes.Prepared next = HoneyGeneratorRecipes.prepare(pack,
                    Collections.singletonMap(tag, Collections.emptyList()));
            HoneyGeneratorRecipes.publish(next);
            assertFuel(direct, honey("honey"), 125, 5);
            assertFuel(list, honey("rainbow_honey"), 125, 5);
            assertFuel(list, honey("catnip_honey"), 125, 5);
            assertFuel(STAR, honey("starry_honey"), 1500, 20);
            assertNull(HoneyGeneratorRecipes.find(FluidRegistry.WATER));
            assertTrue(next.ids().containsAll(Arrays.asList(emptyList, emptyTag)));
            assertFalse(next.displays().stream().anyMatch(row -> row.id.equals(emptyList) || row.id.equals(emptyTag)));
        }

        public static void componentBounds() throws IOException {
            HoneyGeneratorRecipes.Prepared prior = HoneyGeneratorRecipes.prepare(Collections.singletonMap(HONEY,
                    fuel("\"resourcefulbees:honey_fluid_source\"", ",\"energyFillRate\":761")));
            HoneyGeneratorRecipes.publish(prior);
            for (JsonObject bad : Arrays.asList(
                    componentFuel("\"minecraft:water\"", ""),
                    componentFuel("\"minecraft:water\"", ",\"components\":[]"),
                    componentFuel("\"minecraft:water\"", ",\"components\":{\"minecraft:custom_data\":{}}"),
                    componentFuel("\"minecraft:water\"", ",\"components\":{},\"strict\":true"),
                    componentFuel("\"minecraft:water\"", ",\"components\":{},\"strict\":\"false\""),
                    componentFuel("\"#r69:missing\"", ",\"components\":{}"),
                    componentFuel("{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":\"minecraft:water\","
                            + "\"subtracted\":\"minecraft:lava\"}", ",\"components\":{}"))) {
                IOException failure = assertThrows(IOException.class, () -> HoneyGeneratorRecipes.prepare(
                        Collections.singletonMap(PACK, bad)));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/garden/recipe/power/alternate.json"));
                assertSame(prior, HoneyGeneratorRecipes.current());
            }
            assertFuel(HONEY, honey("honey"), 761, 5);
        }

        private static JsonObject componentFuel(String fluids, String fields) {
            return fuel("{\"neoforge:ingredient_type\":\"neoforge:components\",\"fluids\":" + fluids + fields + "}", "");
        }

        private static void assertFuel(ResourceLocation id, Fluid fluid, int energy, int drain) {
            HoneyGeneratorRecipes.Fuel fuel = HoneyGeneratorRecipes.find(fluid);
            assertNotNull(id.toString(), fuel);
            assertEquals(id, fuel.id);
            assertEquals(energy, fuel.energy);
            assertEquals(drain, fuel.drain);
        }

        private static Fluid honey(String stem) {
            Fluid fluid = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", stem + "_fluid_source"));
            assertNotNull(stem, fluid);
            return fluid;
        }

        private static ResourceLocation key(String name) { return new ResourceLocation("resourcefulbees", "honeygen/" + name); }
        private static JsonObject json(String value) { return new JsonParser().parse(value).getAsJsonObject(); }
        private static JsonObject fuel(String ingredient, String rates) {
            return json("{\"type\":\"resourcefulbees:honey_gen\",\"honey\":" + ingredient + rates + "}");
        }
    }
}
