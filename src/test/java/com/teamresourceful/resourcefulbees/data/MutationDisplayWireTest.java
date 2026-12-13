package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityHoglin;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MutationDisplayWireTest {
    private static final ResourceLocation CHEST = id("minecraft", "chest");
    private static final ResourceLocation COAL = id("resourcefulbees", "mutations/coal");
    private static final ResourceLocation SERVER_ONLY = id("missing_client", "missing");

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void effectiveRulesRoundTripUsesTheRealFfdRegistryBinding() throws Throwable {
        // Keep registrations in their own Forge instance so the rest of the suite sees only its own fixtures.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader old = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(FfdCheck.class.getName()).getMethod("run").invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(old);
            }
        }
    }

    public static final class FfdCheck {
        public static void run() throws Exception {
            Bootstrap.register();
            // Plain JUnit does not run the Forge tweaker which supplies this SRG reflection mapping.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            setField(FMLDeobfuscatingRemapper.INSTANCE, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setField(FMLDeobfuscatingRemapper.INSTANCE, "fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setField(FMLDeobfuscatingRemapper.INSTANCE, "methodNameMaps", ImmutableMap.of());
            setField(Loader.instance(), "namedMods", Collections.emptyMap());
            Block block = FFDBlocks.BLACKSTONE;
            ResourceLocation blackstone = id("farmers_future_delight", "blackstone");
            ResourceLocation hoglin = id("farmers_future_delight", "hoglin");
            ForgeRegistries.BLOCKS.register(block);
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityHoglin.class, "mutation_wire_hoglin").setRegistryName(hoglin));
            ResourceLocation custom = id("x", "by_order"); // Preserve the one-letter namespace as well.
            Map<ResourceLocation, JsonObject> pack = shadowExcept("coal", "dungeon", "brown_mushroom");
            pack.put(custom, new JsonParser().parse("{\"type\":\"resourcefulbees:mutation\",\"mutations\":["
                    + "{\"input\":{\"type\":\"block\",\"block\":{\"id\":\"minecraft:blackstone\"},\"chance\":0.17,\"weight\":0},"
                    + "\"outputs\":[{\"type\":\"entity\",\"entity\":{\"type\":\"minecraft:hoglin\",\"nbt\":{\"IsImmuneToZombification\":true}},"
                    + "\"weight\":0.1,\"chance\":0},{\"type\":\"fluid\",\"fluid\":\"minecraft:lava\",\"weight\":0.2}]},"
                    + "{\"input\":{\"type\":\"item\",\"item\":{\"id\":\"minecraft:paper\",\"count\":253}},"
                    + "\"outputs\":[{\"type\":\"item\",\"item\":{\"id\":\"minecraft:snowball\",\"count\":2}}]}]}").getAsJsonObject());
            Map<ResourceLocation, MutationRecipes.Recipe> live = MutationRecipes.all();
            Map<ResourceLocation, List<RuleView>> expected = MutationRecipes.prepare(pack).effectiveRules();
            JsonArray wire = MutationDisplayWire.encode(expected);
            Map<ResourceLocation, List<RuleView>> decoded = MutationDisplayWire.decode(json(wire));
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(decoded.keySet()));
            assertEquals(4, decoded.size());
            assertEquals(wire, MutationDisplayWire.encode(decoded));
            assertSame(live, MutationRecipes.all());

            RuleView first = decoded.get(custom).get(0), second = decoded.get(custom).get(1);
            assertSame(block.getDefaultState(), first.input.state);
            assertEquals(id("minecraft", "blackstone"), first.input.id);
            assertEquals(blackstone, first.input.registryId());
            assertEquals(Double.doubleToLongBits(.17), Double.doubleToLongBits(first.input.chance));
            assertEquals(0D, first.input.weight, 0D);
            assertEquals(Double.doubleToLongBits(.1 + .2), Double.doubleToLongBits(first.totalWeight));
            assertEquals(hoglin, first.outputs.get(0).id);
            assertEquals(hoglin, first.outputs.get(0).registryId());
            assertEquals(.1D, first.outputs.get(0).weight, 0D);
            assertEquals(0D, first.outputs.get(0).chance, 0D);
            assertEquals(1, first.outputs.get(0).entityData().getTagId("IsImmuneToZombification"));
            assertTrue(first.outputs.get(0).entityData().getBoolean("IsImmuneToZombification"));
            first.outputs.get(0).entityData().removeTag("IsImmuneToZombification");
            assertTrue(first.outputs.get(0).entityData().getBoolean("IsImmuneToZombification"));
            assertEquals(ActionType.FLUID, first.outputs.get(1).type);
            assertSame(Blocks.LAVA.getDefaultState(), first.outputs.get(1).state);
            assertEquals(.2D, first.outputs.get(1).weight, 0D);
            assertSame(Items.PAPER, second.input.item);
            assertEquals(253, second.input.itemPredicateCount);
            assertSame(Items.SNOWBALL, second.outputs.get(0).item);
            assertEquals(2, second.outputs.get(0).itemPredicateCount);
            assertTrue(decoded.get(COAL).get(0).input.exactState);
            assertEquals(.75D, decoded.get(COAL).get(0).input.chance, 0D);
            assertTrue(decoded.get(id("resourcefulbees", "mutations/brown_mushroom")).get(0).outputs.get(0).brownMooshroom);
            assertTrue(decoded.get(id("resourcefulbees", "mutations/dungeon")).stream().flatMap(r -> r.outputs.stream()).anyMatch(a ->
                    id("minecraft", "chests/simple_dungeon").equals(a.lootTable) && a.state.getBlock() == Blocks.CHEST));
            assertThrows(UnsupportedOperationException.class, decoded::clear);
            assertThrows(UnsupportedOperationException.class, () -> decoded.get(custom).clear());
            assertThrows(UnsupportedOperationException.class, first.outputs::clear);
            assertThrows(UnsupportedOperationException.class, () -> first.input.displayBinding.properties.clear());
        }

        private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }
    }

    @Test public void boundNamesMetadataAndPropertiesAreNotModernIdsOrNumericRegistryIds() throws IOException {
        IBlockState fence = Blocks.OAK_FENCE.getDefaultState().withProperty(BlockFence.NORTH, true);
        IBlockState lava = Blocks.LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, 7);
        ActionView chest = action(ActionType.BLOCK, CHEST, Blocks.CHEST.getStateFromMeta(5), 2D);
        List<ActionView> outputs = new ArrayList<>(Arrays.asList(chest, action(ActionType.FLUID, id("minecraft", "lava"), lava, 3D)));
        RuleView row = new RuleView(action(ActionType.BLOCK, id("demo", "source_selector"), fence, 10D), outputs, 5D);
        outputs.clear(); // The cross-package display constructor must detach its source list.
        JsonArray wire = MutationDisplayWire.encode(Collections.singletonMap(COAL, Collections.singletonList(row)));
        RuleView copy = MutationDisplayWire.decode(json(wire)).get(COAL).get(0);
        assertEquals(id("demo", "source_selector"), copy.input.id);
        assertEquals(id("minecraft", "fence"), copy.input.displayBinding.registryId);
        assertEquals("true", copy.input.displayBinding.properties.get("north"));
        assertSame(fence, copy.input.state); // getStateFromMeta alone loses the fence connection.
        assertEquals(5, copy.outputs.get(0).displayBinding.meta);
        assertSame(chest.state, copy.outputs.get(0).state);
        assertEquals(7, copy.outputs.get(1).displayBinding.meta);
        assertSame(lava, copy.outputs.get(1).state);
    }

    @Test public void absentRegistriesAndIncompatibleStatesRetainTheFullWeightPool() throws IOException {
        ActionView chest = action(ActionType.BLOCK, CHEST, Blocks.CHEST.getDefaultState(), .25D);
        ActionView block = action(ActionType.BLOCK, id("minecraft", "stone"), Blocks.STONE.getDefaultState(), 1.25D);
        ActionView fluid = action(ActionType.FLUID, id("minecraft", "water"), Blocks.WATER.getDefaultState(), 2D);
        ActionView paper = new ActionView(ActionType.ITEM, id("minecraft", "paper"), 1D, 4D, null, false, null,
                Items.PAPER, 0, null, false, null);
        ActionView entity = action(ActionType.ENTITY, id("minecraft", "cow"), null, 8.5D);
        RuleView rule = new RuleView(chest, Arrays.asList(chest, block, fluid, paper, entity, block), 17.25D);
        JsonArray wire = json(MutationDisplayWire.encode(Collections.singletonMap(COAL, Collections.singletonList(rule))));
        JsonObject row = firstRow(wire);
        row.getAsJsonObject("input").addProperty("registry", SERVER_ONLY.toString());
        JsonArray out = row.getAsJsonArray("outputs");
        for (int i = 1; i < 5; i++) out.get(i).getAsJsonObject().addProperty("registry", SERVER_ONLY.toString());
        out.get(5).getAsJsonObject().getAsJsonObject("properties").addProperty("variant", "server_only_variant");

        Map<ResourceLocation, List<RuleView>> decoded = MutationDisplayWire.decode(wire);
        RuleView copy = decoded.get(COAL).get(0);
        assertNull(copy.input.state); // Not the known action ID, vanilla chest, or the Forge AIR fallback.
        assertEquals(SERVER_ONLY, copy.input.displayBinding.registryId);
        assertEquals(6, copy.outputs.size());
        assertEquals(17.25D, copy.totalWeight, 0D);
        assertSame(chest.state, copy.outputs.get(0).state);
        assertEquals(1D / 69D, copy.outputs.get(0).weight / copy.totalWeight, 0D);
        for (int i = 1; i < 5; i++) assertEquals(SERVER_ONLY, copy.outputs.get(i).displayBinding.registryId);
        assertNotNull(ForgeRegistries.ENTITIES.getValue(copy.outputs.get(4).id));
        assertNull(ForgeRegistries.ENTITIES.getValue(copy.outputs.get(4).registryId()));
        assertNull(copy.outputs.get(1).state);
        assertNull(copy.outputs.get(2).state);
        assertNull(copy.outputs.get(3).item);
        assertEquals(0, copy.outputs.get(3).itemPredicateCount);
        assertNull(copy.outputs.get(5).state);
        assertEquals(wire, MutationDisplayWire.encode(decoded));
    }

    @Test public void rejectsMalformedNumbersAndDuplicateIdsInsteadOfFiltering() throws IOException {
        ActionView chest = action(ActionType.BLOCK, CHEST, Blocks.CHEST.getDefaultState(), 1D);
        JsonArray valid = MutationDisplayWire.encode(Collections.singletonMap(COAL,
                Collections.singletonList(new RuleView(chest, Collections.singletonList(chest), 1D))));
        JsonArray duplicate = json(valid);
        duplicate.add(duplicate.get(0));
        assertThrows(IOException.class, () -> MutationDisplayWire.decode(duplicate));
        rejectNumber(valid, "total_weight", 2D, false);
        rejectNumber(valid, "weight", 0D, true);
        rejectNumber(valid, "weight", Double.POSITIVE_INFINITY, true);
        rejectNumber(valid, "chance", 1.01D, true);
        rejectNumber(valid, "meta", 16, true);
        rejectNumber(valid, "meta", 0.25D, true);
        JsonArray wrongType = json(valid);
        firstRow(wrongType).getAsJsonObject("input").addProperty("chance", "1");
        assertThrows(IOException.class, () -> MutationDisplayWire.decode(wrongType));
        assertTrue(MutationDisplayWire.decode(new JsonArray()).isEmpty());
        assertThrows(IOException.class, () -> MutationDisplayWire.decode(new JsonObject()));
    }

    @Test public void acceptsTinyPositiveWeightOnlyInAnOrderTheProductionPoolAccepts() throws IOException {
        double tiny = Math.scalb(1D, -54);
        assertEquals(1D, 1D + tiny, 0D);
        JsonObject packRecipe = new JsonParser().parse("{\"type\":\"resourcefulbees:mutation\",\"mutations\":["
                + "{\"input\":{\"type\":\"block\",\"block\":{\"id\":\"minecraft:stone\"}},"
                + "\"outputs\":[{\"type\":\"block\",\"block\":{\"id\":\"minecraft:ice\"},\"weight\":" + tiny + "},"
                + "{\"type\":\"fluid\",\"fluid\":\"minecraft:water\",\"weight\":1}]}]}").getAsJsonObject();
        Map<ResourceLocation, JsonObject> pack = shadowExcept();
        pack.put(COAL, packRecipe);
        JsonArray wire = MutationDisplayWire.encode(MutationRecipes.prepare(pack).effectiveRules());
        RuleView rule = MutationDisplayWire.decode(json(wire)).get(COAL).get(0);
        assertEquals(2, rule.outputs.size());
        assertEquals(Double.doubleToLongBits(tiny), Double.doubleToLongBits(rule.outputs.get(0).weight));
        assertEquals(1D, rule.totalWeight, 0D);

        // Reverse the same positive outcomes. The tiny one no longer advances the cumulative double.
        swapOutputs(packRecipe.getAsJsonArray("mutations").get(0).getAsJsonObject());
        IOException rejected = assertThrows(IOException.class, () -> MutationRecipes.prepare(pack));
        assertTrue(rejected.getMessage().contains("cumulative mutation output weights"));
        swapOutputs(firstRow(wire));
        assertThrows(IOException.class, () -> MutationDisplayWire.decode(wire));
    }

    private static void swapOutputs(JsonObject row) {
        JsonArray original = row.getAsJsonArray("outputs"), reversed = new JsonArray();
        reversed.add(original.get(1));
        reversed.add(original.get(0));
        row.add("outputs", reversed);
    }

    @Test public void nbtRoundTripsTypedValuesAndRejectsInvalidBounds() throws IOException {
        NBTTagCompound tag = new NBTTagCompound(), inner = new NBTTagCompound();
        tag.setByteArray("bytes", new byte[] { 1, -2 });
        tag.setIntArray("ints", new int[] { 65536, -1 });
        tag.setTag("longs", new NBTTagLongArray(new long[] { Long.MAX_VALUE, Long.MIN_VALUE }));
        inner.setShort("width", (short) 300);
        inner.setString("name", "Bee \uD83D\uDC1D");
        NBTTagList list = new NBTTagList();
        list.appendTag(inner);
        tag.setTag("list", list);
        String encoded = MutationDisplayWire.writeNbt(tag);
        assertEquals(tag, MutationDisplayWire.readNbt(encoded));
        byte[] bytes = Base64.getDecoder().decode(encoded);
        assertThrows(IOException.class, () -> MutationDisplayWire.readNbt(base64(Arrays.copyOf(bytes, bytes.length - 1))));
        assertThrows(IOException.class, () -> MutationDisplayWire.readNbt(base64(Arrays.copyOf(bytes, bytes.length + 1))));
        assertThrows(IOException.class, () -> MutationDisplayWire.readNbt("!"));
        assertThrows(IOException.class, () -> MutationDisplayWire.readNbt(base64(new byte[16 * 1024 + 1])));
        // Invalid int-array length must be rejected even though the wire payload itself is tiny.
        byte[] invalidArray = { 10, 0, 0, 11, 0, 0, 0x08, 0, 0, 0, 0 };
        assertThrows(IOException.class, () -> MutationDisplayWire.readNbt(base64(invalidArray)));
        NBTTagCompound oversize = new NBTTagCompound();
        oversize.setByteArray("oversize", new byte[16 * 1024]);
        assertThrows(IOException.class, () -> MutationDisplayWire.writeNbt(oversize));
        NBTTagCompound deep = new NBTTagCompound();
        for (int i = 0; i < 66; i++) {
            NBTTagCompound nested = new NBTTagCompound();
            nested.setTag("next", deep);
            deep = nested;
        }
        NBTTagCompound tooDeep = deep;
        assertThrows(IOException.class, () -> MutationDisplayWire.writeNbt(tooDeep));
    }

    private static void rejectNumber(JsonArray valid, String key, Number value, boolean output) {
        JsonArray invalid = json(valid);
        JsonObject row = firstRow(invalid);
        (output ? row.getAsJsonArray("outputs").get(0).getAsJsonObject() : row).addProperty(key, value);
        assertThrows(IOException.class, () -> MutationDisplayWire.decode(invalid));
    }

    private static ActionView action(ActionType type, ResourceLocation id, IBlockState state, double weight) {
        return new ActionView(type, id, 1D, weight, state, false, null, null, -1, null, false, null);
    }

    private static JsonObject firstRow(JsonArray array) {
        return array.get(0).getAsJsonObject().getAsJsonArray("rules").get(0).getAsJsonObject();
    }

    private static JsonArray json(JsonElement element) { return new JsonParser().parse(element.toString()).getAsJsonArray(); }
    private static String base64(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }
    private static ResourceLocation id(String domain, String path) { return new ResourceLocation(domain, path); }

    private static Map<ResourceLocation, JsonObject> shadowExcept(String... active) throws IOException {
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(MutationDisplayWireTest.class
                .getResourceAsStream("/resourcefulbees-port/mutations/index.txt"), StandardCharsets.UTF_8))) {
            for (String file; (file = reader.readLine()) != null;) {
                if (file.isEmpty()) continue;
                String name = file.substring(0, file.length() - 5);
                if (Arrays.asList(active).contains(name)) continue;
                JsonObject shadow = new JsonObject();
                shadow.addProperty("type", "minecraft:crafting_shaped");
                index.put(id("resourcefulbees", "mutations/" + name), shadow);
            }
        }
        return index;
    }
}
