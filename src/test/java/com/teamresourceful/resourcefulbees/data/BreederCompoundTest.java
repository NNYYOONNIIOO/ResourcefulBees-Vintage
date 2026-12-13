package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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

public final class BreederCompoundTest {
    @Test public void eachBranchAndOverlapCommitOnceWithOrdinaryFeedCost() throws Throwable { isolated("transaction"); }
    @Test public void acceptsAFlatAliasSingletonAndOtherIngredientPositions() throws Throwable { isolated("aliasAndFields"); }
    @Test public void rejectsUnsupportedAndMalformedChildrenWithoutPublishing() throws Throwable { isolated("rejects"); }

    private static void isolated(String method) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederCompoundTest.class.getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(method).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation ID = new ResourceLocation("rbcompound", "feed_union");
        private final LegacyDataPacks.Resource fixture;
        private final RecipeItemTags tags;
        private final BreederRecipes.Snapshot original;

        private Checks() throws Exception {
            BreederRecipesTest.Checks.register();
            Path packs = Paths.get(Checks.class.getResource("/breeder/compound-packs").toURI());
            String directory = "tags/item";
            LegacyDataPacks.Snapshot input = LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(directory), "recipe");
            fixture = input.winners("recipe").get(ID);
            assertNotNull(fixture);
            tags = RecipeItemTags.projected(input.layers(directory), Collections.emptyMap(), LegacyItemIds::resolveItem, layer -> false);
            BreederRecipes.load();
            original = BreederRecipes.active();
        }

        /** R65 red proof: require the archived remapped JAR, not any candidate classes. */
        public static void main(String[] args) throws Exception {
            assertEquals(1, args.length);
            Class<?> decoder = Class.forName("com.teamresourceful.resourcefulbees.breeder.BreederRecipeData");
            assertEquals(Paths.get(args[0]).toRealPath(), Paths.get(decoder.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath());
            Checks c = new Checks();
            assertEquals(20, c.original.all().size());
            IOException rejected = c.reject(c.fixture.object(), "Unsupported breeder ingredient:");
            assertTrue(rejected.getMessage(), rejected.getMessage().contains("neoforge:compound"));
            System.out.println("BASELINE_R65 " + rejected.getMessage());
            System.out.println("BASELINE_R65 active=unchanged recipes=20");
        }

        public static void transaction() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot recipe = c.prepare(c.fixture.object());
            assertEquals(c.original.all().size() + 1, recipe.all().size());
            BreederRecipes.publish(recipe);
            World world = new TestWorld();
            for (ItemStack feed : new ItemStack[] {red(5, 1), red(5, 2), red(5, 8), new ItemStack(Blocks.YELLOW_FLOWER, 5)}) {
                TileBreeder tile = seed(world, feed);
                NBTTagCompound before = tile.inventoryTag();
                tick(tile, 99);
                assertEquals("progress for " + feed, 99, tile.elapsed(0));
                assertEquals(before, tile.inventoryTag());
                tick(tile, 1);
                assertEquals(0, tile.elapsed(0));
                ItemStack remainder = feed.copy();
                remainder.shrink(2);
                // The overlap (oxeye daisy) still produces a single transaction, with the same feed cost.
                TileBreeder expected = seed(world, remainder);
                expected.items().setStackInSlot(4, new ItemStack(Items.FLINT, 3));
                expected.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 2));
                expected.items().setStackInSlot(11, new ItemStack(Items.GOLD_NUGGET));
                expected.items().setStackInSlot(12, new ItemStack(Items.GLASS_BOTTLE, 2));
                assertEquals("committed inventory for " + feed, expected.inventoryTag(), tile.inventoryTag());
            }
            for (ItemStack feed : new ItemStack[] {red(5, 0), red(1, 1)}) {
                TileBreeder tile = seed(world, feed);
                NBTTagCompound before = tile.inventoryTag();
                tick(tile, 100);
                assertEquals(0, tile.end(0));
                assertEquals(0, tile.elapsed(0));
                assertEquals(before, tile.inventoryTag());
            }
        }

        public static void aliasAndFields() throws Exception {
            Checks c = new Checks();
            JsonObject data = c.fixture.object();
            JsonObject feed = feed(data);
            feed.add("ingredients", feed.remove("children"));
            BreederRecipes.Recipe alias = rule(c.prepare(data));
            assertTrue(matches(alias, red(2, 2)));
            for (String shape : new String[] {"[]", "null", "{}", "true", "\"minecraft:allium\""}) {
                feed.add("children", new JsonParser().parse(shape));
                assertTrue("alias fallback for " + shape, matches(rule(c.prepare(data)), red(2, 2)));
            }
            feed.add("children", new JsonParser().parse("[\"minecraft:allium\"]"));
            data.getAsJsonObject("parent1").add("parent", compound("[\"minecraft:coal\",\"minecraft:stick\"]"));
            data.add("optional", compound("[\"minecraft:prismarine_shard\",\"minecraft:iron_ingot\"]"));
            BreederRecipes.Recipe singleton = rule(c.prepare(data));
            ItemStack parent = new ItemStack(Items.STICK), mate = new ItemStack(Items.CLAY_BALL);
            ItemStack flint = new ItemStack(Items.FLINT), optional = new ItemStack(Items.IRON_INGOT);
            assertTrue(singleton.matches(parent, red(2, 2), mate, flint, optional));
            assertFalse(singleton.matches(parent, red(2, 1), mate, flint, optional));
            assertFalse(singleton.matches(parent, red(2, 2), mate, flint, new ItemStack(Items.GOLD_INGOT)));
        }

        public static void rejects() throws Exception {
            Checks c = new Checks();
            JsonObject data = c.fixture.object();
            JsonObject feed = feed(data);
            feed.remove("children");
            c.reject(data, "compound children must be a non-empty array");
            for (String invalid : new String[] {"[]", "null", "{}", "\"minecraft:allium\""}) {
                feed.add("children", new JsonParser().parse(invalid));
                c.reject(data, "compound children must be a non-empty array");
            }
            feed.remove("children");
            feed.add("ingredients", new JsonParser().parse("[]"));
            c.reject(data, "compound ingredients must be a non-empty array");
            feed.add("ingredients", new JsonParser().parse("[\"minecraft:poppy\"]"));
            // A present nonempty primary that we cannot represent must not silently use the alias.
            // Validate every child at preparation, even after a valid first option.
            for (String invalid : new String[] {"null", "true", "[]", "\"rbcompound:missing_item\"", "\"#rbcompound:missing_tag\"",
                    "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}"}) {
                feed.add("children", new JsonParser().parse("[\"minecraft:allium\"," + invalid + "]"));
                c.reject(data, "Invalid breeder compound children[1]:");
            }

            JsonObject nested = compound("[\"minecraft:allium\",{\"neoforge:ingredient_type\":\"rbcompound:unknown\"}]");
            feed.add("children", new JsonParser().parse("[\"minecraft:allium\"," + nested + "]"));
            c.reject(data, "Invalid breeder compound children[1]: Invalid breeder compound children[1]: "
                    + "Unsupported breeder ingredient: rbcompound:unknown");
        }

        private IOException reject(JsonObject data, String reason) {
            IOException error = assertThrows(IOException.class, () -> prepare(data));
            assertTrue(error.getMessage(), error.getMessage().startsWith("Cannot decode breeder recipe " + ID + ": "));
            assertTrue(error.getMessage(), error.getMessage().contains(reason));
            assertSame(original, BreederRecipes.active());
            return error;
        }

        private BreederRecipes.Snapshot prepare(JsonObject data) throws IOException {
            return BreederRecipes.prepare(Collections.singletonMap(ID, data), tags);
        }

        private static BreederRecipes.Recipe rule(BreederRecipes.Snapshot recipe) {
            return recipe.all().stream().filter(r -> ID.equals(r.id)).findFirst().get();
        }

        private static boolean matches(BreederRecipes.Recipe recipe, ItemStack feed) {
            return recipe.matches(new ItemStack(Items.COAL), feed, new ItemStack(Items.CLAY_BALL),
                    new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD));
        }

        private static JsonObject feed(JsonObject data) { return data.getAsJsonObject("parent1").getAsJsonObject("feedItems"); }

        private static JsonObject compound(String children) {
            JsonObject term = new JsonObject();
            term.addProperty("neoforge:ingredient_type", "neoforge:compound");
            term.add("children", new JsonParser().parse(children));
            return term;
        }

        private static ItemStack red(int amount, int metadata) { return new ItemStack(Blocks.RED_FLOWER, amount, metadata); }

        private static TileBreeder seed(World world, ItemStack feed) {
            TileBreeder tile = new TileBreeder();
            tile.setWorld(world);
            tile.items().setStackInSlot(1, new ItemStack(Items.COAL));
            tile.items().setStackInSlot(2, feed.copy());
            tile.items().setStackInSlot(3, new ItemStack(Items.CLAY_BALL));
            tile.items().setStackInSlot(4, new ItemStack(Items.FLINT, 4));
            tile.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 3));
            return tile;
        }

        private static void tick(TileBreeder tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }
    }

    private static final class TestWorld extends World {
        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-compound"),
                    new WorldProviderSurface(), new Profiler(), false);
        }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
