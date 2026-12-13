package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipesTest;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

import static org.junit.Assert.*;

public final class BreederIntersectionTest {
    @Test public void requiresAllThreeTermsAndOnlyConsumesTheCommonMember() throws Throwable { isolated("transaction"); }
    @Test public void supportsOneChildAndDisjointSetsWithoutFalsePreview() throws Throwable { isolated("flatEdges"); }
    @Test public void malformedOrNestedChildrenDoNotPublish() throws Throwable { isolated("rejectsChildren"); }

    private static void isolated(String method) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederIntersectionTest.class.getClassLoader()).getURLs(), null)) {
            Thread current = Thread.currentThread();
            ClassLoader previous = current.getContextClassLoader();
            current.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(method).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                current.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation ID = new ResourceLocation("rbintersection", "approved_feed");
        private final RecipeItemTags tags;
        private final LegacyDataPacks.Resource recipe;

        private Checks() throws Exception {
            BreederRecipesTest.Checks.register();
            Path packs = Paths.get(Checks.class.getResource("/breeder/intersection-packs").toURI());
            String itemTags = "tags/item";
            LegacyDataPacks.Snapshot inputs = LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(itemTags), "recipe");
            recipe = inputs.winners("recipe").get(ID);
            assertNotNull(recipe);
            tags = RecipeItemTags.projected(inputs.layers(itemTags), Collections.emptyMap(), LegacyItemIds::resolveItem, layer -> false);
        }

        /** Explicit archived R63 red lane. The old JAR must own the decoder, not test classes or an overlay. */
        public static void main(String[] args) throws Exception {
            assertEquals(1, args.length);
            Class<?> decoder = Class.forName("com.teamresourceful.resourcefulbees.breeder.BreederRecipeData");
            assertEquals(Paths.get(args[0]).toRealPath(), Paths.get(decoder.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath());
            Checks c = new Checks();
            BreederRecipes.load();
            BreederRecipes.Snapshot original = BreederRecipes.active();
            assertEquals(20, original.all().size());
            IOException failure = c.expectRejected(c.recipe.object(), original, "Unsupported breeder ingredient:");
            assertTrue(failure.getMessage(), failure.getMessage().contains("neoforge:intersection"));
            System.out.println("BASELINE_R63 " + failure.getMessage());
            System.out.println("BASELINE_R63 active=unchanged recipes=20");
        }

        public static void transaction() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot snapshot = c.prepare(c.recipe.object());
            assertEquals(21, snapshot.all().size());
            BreederRecipes.publish(snapshot);
            assertOrchidPreview(snapshot);
            World world = new TestWorld();
            TileBreeder allowed = seed(world, red(5, 1));
            NBTTagCompound before = allowed.inventoryTag();
            tick(allowed, 99);
            assertEquals(99, allowed.elapsed(0));
            assertEquals(100, allowed.end(0));
            assertEquals(before, allowed.inventoryTag());
            tick(allowed, 1);
            assertEquals(0, allowed.elapsed(0));
            for (int slot = 0; slot < TileBreeder.SLOTS; slot++) {
                ItemStack expected;
                switch (slot) {
                    case 1: expected = new ItemStack(Items.COAL); break;
                    case 2: expected = red(3, 1); break;
                    case 3: expected = new ItemStack(Items.CLAY_BALL); break;
                    case 4: expected = new ItemStack(Items.FLINT, 3); break;
                    case 5: expected = new ItemStack(Items.PRISMARINE_SHARD, 2); break;
                    case 11: expected = new ItemStack(Items.EMERALD); break;
                    case 12: expected = new ItemStack(Items.GLASS_BOTTLE, 2); break;
                    default: expected = ItemStack.EMPTY;
                }
                assertStack(expected, allowed.items().getStackInSlot(slot));
            }
            for (ItemStack feed : new ItemStack[] {red(5, 0), red(5, 8), new ItemStack(Blocks.YELLOW_FLOWER, 5), red(1, 1)}) {
                TileBreeder denied = seed(world, feed);
                NBTTagCompound inventory = denied.inventoryTag();
                tick(denied, 100);
                assertEquals("timer on rejected feed " + feed, 0, denied.end(0));
                assertEquals(0, denied.elapsed(0));
                assertEquals(inventory, denied.inventoryTag());
            }
        }

        public static void flatEdges() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot one = c.children("[\"minecraft:blue_orchid\"]");
            assertOrchidPreview(one);
            assertTrue(matches(rule(one), red(2, 1)));
            assertFalse(matches(rule(one), red(5, 0)));
            // Do not reject a structurally valid empty result, or silently widen it to one of its terms.
            BreederRecipes.Snapshot disjoint = c.children("[\"minecraft:poppy\",\"minecraft:blue_orchid\"]");
            assertFalse(matches(rule(disjoint), red(5, 0)));
            assertFalse(matches(rule(disjoint), red(5, 1)));
            assertFalse(disjoint.displays().stream().anyMatch(row -> ID.equals(row.recipe)));
            // No first-child special case: a flat direct ID can also constrain a tag or an item array.
            BreederRecipes.Snapshot mixed = c.children("[\"minecraft:blue_orchid\",\"#rbintersection:apiary_stock\",[\"minecraft:blue_orchid\",\"minecraft:poppy\"]]");
            assertOrchidPreview(mixed);
        }

        public static void rejectsChildren() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot original = c.prepare(c.recipe.object());
            BreederRecipes.publish(original);
            JsonObject missing = c.recipe.object();
            intersection(missing).remove("children");
            c.expectRejected(missing, original, "intersection children must be a non-empty array");
            for (String list : new String[] {"null", "\"minecraft:poppy\"", "[]", "{}"}) {
                JsonObject changed = c.recipe.object();
                intersection(changed).add("children", new JsonParser().parse(list));
                c.expectRejected(changed, original, "intersection children must be a non-empty array");
            }
            for (String child : new String[] {"null", "[]", "true", "\"rbintersection:missing_item\"",
                    "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}"}) {
                JsonObject changed = c.recipe.object();
                intersection(changed).add("children", new JsonParser().parse("[\"minecraft:blue_orchid\"," + child + "]"));
                c.expectRejected(changed, original, "Invalid breeder intersection children[1]:");
            }

            JsonObject changed = c.recipe.object();
            intersection(changed).add("children", new JsonParser().parse("[\"minecraft:blue_orchid\","
                    + "{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[\"minecraft:blue_orchid\","
                    + "{\"neoforge:ingredient_type\":\"rbintersection:unknown\"}]}]"));
            c.expectRejected(changed, original, "Invalid breeder intersection children[1]: Invalid breeder intersection children[1]: "
                    + "Unsupported breeder ingredient: rbintersection:unknown");
        }

        private IOException expectRejected(JsonObject json, BreederRecipes.Snapshot active, String reason) {
            IOException failure = assertThrows(IOException.class, () -> prepare(json));
            assertTrue(failure.getMessage(), failure.getMessage().startsWith("Cannot decode breeder recipe " + ID + ": "));
            assertTrue(failure.getMessage(), failure.getMessage().contains(reason));
            assertSame(active, BreederRecipes.active());
            return failure;
        }

        private BreederRecipes.Snapshot prepare(JsonObject json) throws IOException {
            return BreederRecipes.prepare(Collections.singletonMap(ID, json), tags);
        }

        private BreederRecipes.Snapshot children(String json) throws IOException {
            JsonObject data = recipe.object();
            intersection(data).add("children", new JsonParser().parse(json));
            return prepare(data);
        }

        private static JsonObject intersection(JsonObject json) {
            return json.getAsJsonObject("parent1").getAsJsonObject("feedItems");
        }

        private static BreederRecipes.Recipe rule(BreederRecipes.Snapshot snapshot) {
            return snapshot.all().stream().filter(r -> ID.equals(r.id)).findFirst().get();
        }

        private static boolean matches(BreederRecipes.Recipe recipe, ItemStack flower) {
            return recipe.matches(new ItemStack(Items.COAL), flower, new ItemStack(Items.CLAY_BALL),
                    new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD));
        }

        private static void assertOrchidPreview(BreederRecipes.Snapshot snapshot) {
            BreederDisplay row = snapshot.displays().stream().filter(d -> ID.equals(d.recipe)).findFirst().get();
            assertEquals(2, row.first.feed.amount);
            assertEquals(1, row.first.feed.stacks().size());
            assertStack(red(2, 1), row.first.feed.stacks().get(0));
            assertStack(new ItemStack(Items.GLASS_BOTTLE, 2), row.first.returnItem());
        }

        private static ItemStack red(int amount, int metadata) { return new ItemStack(Blocks.RED_FLOWER, amount, metadata); }

        private static TileBreeder seed(World world, ItemStack feed) {
            TileBreeder tile = new TileBreeder();
            tile.setWorld(world);
            tile.items().setStackInSlot(1, new ItemStack(Items.COAL));
            tile.items().setStackInSlot(2, feed);
            tile.items().setStackInSlot(3, new ItemStack(Items.CLAY_BALL));
            tile.items().setStackInSlot(4, new ItemStack(Items.FLINT, 4));
            tile.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 3));
            return tile;
        }

        private static void tick(TileBreeder tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }

        private static void assertStack(ItemStack expected, ItemStack actual) {
            assertTrue("expected " + expected + " but saw " + actual, ItemStack.areItemStacksEqual(expected, actual));
        }
    }

    private static final class TestWorld extends World {
        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-intersection"),
                    new WorldProviderSurface(), new Profiler(), false);
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
