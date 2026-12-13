package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class MutationRecipesTest {
    private static final String ROOT = "/resourcefulbees-port/mutations/";
    private static final ResourceLocation YETI = id("resourcefulbees:mutations/yeti");
    private static final ResourceLocation PACK = id("orchard:alchemy/deep/frost");
    private static final String STONE = "{\"type\":\"block\",\"block\":{\"id\":\"stone\"}}";
    private static final String ICE = "{\"type\":\"block\",\"block\":{\"id\":\"ice\"}}";
    private static final String WATER = "{\"type\":\"fluid\",\"fluid\":\"water\"}";
    private static Map<ResourceLocation, JsonObject> shadowed;
    private static MutationRecipes.Snapshot empty;

    @BeforeClass
    public static void bootstrap() throws IOException {
        Bootstrap.register();
        // Bare JUnit cannot initialize FFD's registries (requires LaunchWrapper). Decode all
        // packaged fixtures separately; shadow non-vanilla recipes for live snapshot assertions.
        shadowed = new LinkedHashMap<>();
        try (BufferedReader index = open("index.txt")) {
            for (String name; (name = index.readLine()) != null;) {
                if (!name.isEmpty()) shadowed.put(id("resourcefulbees:mutations/" + name.substring(0, name.length() - 5)), otherType());
            }
        }
        empty = MutationRecipes.prepare(shadowed);
    }

    @After
    public void clearPublishedSnapshot() { MutationRecipes.publish(empty); }

    @Test
    public void preparesWholeIndexAndRestoresTheRealBundledRecipeById() throws IOException {
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>(shadowed);
        index.remove(YETI);
        MutationRecipes.publish(MutationRecipes.prepare(index));
        Map<ResourceLocation, MutationRecipes.Recipe> before = MutationRecipes.all();
        MutationRecipes.Recipe yeti = MutationRecipes.get(YETI);
        assertNotNull(yeti);
        assertTrue(yeti.active());
        assertEquals(12681264, yeti.baseColor);
        assertEquals(13408304, yeti.topColor);
        assertSame(yeti, MutationRecipes.random(at(1, 0)));

        JsonObject override = mutation(rule(STONE, ICE));
        override.addProperty("pollenBaseColor", "#123ABC");
        index.put(YETI, override);
        index.put(PACK, mutation(rule(WATER, ICE)));
        index.put(id("orchard:mutations/flow"), otherType());
        MutationRecipes.Snapshot prepared = MutationRecipes.prepare(index);
        assertSame(before, MutationRecipes.all());
        assertSame(yeti, MutationRecipes.get(YETI));
        assertNull(MutationRecipes.get(PACK));

        // Neither caller-owned JSON nor its map is retained in the prepared result.
        override.remove("mutations");
        override.addProperty("pollenBaseColor", 0);
        index.clear();
        MutationRecipes.publish(prepared);
        assertEquals(2, MutationRecipes.all().size());
        assertTrue(MutationRecipes.get(PACK).active());
        assertTrue(MutationRecipes.get(YETI).active());
        assertEquals(0x123ABC, MutationRecipes.get(YETI).baseColor);
        assertThrows(UnsupportedOperationException.class, () -> MutationRecipes.all().clear());
        assertEquals(1, before.size());
        assertSame(yeti, before.get(YETI));

        // A well-formed recipe of a different type at the winning ID hides the default.
        MutationRecipes.publish(MutationRecipes.prepare(shadowed));
        assertNull(MutationRecipes.get(YETI));
        assertNull(MutationRecipes.get(PACK));
        assertNull(MutationRecipes.random(at(1, 0)));

        index.putAll(shadowed);
        index.remove(YETI);
        MutationRecipes.publish(MutationRecipes.prepare(index));
        MutationRecipes.Recipe restored = MutationRecipes.get(YETI);
        assertNotNull(restored);
        assertTrue(restored.active());
        assertEquals(yeti.baseColor, restored.baseColor);
        assertEquals(yeti.topColor, restored.topColor);
        assertSame(restored, MutationRecipes.random(at(1, 0)));
    }

    @Test
    public void publishesOpaquePollenTintsFromRgbaRecipeColors() throws IOException {
        JsonObject raw = mutation(rule(STONE, ICE));
        raw.add("pollenBaseColor", json("{\"r\":17,\"g\":34,\"b\":51,\"a\":0}"));
        raw.add("pollenTopColor", json("{\"g\":102}"));
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>(shadowed);
        index.put(PACK, raw);
        MutationRecipes.publish(MutationRecipes.prepare(index));

        MutationRecipes.Recipe recipe = MutationRecipes.get(PACK);
        assertNotNull(recipe);
        assertEquals(0x112233, recipe.baseColor);
        assertEquals(0xFF66FF, recipe.topColor);
        assertSame(recipe, MutationRecipes.random(at(1, 0)));
    }

    @Test
    public void rejectsInvalidPollenColorChannels() {
        for (String channels : Arrays.asList("{\"r\":256}", "{\"g\":-1}", "{\"b\":1.5}", "{\"a\":\"0\"}")) {
            JsonObject raw = mutation(rule(STONE, ICE));
            raw.add("pollenBaseColor", json(channels));
            reject(raw, "pollenBaseColor");
        }
    }

    @Test
    public void lookupAndActivePollenUsePathThenNamespaceAndAConsistentSnapshot() throws IOException {
        ResourceLocation plain = id("alpha:frost");
        ResourceLocation laterNamespace = id("zeta:frost-more");
        ResourceLocation first = id("beta:frost-more");
        ResourceLocation inactive = id("beta:empty");
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>(shadowed);
        index.put(plain, mutation(rule(STONE, ICE)));
        index.put(laterNamespace, mutation(rule(STONE, ICE)));
        index.put(first, mutation(rule(STONE, ICE)));
        index.put(inactive, mutation());
        MutationRecipes.publish(MutationRecipes.prepare(index));
        // The file path includes .json; frost-more.json sorts before frost.json.
        assertEquals(Arrays.asList(inactive, first, laterNamespace, plain), new ArrayList<>(MutationRecipes.all().keySet()));
        assertFalse(MutationRecipes.get(inactive).active());
        assertEquals(first, MutationRecipes.random(at(3, 0)).id);
        assertEquals(laterNamespace, MutationRecipes.random(at(3, 1)).id);
        assertEquals(plain, MutationRecipes.random(at(3, 2)).id);

        MutationRecipes.Recipe previous = MutationRecipes.get(plain);
        assertSame(previous, MutationRecipes.random(new Random() {
            @Override public int nextInt(int bound) {
                assertEquals(3, bound);
                MutationRecipes.publish(empty);
                return 2;
            }
        }));
        assertTrue(MutationRecipes.all().isEmpty());
    }

    @Test
    public void unresolvedActionsOrMalformedShadowsNeverPartiallyPublish() throws IOException {
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>(shadowed);
        index.put(PACK, mutation(rule(WATER, ICE)));
        MutationRecipes.publish(MutationRecipes.prepare(index));
        Map<ResourceLocation, MutationRecipes.Recipe> live = MutationRecipes.all();
        MutationRecipes.Recipe liveRecipe = MutationRecipes.get(PACK);

        ResourceLocation invalid = id("orchard:zz_invalid");
        index.put(PACK, mutation());
        String missing = "{\"type\":\"item\",\"item\":{\"id\":\"orchard:missing_item\"}}";
        index.put(invalid, mutation(rule(STONE, ICE), rule(WATER, missing)));
        IOException failure = assertThrows(IOException.class, () -> MutationRecipes.prepare(index));
        assertTrue(failure.getMessage(), failure.getMessage().contains(invalid.toString()));
        assertTrue(failure.getMessage(), failure.getMessage().contains("orchard:missing_item"));
        assertSame(live, MutationRecipes.all());
        assertSame(liveRecipe, MutationRecipes.get(PACK));
        assertSame(liveRecipe, MutationRecipes.random(at(1, 0)));
        assertNull(MutationRecipes.get(invalid));

        index.remove(invalid);
        index.put(YETI, json("{\"type\":{}}"));
        IOException shadow = assertThrows(IOException.class, () -> MutationRecipes.prepare(index));
        assertTrue(shadow.getMessage(), shadow.getMessage().contains(YETI.toString()));
        assertTrue(shadow.getMessage(), shadow.getMessage().contains("type"));
        assertSame(live, MutationRecipes.all());
    }

    @Test
    public void allTwentyFivePinnedFixturesDecode() throws IOException {
        assertEquals(25, shadowed.size());
        for (ResourceLocation id : shadowed.keySet()) {
            String name = id.getResourcePath().substring("mutations/".length());
            assertFalse(name, bundled(name).entries.isEmpty());
        }
    }

    @Test
    public void pinnedYetiAndPigmanUseCodecDefaultChanceAndOrderedWeights() throws IOException {
        MutationRecipeData yeti = bundled("yeti");
        assertEquals(3, yeti.entries.size());
        MutationRecipeData.Entry water = yeti.entries.get(0);
        assertEquals("minecraft:water", water.input.get("fluid").getAsString());
        assertEquals(0.75D, water.input.get("chance").getAsDouble(), 0D);
        assertEquals(40D, water.total, 0D);
        assertBlock(water.outputs.get(0), "minecraft:snow_block", 30D);
        assertBlock(water.outputs.get(1), "minecraft:ice", 10D);
        MutationRecipeData.Entry snow = yeti.entries.get(1);
        assertEquals(0.25D, snow.input.get("chance").getAsDouble(), 0D);
        JsonObject ball = snow.outputs.get(0);
        assertEquals("minecraft:snowball", ball.getAsJsonObject("item").get("id").getAsString());
        // Used only as a predicate in the action; 26.3 ItemMutation.activate drops one item.
        assertEquals(2, ball.getAsJsonObject("item").get("count").getAsInt());
        assertEquals(10D, ball.get("weight").getAsDouble(), 0D);
        assertEquals(1D, ball.get("chance").getAsDouble(), 0D);

        MutationRecipeData.Entry pigman = bundled("pigman").entries.get(0);
        assertEquals(1D, pigman.input.get("chance").getAsDouble(), 0D);
        assertEquals(100D, pigman.total, 0D);
        assertBlock(pigman.outputs.get(0), "minecraft:glowstone", 25D);
        assertBlock(pigman.outputs.get(1), "minecraft:gold_block", 10D);
        assertBlock(pigman.outputs.get(2), "minecraft:cobblestone", 65D);
    }

    @Test
    public void preservesPinnedDungeonLootAndEntityNbt() throws IOException {
        MutationRecipeData dungeon = bundled("dungeon");
        assertEquals(0x536866, dungeon.baseColor);
        assertEquals(0x74918F, dungeon.topColor);
        JsonObject chest = dungeon.entries.get(0).outputs.get(1);
        assertBlock(chest, "minecraft:chest", 1D);
        assertEquals("minecraft:chests/simple_dungeon", chest.getAsJsonObject("block").getAsJsonObject("components")
                .getAsJsonObject("minecraft:container_loot").get("loot_table").getAsString());
        assertEquals("brown", nbt(bundled("brown_mushroom").entries.get(0).outputs.get(0)).get("Type").getAsString());
        assertTrue(nbt(bundled("crimson_fungus").entries.get(1).outputs.get(0)).get("IsImmuneToZombification").getAsBoolean());
    }

    @Test
    public void acceptsRepresentableCanonicalFormsWithoutBroadeningPredicates() {
        String item = "{\"type\":\"item\",\"item\":{\"id\":\"snowball\",\"durability\":{},\"count\":{\"min\":2,\"max\":2}}}";
        String hoglin = "{\"type\":\"entity\",\"entity\":{\"type\":\"hoglin\",\"nbt\":{\"IsImmuneToZombification\":1}},\"weight\":0}";
        String block = "{\"type\":\"block\",\"block\":{\"id\":\"stone\",\"properties\":{}},\"chance\":0}";
        JsonObject raw = mutation(rule(block, item, hoglin));
        raw.addProperty("pollenBaseColor", 0x112233);
        raw.addProperty("pollenTopColor", "0x445566");
        MutationRecipeData result = MutationRecipeData.read(raw);
        assertEquals(0x112233, result.baseColor);
        assertEquals(0x445566, result.topColor);
        MutationRecipeData.Entry entry = result.entries.get(0);
        assertEquals(0D, entry.input.get("chance").getAsDouble(), 0D);
        assertFalse(entry.input.getAsJsonObject("block").has("properties"));
        assertEquals(10D, entry.total, 0D);
        assertEquals(2, entry.outputs.get(0).getAsJsonObject("item").get("count").getAsInt());
        assertTrue(nbt(entry.outputs.get(1)).get("IsImmuneToZombification").getAsBoolean());
    }

    @Test
    public void invalidNumbersDuplicateInputsAndUnsupportedPredicatesAreRejected() {
        for (String chance : Arrays.asList("-0.1", "1.001", "\"0.5\"", "true", "null")) {
            reject(mutation(rule(with(STONE, "chance", chance), ICE)), "chance");
        }
        for (String weight : Arrays.asList("-1", "1e309", "\"10\"", "null")) {
            reject(mutation(rule(STONE, with(ICE, "weight", weight))), "weight");
        }
        reject(mutation(rule(STONE)), "no positive output weight");
        reject(mutation(rule(STONE, with(ICE, "weight", "0"))), "no positive output weight");
        reject(mutation(rule(STONE, with(ICE, "weight", "1e308"), with(ICE, "weight", "1e308"))), "cumulative");
        reject(mutation(rule(STONE, with(ICE, "weight", "1e20"), ICE)), "cumulative");
        String alias = "{\"type\":\"block\",\"block\":{\"id\":\"minecraft:stone\",\"properties\":{}},\"chance\":1,\"weight\":10}";
        reject(mutation(rule(STONE, ICE), rule(alias, ICE)), "Duplicate mutation input");
        for (String count : Arrays.asList("2.5", "2147483648", "-1", "{\"min\":1,\"max\":3}")) {
            reject(mutation(rule("{\"type\":\"item\",\"item\":{\"id\":\"snowball\",\"count\":" + count + "}}", ICE)), "item.count");
        }
        reject(mutation(rule("{\"type\":\"item\",\"item\":{\"id\":\"#orchard:seeds\"}}", ICE)), "Invalid identifier");
        reject(mutation(rule("{\"type\":\"fluid\",\"fluid\":\"#orchard:liquids\"}", ICE)), "Invalid identifier");
        reject(mutation(rule("{\"type\":\"block\",\"block\":{\"id\":\"stone\",\"properties\":{\"axis\":\"x\"}}}", ICE)), "block.properties");
        reject(mutation(rule("{\"type\":\"entity\",\"entity\":{\"type\":\"cow\",\"flags\":{}}}", ICE)), "entity.flags");
        reject(mutation(rule("{\"type\":\"tag\",\"tag\":\"orchard:blocks\"}", ICE)), "Unsupported mutation action");
    }

    @Test public void worldRecipeConditionsAreCheckedBeforeTheMutationBody() throws IOException {
        JsonObject conditional = json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":false}");
        conditional.add("neoforge:conditions", new JsonParser().parse("[{\"type\":\"neoforge:never\"}]"));
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>(shadowed);
        index.put(PACK, conditional);
        MutationRecipes.publish(MutationRecipes.prepare(index));
        assertNull(MutationRecipes.get(PACK));

        conditional.add("neoforge:conditions", new JsonParser().parse("[{\"type\":\"neoforge:always\"}]"));
        IOException malformedBody = assertThrows(IOException.class,
                () -> MutationRecipes.prepare(index));
        assertTrue(malformedBody.getMessage(), malformedBody.getMessage().contains("mutations"));

        conditional.add("neoforge:conditions", new JsonParser().parse("[{\"type\":\"neoforge:false\"}]"));
        IOException unknownCondition = assertThrows(IOException.class,
                () -> MutationRecipes.prepare(index));
        assertTrue(unknownCondition.getMessage(), unknownCondition.getMessage().contains("neoforge:conditions"));
    }

    private static void assertBlock(JsonObject action, String id, double weight) {
        assertEquals(id, action.getAsJsonObject("block").get("id").getAsString());
        assertEquals(weight, action.get("weight").getAsDouble(), 0D);
    }

    private static JsonObject nbt(JsonObject action) { return action.getAsJsonObject("entity").getAsJsonObject("nbt"); }

    private static MutationRecipeData bundled(String name) throws IOException {
        try (BufferedReader reader = open(name + ".json")) {
            return MutationRecipeData.read(new JsonParser().parse(reader).getAsJsonObject());
        }
    }

    private static BufferedReader open(String file) {
        InputStream stream = MutationRecipesTest.class.getResourceAsStream(ROOT + file);
        assertNotNull(file, stream);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    private static void reject(JsonObject data, String error) {
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> MutationRecipeData.read(data));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains(error));
    }

    private static Random at(int size, int index) {
        return new Random() {
            @Override public int nextInt(int bound) { assertEquals(size, bound); return index; }
        };
    }

    private static ResourceLocation id(String id) { return new ResourceLocation(id); }
    private static JsonObject json(String json) { return new JsonParser().parse(json).getAsJsonObject(); }
    private static JsonObject otherType() { return json("{\"type\":\"resourcefulbees:flow_hive\",\"bees\":[],\"fluid\":\"water\"}"); }
    private static JsonObject mutation(String... rules) {
        return json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":[" + String.join(",", rules) + "]}");
    }
    private static String rule(String input, String... outputs) {
        return "{\"input\":" + input + ",\"outputs\":[" + String.join(",", outputs) + "]}";
    }
    private static String with(String action, String key, String value) {
        return action.substring(0, action.length() - 1) + ",\"" + key + "\":" + value + "}";
    }
}
