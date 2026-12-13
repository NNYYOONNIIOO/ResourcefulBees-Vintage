package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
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
import net.minecraftforge.fml.common.FMLLog;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public final class BreederFeedAmountTest {
    @Test public void decodesAndMatchesSignedQuantitiesWithoutBreakingTheDisplaySnapshot() throws Throwable {
        check("codec");
    }

    @Test public void ticksLegalAmountsAndCommitsSplitReturns() throws Throwable {
        check("legal");
    }

    @Test public void rollsBackInvalidFeedOnceWithoutDisablingOtherRows() throws Throwable {
        check("invalid");
    }

    private static void check(String scenario) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederFeedAmountTest.class.getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(scenario).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation WINNER = id(2);
        private static final ResourceLocation FALLBACK = id(0);

        public static void codec() throws Exception {
            BreederRecipesTest.Checks.register();
            String[] inputs = {"", "null", "0", "-1", "-2147483648", "64", "65", "130", "2.75", "-1.75", "-0.75",
                    "1.2e2", "2147483648", "-2147483649", "4294967297.5", "false", "\"12\"", "[]"};
            int[] decoded = {1, 1, 0, -1, Integer.MIN_VALUE, 64, 65, 130, 2, -1, 0, 120,
                    Integer.MIN_VALUE, Integer.MAX_VALUE, 1, 1, 1, 1};
            Map<ResourceLocation, JsonObject> json = new LinkedHashMap<>();
            for (int i = 0; i < inputs.length; i++) {
                JsonObject row = recipe(inputs[i]);
                if (decoded[i] == 0) row.getAsJsonObject("parent1").remove("returnItem");
                json.put(id(i), row);
            }
            BreederRecipes.Snapshot snapshot = BreederRecipes.prepare(json);
            ItemStack jar = new ItemStack(BeeContainers.jar()), flint = new ItemStack(Items.FLINT, 2);
            ItemStack extra = new ItemStack(Items.PRISMARINE_SHARD);
            for (int i = 0; i < inputs.length; i++) {
                ResourceLocation id = id(i);
                BreederRecipes.Recipe recipe = snapshot.all().stream().filter(value -> value.id.equals(id))
                        .findFirst().orElseThrow(AssertionError::new);
                int amount = decoded[i];
                String label = inputs[i];
                assertEquals(label, amount, recipe.first.amount);
                ItemStack enough = new ItemStack(Items.PAPER, Math.max(1, amount));
                assertTrue(label, recipe.matches(jar, enough, jar, flint, extra));
                assertTrue(label, recipe.matches(jar, flint, jar, enough, extra));
                assertFalse(label, recipe.matches(jar, ItemStack.EMPTY, jar, flint, extra));
                assertFalse(label, recipe.matches(jar, new ItemStack(Items.STICK, Math.max(1, amount)), jar, flint, extra));
                if (amount > 1) assertFalse(label, recipe.matches(jar, new ItemStack(Items.PAPER, amount - 1), jar, flint, extra));
                BreederDisplay display = snapshot.displays().stream().filter(row -> id.equals(row.recipe)).findFirst().orElse(null);
                if (amount < 0 || amount > 64) assertNull(label, display);
                else {
                    assertNotNull(label, display);
                    assertEquals(label, amount, display.first.feed.amount);
                    assertEquals(label, 1, display.first.feed.stacks().size());
                    assertTrue(label, ItemStack.areItemStacksEqual(enough, display.first.feed.stacks().get(0)));
                    assertEquals(label, amount, display.first.returnItem().getCount());
                }
            }
        }

        public static void legal() throws Exception {
            BreederRecipesTest.Checks.register();
            TestWorld world = new TestWorld();
            assertCommit(world, "", 3, 1, 1);
            assertCommit(world, "null", 3, 1, 1);
            assertCommit(world, "2.75", 3, 2, 2);
            assertCommit(world, "-0.75", 3, 0);
            assertCommit(world, "0", 3, 0);
            assertCommit(world, "64", 64, 64, 64);
            assertCommit(world, "65", 65, 65, 64, 1);
            assertCommit(world, "130", 131, 130, 64, 64, 2);

            TileBreeder normalInsertion = loaded(world, "65", true, 0);
            ItemStack remainder = normalInsertion.items().insertItem(2, new ItemStack(Items.PAPER, 66), false);
            assertEquals(2, remainder.getCount());
            assertEquals(64, normalInsertion.items().getStackInSlot(2).getCount());
            ItemStack[] before = snapshot(normalInsertion);
            tick(normalInsertion, 100);
            assertEquals(0, normalInsertion.end(0));
            assertSlots(before, normalInsertion);
        }

        public static void invalid() throws Exception {
            BreederRecipesTest.Checks.register();
            TestWorld world = new TestWorld();
            Logger logger = (Logger) FMLLog.log;
            List<String> warnings = new ArrayList<>();
            AbstractAppender capture = new AbstractAppender("BreederFeedAmountTest", null, null) {
                @Override public void append(LogEvent event) {
                    if (Level.WARN.equals(event.getLevel())) warnings.add(event.getMessage().getFormattedMessage());
                }
            };
            Level previous = logger.getLevel();
            capture.start();
            logger.addAppender(capture);
            logger.setLevel(Level.WARN);
            try {
                TileBreeder negative = loaded(world, "-1.75", true, 3, 2, true);
                ItemStack[] input = snapshot(negative);
                List<BreederRecipes.Recipe> matching = new ArrayList<>();
                for (BreederRecipes.Recipe rule : BreederRecipes.all()) {
                    if (rule.matches(input[1], input[2], input[3], input[4], input[5])) matching.add(rule);
                }
                assertEquals(2, matching.size());
                assertEquals(WINNER, matching.get(0).id); // No fallback to the lower-priority positive amount.
                assertEquals(FALLBACK, matching.get(1).id);
                // A full child buffer short-circuits before invalid feed extraction.
                for (int i = TileBreeder.OUTPUT_START; i < TileBreeder.SLOTS; i++) {
                    negative.items().setStackInSlot(i, new ItemStack(Blocks.COBBLESTONE, 64));
                }
                assertRollback(negative, 100);
                assertTrue(warnings.toString(), warnings.isEmpty());
                negative.items().setStackInSlot(TileBreeder.OUTPUT_START, new ItemStack(Items.EMERALD, 2));
                assertRollback(negative, 300);
                assertWarning(warnings, "negative feedAmount -1", 2);
                assertRollback(seed(world, 3), 100); // Another tile shares the same decoded rule.
                assertEquals(1, warnings.size());
                warnings.clear();

                TileBreeder zeroReturn = loaded(world, "0", true, 3);
                assertTrue(BreederRecipes.active().displays().stream().noneMatch(row -> WINNER.equals(row.recipe)));
                // The first row reaches the invalid return; the second must tick and commit.
                int row = TileBreeder.start(1);
                ItemStack[] before = snapshot(zeroReturn);
                zeroReturn.items().setStackInSlot(row, jar());
                zeroReturn.items().setStackInSlot(row + 1, new ItemStack(Items.SUGAR, 3));
                zeroReturn.items().setStackInSlot(row + 2, jar());
                zeroReturn.items().setStackInSlot(row + 3, new ItemStack(Items.FLINT, 3));
                zeroReturn.items().setStackInSlot(row + 4, new ItemStack(Items.PRISMARINE_SHARD));
                before[row] = before[row + 2] = jar();
                before[row + 1] = new ItemStack(Items.SUGAR, 2);
                before[row + 3] = new ItemStack(Items.FLINT);
                before[11] = new ItemStack(Items.EMERALD, 3);
                before[12] = new ItemStack(Items.GLASS_BOTTLE, 2);
                tick(zeroReturn, 100);
                assertSlots(before, zeroReturn);
                assertRollback(zeroReturn, 200);
                assertWarning(warnings, "feedAmount 0 with a returnItem", 2);
                warnings.clear();

                // 26.3 checks both extractions before delivering either return. Verify the
                // reported reason and rollback when both preconditions would fail.
                TileBreeder both = loaded(world, "0", true, 3, -2, false);
                assertRollback(both, 200);
                assertWarning(warnings, "negative feedAmount -2", 4);
                warnings.clear();

                // No diagnostics on merely decoding, matching, or staging a capacity failure.
                TileBreeder blockedReturn = loaded(world, "65", true, 66);
                blockedReturn.items().setStackInSlot(12, new ItemStack(Items.DYE, 63, 15));
                for (int i = 13; i < TileBreeder.SLOTS; i++) {
                    blockedReturn.items().setStackInSlot(i, new ItemStack(Blocks.COBBLESTONE, 64));
                }
                assertRollback(blockedReturn, 100);
                assertTrue(warnings.toString(), warnings.isEmpty());
            } finally {
                logger.removeAppender(capture);
                logger.setLevel(previous);
                capture.stop();
            }
        }

        private static void assertWarning(List<String> warnings, String reason, int slot) {
            assertEquals(warnings.toString(), 1, warnings.size());
            String warning = warnings.get(0);
            assertTrue(warning, warning.contains(WINNER.toString()) && warning.contains(TestWorld.POS.toString())
                    && warning.contains("feed slot " + slot) && warning.contains(reason) && warning.contains("inventory unchanged"));
        }

        private static void assertCommit(TestWorld world, String raw, int supplied, int taken, int... returned) throws Exception {
            TileBreeder tile = loaded(world, raw, returned.length > 0, supplied);
            ItemStack[] expected = snapshot(tile);
            tick(tile, 99);
            assertSlots(expected, tile);
            expected[2] = supplied == taken ? ItemStack.EMPTY : new ItemStack(Items.PAPER, supplied - taken);
            expected[4] = new ItemStack(Items.FLINT);
            expected[5] = ItemStack.EMPTY;
            expected[11] = new ItemStack(Items.EMERALD, 3);
            int slot = 12;
            for (int count : returned) expected[slot++] = new ItemStack(Items.DYE, count, 15);
            expected[slot] = new ItemStack(Items.GLASS_BOTTLE, 2);
            tick(tile, 1);
            assertSlots(expected, tile);
        }

        private static void assertRollback(TileBreeder tile, int ticks) {
            ItemStack[] before = snapshot(tile);
            tick(tile, ticks);
            assertEquals("Rejected transaction must leave the matched rule active", 100, tile.end(0));
            assertEquals(0, tile.elapsed(0));
            assertSlots(before, tile);
        }

        private static TileBreeder loaded(TestWorld world, String raw, boolean returns, int supplied) throws Exception {
            return loaded(world, raw, returns, supplied, 2, false);
        }

        private static TileBreeder loaded(TestWorld world, String raw, boolean returns, int supplied, int second,
                                          boolean includeFallback) throws Exception {
            JsonObject json = recipe(raw);
            // Two distinguishable return stacks let us assert capacity and insertion order.
            json.getAsJsonObject("parent2").addProperty("feedAmount", second);
            json.getAsJsonObject("parent2").addProperty("returnItem", "minecraft:glass_bottle");
            if (returns) json.getAsJsonObject("parent1").addProperty("returnItem", "minecraft:bone_meal");
            else json.getAsJsonObject("parent1").remove("returnItem");
            JsonObject other = recipe("1");
            other.getAsJsonObject("parent1").addProperty("feedItems", "minecraft:sugar");
            other.getAsJsonObject("parent1").remove("returnItem");
            other.getAsJsonObject("parent2").addProperty("returnItem", "minecraft:glass_bottle");
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(WINNER, json);
            pack.put(id(1), other);
            if (includeFallback) pack.put(FALLBACK, recipe("1"));
            // Give the test rule precedence over a legal fallback despite its earlier file name.
            Comparator<ResourceLocation> priority = Comparator.comparingInt((ResourceLocation id) -> WINNER.equals(id) ? -1 : 0)
                    .thenComparing(LegacyRecipeOrder.FILE_ORDER);
            BreederRecipes.publish(BreederRecipes.prepare(pack, RecipeItemTags.none(), priority));
            return seed(world, supplied);
        }

        private static TileBreeder seed(TestWorld world, int supplied) {
            TileBreeder tile = new TileBreeder();
            tile.setWorld(world);
            tile.setPos(TestWorld.POS);
            tile.items().setStackInSlot(1, jar());
            tile.items().setStackInSlot(2, supplied == 0 ? ItemStack.EMPTY : new ItemStack(Items.PAPER, supplied));
            tile.items().setStackInSlot(3, jar());
            tile.items().setStackInSlot(4, new ItemStack(Items.FLINT, 3));
            tile.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD));
            tile.items().setStackInSlot(11, new ItemStack(Items.EMERALD, 2));
            return tile;
        }

        private static ItemStack jar() { return new ItemStack(BeeContainers.jar()).setStackDisplayName("Parent jar"); }

        private static ItemStack[] snapshot(TileBreeder tile) {
            ItemStack[] slots = new ItemStack[TileBreeder.SLOTS];
            for (int i = 0; i < slots.length; i++) slots[i] = tile.items().getStackInSlot(i).copy();
            return slots;
        }

        private static void assertSlots(ItemStack[] expected, TileBreeder tile) {
            for (int i = 0; i < expected.length; i++) {
                ItemStack actual = tile.items().getStackInSlot(i);
                assertTrue("slot " + i + ": expected " + expected[i] + ", got " + actual,
                        ItemStack.areItemStacksEqual(expected[i], actual));
            }
        }

        private static void tick(TileBreeder tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }

        private static final class TestWorld extends World {
            static final BlockPos POS = new BlockPos(2, 64, 2);

            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-feed"),
                        new WorldProviderSurface(), new Profiler(), false);
            }

            @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }

        private static ResourceLocation id(int index) { return new ResourceLocation("rbfeedtest", "case_" + index); }

        private static JsonObject recipe(String raw) {
            String feed = raw.isEmpty() ? "" : ",\"feedAmount\":" + raw;
            return new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"time\":100,\"optional\":\"minecraft:prismarine_shard\","
                    + "\"parent1\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"minecraft:paper\"" + feed
                    + ",\"returnItem\":{\"id\":\"minecraft:glass_bottle\",\"count\":7}},"
                    + "\"parent2\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"minecraft:flint\",\"feedAmount\":2},"
                    + "\"outputs\":[{\"child\":{\"id\":\"minecraft:emerald\"}}]}").getAsJsonObject();
        }
    }
}
