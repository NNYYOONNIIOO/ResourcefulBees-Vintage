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

public final class BreederDifferenceTest {
    @Test public void loadsTagsAndOnlyConsumesAllowedFeed() throws Throwable { check("transaction"); }
    @Test public void projectsFlatItemAndArrayOperandsExactly() throws Throwable { check("flatOperands"); }
    @Test public void rejectsUnsupportedOperandsWithoutPublishing() throws Throwable { check("rejectsOperands"); }

    private static void check(String name) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederDifferenceTest.class.getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(name).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation ID = new ResourceLocation("rbdifference", "flower_exclusions");
        private static final String TAGS = "tags/item";
        private static final String RECIPES = "recipe";

        private final RecipeItemTags tags;
        private final LegacyDataPacks.Resource file;

        private Checks() throws Exception {
            BreederRecipesTest.Checks.register();
            Path packs = Paths.get(Checks.class.getResource("/breeder/difference-packs").toURI());
            LegacyDataPacks.Snapshot inputs = LegacyDataPacks.scan(Collections.emptyList(), packs, Collections.singleton(TAGS), RECIPES);
            file = inputs.winners(RECIPES).get(ID);
            assertNotNull("authored recipe must be indexed as a world pack", file);
            // Use the real layered resolver, without bootstrapping unrelated FFD item/creative-tab defaults in this MCP JVM.
            tags = RecipeItemTags.projected(inputs.layers(TAGS), Collections.emptyMap(), LegacyItemIds::resolveItem, layer -> false);
        }

        // The runner calls only this mode against the archived unpatched production JAR.
        public static void main(String[] args) throws Exception {
            assertEquals(1, args.length);
            Class<?> decoder = Class.forName("com.teamresourceful.resourcefulbees.breeder.BreederRecipeData");
            assertEquals(Paths.get(args[0]).toRealPath(), Paths.get(decoder.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath());
            Checks c = new Checks();
            BreederRecipes.load();
            c.expectFailure(c.file.object(), BreederRecipes.active(), "Unsupported breeder ingredient:");
            System.out.println("BASELINE_R62 bundle=20 pack=rbdifference:flower_exclusions rejected=unsupported-ingredient active=unchanged");
        }

        public static void transaction() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot recipe = c.prepare(c.file.object());
            assertEquals("bundled recipes plus the authored recipe", 21, recipe.all().size());
            BreederRecipes.publish(recipe);
            BreederDisplay row = recipe.displays().stream().filter(display -> ID.equals(display.recipe)).findFirst().get();
            assertEquals(2, row.first.feed.amount);
            assertEquals(1, row.first.feed.stacks().size());
            assertStack(flower(2, 1), row.first.feed.stacks().get(0)); // Blue orchid; poppy is the same legacy item at meta 0.
            assertStack(new ItemStack(Items.GLASS_BOTTLE, 2), row.first.returnItem());

            TestWorld world = new TestWorld();
            TileBreeder allowed = seed(world, flower(5, 1));
            ItemStack[] expected = slots(allowed);
            NBTTagCompound original = allowed.inventoryTag();
            tick(allowed, 99);
            assertEquals(99, allowed.elapsed(0));
            assertEquals(100, allowed.end(0));
            assertEquals(original, allowed.inventoryTag());
            tick(allowed, 1);
            expected[2].shrink(2);
            expected[4].shrink(1);
            expected[5].shrink(1);
            expected[11] = new ItemStack(Items.DIAMOND);
            expected[12] = new ItemStack(Items.GLASS_BOTTLE, 2);
            assertEquals(0, allowed.elapsed(0));
            assertSlots(expected, allowed);

            // Both excluded members, a non-member, and a permitted member below the quantity gate.
            for (ItemStack feed : new ItemStack[] {flower(5, 0), flower(5, 8), new ItemStack(Blocks.YELLOW_FLOWER, 5), flower(1, 1)}) {
                TileBreeder denied = seed(world, feed);
                ItemStack[] deniedBefore = slots(denied);
                NBTTagCompound deniedTag = denied.inventoryTag();
                tick(denied, 100);
                assertEquals(0, denied.end(0));
                assertEquals(0, denied.elapsed(0));
                assertSlots(deniedBefore, denied);
                assertEquals(deniedTag, denied.inventoryTag());
            }
        }

