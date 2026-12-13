package com.teamresourceful.resourcefulbees.flowhive;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class FlowHiveRecipesTest {
    private static final ResourceLocation HONEY = id("resourcefulbees:flowhive/honey");
    private static final ResourceLocation COAL_BEE = id("resourcefulbees:coal_bee");
    private static final ResourceLocation PACK_BEE = new ResourceLocation("x", "test_bee");
    private static final ResourceLocation PACK_RECIPE = id("orchard:production/deep/amber");
    private static final String CUSTOM_DATA = "minecraft:custom_data";

    @BeforeClass
    public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void bundledOutputsAndRestorationUseRealRegisteredHoneyFluids() throws Throwable {
        runIsolated("checkBundledOutputs");
    }

    @Test
    public void customDataReachesBothBeeOutputsAndKeepsBatchesSeparateAfterReload() throws Throwable {
        runIsolated("checkTaggedProduction");
    }

    private void runIsolated(String check) throws Throwable {
        // Keep fixture registry entries out of the other Forge JUnit tests.
        URLClassLoader testLoader = (URLClassLoader) getClass().getClassLoader();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(testLoader.getURLs(), null)) {
            thread.setContextClassLoader(isolated);
            isolated.loadClass(getClass().getName()).getMethod(check).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static void checkBundledOutputs() throws Exception {
        Bootstrap.register();
        FlowHiveRecipes.load();
        assertEquals(4, FlowHiveRecipes.all().size());
        assertNull(FlowHiveRecipes.output(id("resourcefulbees:kitten_bee")));

        HoneyContent.load(BundledDefaults.load(true, true));
        HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        FlowHiveRecipes.load();
        assertBundled("honey", COAL_BEE, 250);
        assertBundled("catnip_honey", id("resourcefulbees:kitten_bee"), 50);
        assertBundled("rainbow_honey", id("resourcefulbees:rgbee_bee"), 250);
        assertBundled("starry_honey", id("resourcefulbees:starry_bee"), 25);
        assertNull(FlowHiveRecipes.output(id("resourcefulbees:not_a_member")));

        List<FlowHiveRecipes.Recipe> before = FlowHiveRecipes.all();
        FlowHiveRecipes.Snapshot override = FlowHiveRecipes.prepare(Collections.singletonMap(HONEY,
                flow("\"resourcefulbees:coal_bee\"", "{\"id\":\"water\",\"amount\":64}")));
        assertSame(before, FlowHiveRecipes.all());
        assertBundled("honey", COAL_BEE, 250);
        FlowHiveRecipes.publish(override);
        assertStack(COAL_BEE, FluidRegistry.WATER, 64);
        assertEquals(4, FlowHiveRecipes.all().size());
        assertNull(FlowHiveRecipes.output(id("resourcefulbees:oreo_bee")));

        FlowHiveRecipes.publish(FlowHiveRecipes.prepare(Collections.singletonMap(HONEY, otherRecipe())));
        assertEquals(3, FlowHiveRecipes.all().size());
        assertNull(FlowHiveRecipes.output(COAL_BEE));

        FlowHiveRecipes.publish(FlowHiveRecipes.prepare(Collections.emptyMap()));
        assertEquals(4, FlowHiveRecipes.all().size());
        assertBundled("honey", COAL_BEE, 250);
        assertBundled("honey", id("resourcefulbees:oreo_bee"), 250);
    }

    public static void checkTaggedProduction() throws Exception {
        Bootstrap.register();
        BundledDefaults defaults = BundledDefaults.load(false, false);
        HoneyContent.load(defaults);
        HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        BeeContent.load(defaults);
        BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
        ResourceLocation nativeId = FFDEntities.BEE_ID;
        ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(nativeId));
        GameRegistry.registerTileEntity(TileFlowHive.class, id("resourcefulbees:flow_hive"));

        World world = new FixtureWorld();
        EntityBee nativeBee = (EntityBee) EntityList.createEntityByIDFromName(nativeId, world);
        EntityResourcefulBee coalBee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(COAL_BEE, world);
        assertEquals(nativeId, EntityList.getKey(nativeBee));
        assertEquals(COAL_BEE, EntityList.getKey(coalBee));
        // Call the native delivery callback target directly; no occupant clock or world tick here.
        Method deliverNative = TileFlowHive.class.getDeclaredMethod("fillFromBee", EntityBee.class);
        deliverNative.setAccessible(true);
        Fluid honey = HoneyContent.fromUpstream(id("resourcefulbees:honey_fluid_source"));
        assertNotNull(honey);

        FlowHiveRecipes.Snapshot bundled = FlowHiveRecipes.prepare(Collections.emptyMap());
        FlowHiveRecipes.publish(bundled);
        JsonObject raw = batch("amber", 375);
        FlowHiveRecipes.Snapshot amber = FlowHiveRecipes.prepare(Collections.singletonMap(HONEY, raw));
        assertStack(nativeId, honey, 250);
        assertNull(FlowHiveRecipes.output(nativeId).tag);
        raw.getAsJsonObject("fluid").remove("components");
        FlowHiveRecipes.publish(amber);
        FluidStack first = FlowHiveRecipes.output(nativeId);
        assertBatch(first, honey, 375, "amber");
        first.tag.getCompoundTag(CUSTOM_DATA).setString("batch", "mutated");
        first.amount = 1;
        assertBatch(recipe(HONEY).outputStack(), honey, 375, "amber");

        TileFlowHive hive = new TileFlowHive();
        deliverNative.invoke(hive, nativeBee);
        assertBatch(hive.tank().drain(Integer.MAX_VALUE, false), honey, 375, "amber");
        hive.deliverNectar(coalBee);
        assertBatch(hive.tank().drain(Integer.MAX_VALUE, false), honey, 750, "amber");
        assertNull(hive.tank().drain(new FluidStack(honey, 1), false));

        TileFlowHive restored = new TileFlowHive();
        restored.readFromNBT(hive.writeToNBT(new NBTTagCompound()));
        assertBatch(restored.tank().drain(Integer.MAX_VALUE, false), honey, 750, "amber");
        Map<ResourceLocation, JsonObject> replacement = new LinkedHashMap<>();
        replacement.put(id("orchard:flowhive/zz_fallback"), batch("amber", 99));
        replacement.put(HONEY, batch("gold", 431));
        FlowHiveRecipes.publish(FlowHiveRecipes.prepare(replacement));
        assertBatch(FlowHiveRecipes.output(nativeId), honey, 431, "gold");
        deliverNative.invoke(restored, nativeBee);
        restored.deliverNectar(coalBee);
        // Gold is the first match but cannot merge. The lower-priority amber row would fit.
        assertBatch(restored.tank().drain(Integer.MAX_VALUE, true), honey, 750, "amber");
        assertNull(restored.tank().drain(Integer.MAX_VALUE, false));
        restored.deliverNectar(coalBee);
        assertBatch(restored.tank().drain(Integer.MAX_VALUE, true), honey, 431, "gold");

        FlowHiveRecipes.publish(bundled);
        deliverNative.invoke(restored, nativeBee);
        FluidStack plain = restored.tank().drain(Integer.MAX_VALUE, false);
        assertSame(honey, plain.getFluid());
        assertEquals(250, plain.amount);
        assertNull(plain.tag);
    }

    private static JsonObject batch(String batch, int amount) {
        return flow("[\"minecraft:bee\",\"resourcefulbees:coal_bee\"]",
                "{\"id\":\"resourcefulbees:honey_fluid_source\",\"amount\":" + amount
                        + ",\"components\":{\"minecraft:custom_data\":\"{batch:" + batch
                        + ",serial:9007199254740993L}\"}}");
    }

    private static void assertBatch(FluidStack stack, Fluid fluid, int amount, String batch) {
        assertNotNull(stack);
        assertSame(fluid, stack.getFluid());
        assertEquals(amount, stack.amount);
        assertNotNull(stack.tag);
        NBTTagCompound data = stack.tag.getCompoundTag(CUSTOM_DATA);
        assertEquals(batch, data.getString("batch"));
        assertTrue(data.hasKey("serial", Constants.NBT.TAG_LONG));
        assertEquals(9007199254740993L, data.getLong("serial"));
    }

    private static final class FixtureWorld extends World {
        FixtureWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "flow-hive"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }

    @Test
    public void filtersWholeRecipeIndexAndPublishesDetachedImmutableData() throws Exception {
        FlowHiveRecipes.Snapshot baseline = FlowHiveRecipes.prepare(Collections.emptyMap());
        FlowHiveRecipes.publish(baseline);
        try {
            JsonObject raw = flow("[\"x:test_bee\",\"x:test_bee\",\"bee\"]",
                    "{\"id\":\"minecraft:water\",\"amount\":5e1,\"components\":{}}");
            Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>();
            index.put(id("orchard:flowhive/irrelevant"), otherRecipe());
            index.put(PACK_RECIPE, raw);
            index.put(id("orchard:empty"), flow("[]", "\"water\""));
            FlowHiveRecipes.Snapshot prepared = FlowHiveRecipes.prepare(index);
            assertNull(FlowHiveRecipes.output(PACK_BEE));
            raw.getAsJsonArray("bees").remove(0);
            raw.getAsJsonObject("fluid").addProperty("amount", 99);
            index.clear();
            FlowHiveRecipes.publish(prepared);

            FlowHiveRecipes.Recipe recipe = recipe(PACK_RECIPE);
            assertEquals(2, recipe.bees.size());
            assertEquals(id("minecraft:water"), recipe.output);
            assertStack(PACK_BEE, FluidRegistry.WATER, 50);
            assertNull(FlowHiveRecipes.output(id("minecraft:test_bee")));
            assertTrue(recipe(id("orchard:empty")).bees.isEmpty());
            assertFalse(FlowHiveRecipes.all().stream().anyMatch(r -> r.id.equals(id("orchard:flowhive/irrelevant"))));
            assertThrows(UnsupportedOperationException.class, () -> recipe.bees.clear());
            assertThrows(UnsupportedOperationException.class, () -> FlowHiveRecipes.all().clear());
            FlowHiveRecipes.output(PACK_BEE).amount = 123;
            assertStack(PACK_BEE, FluidRegistry.WATER, 50);

            FlowHiveRecipes.publish(FlowHiveRecipes.prepare(index));
            assertNull(FlowHiveRecipes.output(PACK_BEE));
        } finally {
            FlowHiveRecipes.publish(baseline);
        }
    }

    @Test
    public void firstMatchingRecipeUsesModernFileOrderNotNamespaceOrInputOrder() throws Exception {
        FlowHiveRecipes.Snapshot baseline = FlowHiveRecipes.prepare(Collections.emptyMap());
        ResourceLocation plain = id("alpha:alpha");
        ResourceLocation laterNamespace = id("zulu:alpha-more");
        ResourceLocation winner = id("pack:alpha-more");
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>();
        index.put(plain, flow("\"x:test_bee\"", "\"lava\""));
        index.put(laterNamespace, flow("\"x:test_bee\"", "{\"id\":\"lava\",\"amount\":123}"));
        index.put(winner, flow("\"x:test_bee\"", "\"water\""));
        try {
            FlowHiveRecipes.publish(FlowHiveRecipes.prepare(index));
            assertEquals(Arrays.asList(winner, laterNamespace, plain), FlowHiveRecipes.all().stream()
                    .map(r -> r.id).filter(index::containsKey).collect(Collectors.toList()));
            assertStack(PACK_BEE, FluidRegistry.WATER, 1000);
            index.remove(winner);
            FlowHiveRecipes.publish(FlowHiveRecipes.prepare(index));
            assertStack(PACK_BEE, FluidRegistry.LAVA, 123);
        } finally {
            FlowHiveRecipes.publish(baseline);
        }
    }

    @Test
    public void invalidAmountsAndUnsupportedOutputsNeverPartiallyPublish() throws Exception {
        FlowHiveRecipes.Snapshot baseline = FlowHiveRecipes.prepare(Collections.emptyMap());
        try {
            FlowHiveRecipes.publish(FlowHiveRecipes.prepare(Collections.singletonMap(PACK_RECIPE, flow("\"x:test_bee\"", "\"water\""))));
            List<FlowHiveRecipes.Recipe> live = FlowHiveRecipes.all();
            for (String amount : Arrays.asList("0", "-1", "\"2\"", "true", "null", "2.5", "2147483648", "4294967297")) {
                assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"lava\",\"amount\":" + amount + "}"), "amount");
            }
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\"}"), "amount");
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\",\"amount\":1,\"components\":{\"minecraft:custom_data\":{}}}"), "components");
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\",\"amount\":1,\"components\":{\"minecraft:custom_data\":\"{bad:\"}}"), "components");
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\",\"amount\":1,\"components\":{\"minecraft:custom_name\":\"test\"}}"), "components");
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\",\"amount\":1,\"components\":{\"!minecraft:custom_data\":{}}}"), "components");
            assertInvalid(flow("\"x:test_bee\"", "{\"id\":\"water\",\"amount\":1,\"components\":{\"custom_data\":\"{}\",\"minecraft:custom_data\":\"{}\"}}"), "components");
            assertInvalid(flow("\"x:test_bee\"", "\"minecraft:empty\""), "nonempty fluid");
            assertInvalid(flow("\"x:test_bee\"", "\"orchard:water\""), "Unresolved fluid");
            assertInvalid(flow("\"#orchard:bees\"", "\"water\""), "Unresolved entity-type tag");
            assertInvalid(flow("[27]", "\"water\""), "bees");
            assertInvalid(flow("\"Orchard:bee\"", "\"water\""), "Invalid identifier");
            assertInvalid(json("{\"type\":\"resourcefulbees:flow_hive\",\"fluid\":\"water\"}"), "bees");
            JsonObject conditional = flow("\"x:test_bee\"", "\"water\"");
            conditional.add("neoforge:conditions", new JsonParser().parse("[{\"type\":\"neoforge:false\"}]"));
            assertInvalid(conditional, "conditions");
            assertSame(live, FlowHiveRecipes.all());
            assertStack(PACK_BEE, FluidRegistry.WATER, 1000);
        } finally {
            FlowHiveRecipes.publish(baseline);
        }
    }

    private static void assertInvalid(JsonObject bad, String error) {
        ResourceLocation id = id("orchard:zz_bad");
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>();
        index.put(PACK_RECIPE, flow("\"x:test_bee\"", "\"lava\""));
        index.put(id, bad);
        IOException failure = assertThrows(IOException.class, () -> FlowHiveRecipes.prepare(index));
        assertTrue(failure.getMessage(), failure.getMessage().contains(id.toString()));
        assertTrue(failure.getMessage(), failure.getMessage().contains(error));
    }

    private static void assertBundled(String name, ResourceLocation bee, int amount) {
        ResourceLocation fluid = id("resourcefulbees:" + name + "_fluid_source");
        assertEquals(fluid, recipe(id("resourcefulbees:flowhive/" + name)).output);
        assertStack(bee, HoneyContent.fromUpstream(fluid), amount);
    }

    private static void assertStack(ResourceLocation bee, Fluid fluid, int amount) {
        assertNotNull(bee.toString(), fluid);
        FluidStack output = FlowHiveRecipes.output(bee);
        assertNotNull(bee.toString(), output);
        assertSame(fluid, output.getFluid());
        assertEquals(amount, output.amount);
    }

    private static FlowHiveRecipes.Recipe recipe(ResourceLocation id) {
        return FlowHiveRecipes.all().stream().filter(r -> r.id.equals(id)).findFirst().get();
    }

    private static JsonObject flow(String bees, String fluid) {
        return json("{\"type\":\"resourcefulbees:flow_hive\",\"bees\":" + bees + ",\"fluid\":" + fluid + "}");
    }

    private static JsonObject otherRecipe() { return json("{\"type\":\"minecraft:crafting_shaped\"}"); }
    private static JsonObject json(String json) { return new JsonParser().parse(json).getAsJsonObject(); }
    private static ResourceLocation id(String id) { return new ResourceLocation(id); }
}
