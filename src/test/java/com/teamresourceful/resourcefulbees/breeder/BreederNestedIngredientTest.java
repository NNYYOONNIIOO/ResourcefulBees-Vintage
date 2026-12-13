package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.*;

public final class BreederNestedIngredientTest {
    @Test public void machineMatchesAndJeiExamplesAgreeForNestedSets() throws Throwable { isolated("matchingAndDisplays"); }
    @Test public void recursionWorksInParentsAndOptionalAndMayYieldNoExamples() throws Throwable { isolated("otherSlotsAndEmptySet"); }
    @Test public void nestedCanonicalChildrenAndLegacyAliasKeepTheirPrecedence() throws Throwable { isolated("compoundFields"); }
    @Test public void invalidNestedDescendantsRejectTheEntireCandidate() throws Throwable { isolated("invalidDescendants"); }
    @Test public void nestingLimitCountsSetOperatorsNotLeaves() throws Throwable { isolated("depthLimit"); }

    private static void isolated(String method) throws Throwable {
        try (URLClassLoader loader = new URLClassLoader(((URLClassLoader) BreederNestedIngredientTest.class.getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                loader.loadClass(Checks.class.getName()).getMethod(method).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation ID = new ResourceLocation("rbnested", "feed");
        private static final ResourceLocation BAD = new ResourceLocation("rbnested", "z_invalid");
        private static final String NESTED_FEED =
                "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[" +
                  "{\"neoforge:ingredient_type\":\"neoforge:difference\"," +
                   "\"base\":{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[" +
                     "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[\"#rbcompound:apiary_feed\",[\"minecraft:poppy\",\"minecraft:allium\"]]}," +
                     "[\"minecraft:blue_orchid\",\"minecraft:allium\",\"minecraft:poppy\"]]}," +
                   "\"subtracted\":{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":[\"minecraft:poppy\",\"minecraft:blue_orchid\"]," +
                     "\"subtracted\":\"minecraft:blue_orchid\"}}," +
                  "{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[" +
                    "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[\"minecraft:dandelion\",\"minecraft:poppy\"]},\"minecraft:dandelion\"]}," +
                  "\"minecraft:allium\"]}";

        public static void matchingAndDisplays() throws Exception {
            BreederRecipesTest.Checks.register();
            // Read the already-pinned flower tag without changing the flat compound pack.
            String directory = "tags/item";
            Path packs = Paths.get(Checks.class.getResource("/breeder/compound-packs").toURI());
            ResourceLocation tag = new ResourceLocation("rbcompound", "apiary_feed");
            LegacyDataPacks.Resource source = LegacyDataPacks.load(Collections.emptyList(), packs, directory).get(directory).get(tag);
            assertNotNull(source);
            // Use the existing projector without initializing unrelated FFD creative tabs in this unit fixture.
            Method project = RecipeItemTags.class.getDeclaredMethod("projected", Map.class, Map.class, Function.class, Predicate.class);
            project.setAccessible(true);
            RecipeItemTags tags = (RecipeItemTags) project.invoke(null, Collections.singletonMap(tag, Collections.singletonList(source)),
                    Collections.emptyMap(), (Function<ResourceLocation, ItemStack>) LegacyItemIds::resolveItem,
                    (Predicate<LegacyDataPacks.Resource>) layer -> false);
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(Collections.singletonMap(ID, recipe(parse(NESTED_FEED))), tags);
            BreederRecipes.Recipe rule = rule(snapshot);
            ItemStack orchid = red(2, 1), allium = red(2, 2), dandelion = new ItemStack(Blocks.YELLOW_FLOWER, 2);
            for (ItemStack allowed : new ItemStack[] {orchid, allium, dandelion}) {
                assertSame(rule, snapshot.find(new ItemStack(Items.COAL), allowed, new ItemStack(Items.CLAY_BALL),
                        new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD)));
            }
            // Poppy is subtracted, daisy fails the intersection, one orchid fails the amount gate.
            for (ItemStack denied : new ItemStack[] {red(2, 0), red(2, 8), red(1, 1), new ItemStack(Items.PAPER, 2)}) {
                assertFalse(denied.toString(), matches(rule, denied));
            }
            BreederDisplay row = row(snapshot);
            assertEquals(2, row.first.feed.amount);
            List<ItemStack> examples = row.first.feed.stacks();
            assertStacks(examples, orchid, allium, dandelion); // Allium appears in two branches, but only once in JEI.
            for (ItemStack example : examples) assertTrue(example.toString(), matches(rule, example));
        }

        public static void otherSlotsAndEmptySet() throws Exception {
            BreederRecipesTest.Checks.register();
            JsonObject recipe = recipe(parse("\"minecraft:allium\""));
            JsonObject parent = recipe.getAsJsonObject("parent1");
            parent.add("parent", parse("{\"neoforge:ingredient_type\":\"neoforge:difference\"," +
                    "\"base\":" + set("compound", "[\"minecraft:coal\",\"minecraft:charcoal\"]") + "," +
                    "\"subtracted\":" + set("intersection", "[\"minecraft:charcoal\"]") + "}"));
            recipe.add("optional", parse(set("intersection", "[" +
                    set("compound", "[\"minecraft:prismarine_shard\",\"minecraft:flint\"]") + ",\"minecraft:prismarine_shard\"]")));
            BreederRecipes.Snapshot snapshot = prepare(recipe);
            BreederRecipes.Recipe rule = rule(snapshot);
            ItemStack coal = new ItemStack(Items.COAL), charcoal = new ItemStack(Items.COAL, 1, 1);
            ItemStack clay = new ItemStack(Items.CLAY_BALL), allium = red(2, 2);
            ItemStack flint = new ItemStack(Items.FLINT), shard = new ItemStack(Items.PRISMARINE_SHARD);
            assertTrue(rule.matches(clay, flint, coal, allium, shard)); // Swapped parents, same recursive predicates.
            assertFalse(rule.matches(charcoal, allium, clay, flint, shard));
            assertFalse(rule.matches(coal, allium, clay, flint, flint));
            assertStacks(row(snapshot).first.jar.stacks(), coal);
            assertStacks(row(snapshot).extra.stacks(), shard);

            parent.add("feedItems", parse(set("intersection", "[" + set("compound", "[\"minecraft:allium\"]") + ",\"minecraft:poppy\"]")));
            BreederRecipes.Snapshot empty = prepare(recipe);
            assertFalse(matches(rule(empty), allium));
            assertFalse(matches(rule(empty), red(2, 0)));
            assertFalse(empty.displays().stream().anyMatch(row -> ID.equals(row.recipe)));
        }

        public static void compoundFields() throws Exception {
            BreederRecipesTest.Checks.register();
            JsonObject feed = parse(set("compound", "[" + set("compound", "[\"minecraft:blue_orchid\"]") + "]")).getAsJsonObject();
            feed.add("ingredients", parse("[" + set("intersection", "[\"minecraft:allium\"]") + "]"));
            JsonObject recipe = recipe(feed);
            BreederRecipes.Snapshot canonical = prepare(recipe);
            assertTrue(matches(rule(canonical), red(2, 1)));
            assertFalse(matches(rule(canonical), red(2, 2)));
            assertStacks(row(canonical).first.feed.stacks(), red(2, 1));

            feed.add("children", parse("[]")); // Rejected outer shape; a valid nested alias can take over.
            BreederRecipes.Snapshot alias = prepare(recipe);
            assertFalse(matches(rule(alias), red(2, 1)));
            assertTrue(matches(rule(alias), red(2, 2)));
            assertStacks(row(alias).first.feed.stacks(), red(2, 2));
        }

        public static void invalidDescendants() throws Exception {
            BreederRecipesTest.Checks.register();
            BreederRecipes.Snapshot active = prepare(recipe(parse("\"minecraft:blue_orchid\"")));
            BreederRecipes.publish(active);
            List<BreederDisplay> displays = active.displays();
            Map<ResourceLocation, JsonObject> batch = new LinkedHashMap<>();
            batch.put(ID, recipe(parse("\"minecraft:poppy\""))); // A valid replacement sorts before the invalid recipe.
            String[][] invalid = {
                    {"{\"neoforge:ingredient_type\":\"neoforge:unknown\",\"item\":\"minecraft:allium\"}", "Unsupported breeder ingredient: neoforge:unknown"},
                    {"{\"type\":\"neoforge:compound\",\"children\":[\"minecraft:allium\"]}", "expected a string neoforge:ingredient_type"},
                    {"{\"neoforge:ingredient_type\":{\"type\":\"neoforge:compound\"}}", "expected a string neoforge:ingredient_type"},
                    {"{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}", "Captured bee jar ingredients cannot be nested"},
                    {set("compound", "[]"), "compound children must be a non-empty array"},
                    {"[[\"minecraft:allium\"]]", "Expected a string for ingredient item ID"},
                    {"[\"#rbcompound:apiary_feed\"]", "Invalid ingredient item ID"},
                    {"\"rbnested:missing_item\"", "Unresolved item rbnested:missing_item"},
                    {"\"#rbnested:missing_tag\"", "Unknown item tag #rbnested:missing_tag"}
            };
            for (String[] entry : invalid) {
                String difference = "{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":\"minecraft:poppy\",\"subtracted\":" + entry[0] + "}";
                JsonObject feed = parse(set("compound", "[\"minecraft:allium\"," + set("intersection", "[" + difference + "]") + "]")).getAsJsonObject();
                feed.add("ingredients", parse("[\"minecraft:poppy\"]")); // No fallback from present, nonempty canonical children.
                batch.put(BAD, recipe(feed));
                IOException failure = assertThrows(IOException.class, () -> BreederRecipes.prepare(batch));
                String message = failure.getMessage();
                assertTrue(message, message.startsWith("Cannot decode breeder recipe " + BAD + ": Invalid breeder compound children[1]: "
                        + "Invalid breeder intersection children[0]: Invalid breeder difference subtracted: "));
                assertTrue(message, message.contains(entry[1]));
                assertSame(active, BreederRecipes.active());
                assertSame(displays, BreederRecipes.active().displays());
            }
            assertTrue(matches(rule(BreederRecipes.active()), red(2, 1)));
            assertFalse(matches(rule(BreederRecipes.active()), red(2, 0)));
        }

        public static void depthLimit() throws Exception {
            BreederRecipesTest.Checks.register();
            String tree = "[\"minecraft:allium\"]";
            for (int i = 0; i < 16; i++) tree = set(i % 2 == 0 ? "compound" : "intersection", "[" + tree + "]");
            BreederRecipes.Snapshot atLimit = prepare(recipe(parse(tree)));
            assertTrue(matches(rule(atLimit), red(2, 2)));
            assertStacks(row(atLimit).first.feed.stacks(), red(2, 2));
            BreederRecipes.publish(atLimit);
            JsonObject over = recipe(parse(set("compound", "[" + tree + "]")));
            IOException failure = assertThrows(IOException.class, () -> prepare(over));
            assertTrue(failure.getMessage(), failure.getMessage().contains("maximum set nesting depth of 16"));
            assertSame(atLimit, BreederRecipes.active());
        }

        private static String set(String operation, String children) {
            return "{\"neoforge:ingredient_type\":\"neoforge:" + operation + "\",\"children\":" + children + "}";
        }

        private static JsonElement parse(String json) { return new JsonParser().parse(json); }

        private static JsonObject recipe(JsonElement feed) {
            JsonObject recipe = parse("{\"type\":\"resourcefulbees:breeder\",\"time\":100," +
                    "\"parent1\":{\"parent\":\"minecraft:coal\",\"feedAmount\":2}," +
                    "\"parent2\":{\"parent\":\"minecraft:clay_ball\",\"feedItems\":\"minecraft:flint\"}," +
                    "\"optional\":\"minecraft:prismarine_shard\",\"outputs\":[{\"child\":{\"id\":\"minecraft:gold_nugget\"}}]}").getAsJsonObject();
            recipe.getAsJsonObject("parent1").add("feedItems", feed);
            return recipe;
        }

        private static BreederRecipes.Snapshot prepare(JsonObject recipe) throws IOException {
            return BreederRecipes.prepare(Collections.singletonMap(ID, recipe));
        }

        private static BreederRecipes.Recipe rule(BreederRecipes.Snapshot snapshot) {
            return snapshot.all().stream().filter(r -> ID.equals(r.id)).findFirst().orElseThrow(AssertionError::new);
        }

        private static BreederDisplay row(BreederRecipes.Snapshot snapshot) {
            return snapshot.displays().stream().filter(r -> ID.equals(r.recipe)).findFirst().orElseThrow(AssertionError::new);
        }

        private static boolean matches(BreederRecipes.Recipe rule, ItemStack feed) {
            return rule.matches(new ItemStack(Items.COAL), feed, new ItemStack(Items.CLAY_BALL),
                    new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD));
        }

        private static void assertStacks(List<ItemStack> examples, ItemStack... expected) {
            assertEquals(examples.toString(), expected.length, examples.size());
            for (ItemStack stack : expected) {
                assertTrue(stack.toString(), examples.stream().anyMatch(example -> ItemStack.areItemStacksEqual(example, stack)));
            }
        }

        private static ItemStack red(int count, int meta) { return new ItemStack(Blocks.RED_FLOWER, count, meta); }
    }
}