        public static void flatOperands() throws Exception {
            Checks c = new Checks();
            for (String base : new String[] {"\"minecraft:blue_orchid\"", "[\"minecraft:poppy\",\"minecraft:blue_orchid\"]"}) {
                JsonObject json = c.file.object();
                difference(json).add("base", new JsonParser().parse(base));
                difference(json).add("subtracted", new JsonParser().parse("[\"minecraft:poppy\"]"));
                BreederRecipes.Recipe recipe = c.prepare(json).all().stream().filter(r -> ID.equals(r.id)).findFirst().get();
                assertTrue(matches(recipe, flower(2, 1)));
                assertFalse(matches(recipe, flower(2, 0)));
                assertFalse(matches(recipe, ItemStack.EMPTY));
            }
        }

        public static void rejectsOperands() throws Exception {
            Checks c = new Checks();
            BreederRecipes.Snapshot accepted = c.prepare(c.file.object());
            BreederRecipes.publish(accepted);
            JsonObject missing = c.file.object();
            difference(missing).remove("base");
            c.expectFailure(missing, accepted, "Invalid breeder difference base:");
            rejectSubtracted(c, accepted, "\"#rbdifference:unknown\"", "Unknown item tag #rbdifference:unknown");
            rejectSubtracted(c, accepted, "[]", "Empty breeder ingredient");
            rejectSubtracted(c, accepted, "{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}", "Invalid breeder difference subtracted:");
        }

        private static void rejectSubtracted(Checks c, BreederRecipes.Snapshot accepted, String value, String reason) throws Exception {
            JsonObject invalid = c.file.object();
            difference(invalid).add("subtracted", new JsonParser().parse(value));
            c.expectFailure(invalid, accepted, reason);
        }

        private BreederRecipes.Snapshot prepare(JsonObject json) throws IOException {
            return BreederRecipes.prepare(Collections.singletonMap(ID, json), tags);
        }

        private void expectFailure(JsonObject json, BreederRecipes.Snapshot active, String reason) throws Exception {
            IOException failure = assertThrows(IOException.class, () -> prepare(json));
            assertTrue(failure.getMessage(), failure.getMessage().startsWith("Cannot decode breeder recipe " + ID + ": "));
            assertTrue(failure.getMessage(), failure.getMessage().contains(reason));
            assertSame(active, BreederRecipes.active());
            if (reason.startsWith("Unsupported breeder ingredient")) assertEquals(20, active.all().size());
        }

        private static JsonObject difference(JsonObject json) {
            return json.getAsJsonObject("parent1").getAsJsonObject("feedItems");
        }

        private static boolean matches(BreederRecipes.Recipe rule, ItemStack feed) {
            return rule.matches(new ItemStack(Items.COAL), feed, new ItemStack(Items.CLAY_BALL), new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD));
        }

        private static TileBreeder seed(World world, ItemStack feed) {
            TileBreeder tile = new TileBreeder();
            tile.setWorld(world);
            ItemStack[] inputs = {ItemStack.EMPTY, new ItemStack(Items.COAL), feed, new ItemStack(Items.CLAY_BALL),
                    new ItemStack(Items.FLINT, 4), new ItemStack(Items.PRISMARINE_SHARD, 3)};
            for (int i = 0; i < inputs.length; i++) tile.items().setStackInSlot(i, inputs[i]);
            return tile;
        }

        private static ItemStack flower(int count, int meta) { return new ItemStack(Blocks.RED_FLOWER, count, meta); }
        private static void tick(TileBreeder tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }

        private static ItemStack[] slots(TileBreeder tile) {
            ItemStack[] stacks = new ItemStack[TileBreeder.SLOTS];
            for (int i = 0; i < stacks.length; i++) stacks[i] = tile.items().getStackInSlot(i).copy();
            return stacks;
        }

        private static void assertSlots(ItemStack[] expected, TileBreeder tile) {
            for (int i = 0; i < expected.length; i++) assertStack(expected[i], tile.items().getStackInSlot(i));
        }

        private static void assertStack(ItemStack expected, ItemStack actual) {
            assertTrue("expected " + expected + " but saw " + actual, ItemStack.areItemStacksEqual(expected, actual));
        }
    }

    private static final class TestWorld extends World {
        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-difference"),
                    new WorldProviderSurface(), new Profiler(), false);
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
