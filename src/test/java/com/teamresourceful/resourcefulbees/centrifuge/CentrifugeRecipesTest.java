package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityCat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class CentrifugeRecipesTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        // Forge registries and the live recipe pointer must not leak into other suites.
        isolated = new URLClassLoader(((URLClassLoader) CentrifugeRecipesTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void tearDown() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void exactBundledIdShadowsAcrossTypesAndRestoresOnRemoval() throws Throwable { run("overlays"); }
    @Test public void modernIngredientsAndWeightedTemplatesBindWithoutChangingManualCounts() throws Throwable { run("codec"); }
    @Test public void conditionalCarrierCanReplaceOrDisableARealRecipe() throws Throwable { run("conditionalCarrier"); }
    @Test public void firstManualMatchUsesOriginalFileIdentifiers() throws Throwable { run("fileOrder"); }
    @Test public void invalidWinningRecipeDoesNotPublishAnyCandidate() throws Throwable { run("validation"); }
    @Test public void speciesSpecificInputAliasDoesNotMatchAnUnrelatedEgg() throws Throwable { run("eggAlias"); }
    @Test public void repairCostSurvivesCrankingAndNbtWithoutMergingIntoOrdinaryOutput() throws Throwable { run("tileOutputRepairCost"); }
    @Test public void projectedComponentsSurviveCrankingMergingAndTileNbt() throws Throwable { run("tileOutputComponents"); }
    @Test public void typedSnbtControlsCrankStackingAndSurvivesBinaryTileNbt() throws Throwable { run("tileOutputSnbt"); }
    @Test public void outputLoreControlsStackingOnCrankAndSurvivesTileNbt() throws Throwable { run("tileOutputLore"); }
    @Test public void reloadingKeepsCachedWorkUntilItCompletes() throws Throwable { run("tileProgress"); }
    @Test public void inventoryChangeRefreshesCachedWorkFromTheActiveSnapshot() throws Throwable { run("tileInventoryChange"); }
    @Test public void removedOrRetypedRecipeFinishesCachedWorkOnlyOnce() throws Throwable { run("tileRemoval"); }
    @Test public void restoredTileLooksUpTheCurrentSnapshotOnFirstUse() throws Throwable { run("tileFirstUse"); }
    @Test public void firstUseMissIsNotRetriedUntilInventoryChanges() throws Throwable { run("tileFirstUseMiss"); }

    private static void run(String name) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(name).invoke(null);
        } catch (InvocationTargetException failed) {
            throw failed.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation COAL = rb("centrifuge/honeycombs/coal_comb_centrifuge");
        private static final ResourceLocation DIAMOND = rb("centrifuge/honeycombs/diamond_comb_centrifuge");
        private static final ResourceLocation CUSTOM = new ResourceLocation("x", "machines/test_centrifuge");
        private static BlockCentrifuge block;
        private static Item coalComb, diamondComb, nectar;

        public static void register() throws IOException {
            Bootstrap.register();
            // Only these bundled inputs are registered in this fixture, so disabled/unavailable defaults are also covered.
            coalComb = registerItem(rb("coal_honeycomb"));
            diamondComb = registerItem(rb("diamond_honeycomb"));
            nectar = registerItem(new ResourceLocation("x", "nectar"));
            HoneyContent.load(BundledDefaults.load(false, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            block = new BlockCentrifuge();
            block.setRegistryName(rb("centrifuge"));
            ForgeRegistries.BLOCKS.register(block);
            GameRegistry.registerTileEntity(TileCentrifuge.class, rb("centrifuge"));
        }

        public static void overlays() throws Exception {
            CentrifugeRecipes.load();
            CentrifugeRecipes.Prepared initial = CentrifugeRecipes.current();
            ItemStack input = new ItemStack(coalComb, 17);
            CentrifugeRecipes.Bound coal = CentrifugeRecipes.forManualInput(input);
            assertEquals(COAL, coal.data.id);
            assertEquals(2, coal.data.rotations);
            assertEquals(2, CentrifugeRecipes.activeCount());
            assertTrue(initial.ids().contains(DIAMOND));
            assertNull(CentrifugeRecipes.forManualInput(new ItemStack(diamondComb, 2)));

            JsonObject override = bundled(COAL); // Actual unchanged 26.3 archive schema, except the rotation override.
            override.addProperty("rotations", 9);
            Map<ResourceLocation, JsonObject> tree = new LinkedHashMap<>();
            tree.put(COAL, override);
            tree.put(rb("elsewhere/other_machine"), json("{\"type\":\"resourcefulbees:flow_hive\"}"));
            CentrifugeRecipes.Prepared next = CentrifugeRecipes.prepare(tree);
            assertSame(initial, CentrifugeRecipes.current());
            assertSame(coal, CentrifugeRecipes.forManualInput(input));
            assertEquals(initial.ids(), next.ids());
            assertThrows(UnsupportedOperationException.class, next.ids()::clear);
            override.remove("ingredient");
            tree.clear();
            CentrifugeRecipes.publish(next);
            assertSame(next, CentrifugeRecipes.current());
            assertEquals(9, CentrifugeRecipes.forManualInput(input).data.rotations);
            assertSame(coal, initial.forManualInput(input));

            JsonObject otherType = json("{\"type\":\"minecraft:crafting_shapeless\"}");
            CentrifugeRecipes.publish(prepare(COAL, otherType));
            assertFalse(CentrifugeRecipes.current().ids().contains(COAL));
            assertNull(CentrifugeRecipes.forManualInput(input));

            JsonObject disabled = json("{\"type\":\"resourcefulbees:centrifuge\",\"neoforge:conditions\":["
                    + "{\"type\":\"neoforge:and\",\"values\":[{\"type\":\"neoforge:always\"},"
                    + "{\"type\":\"neoforge:not\",\"value\":{\"type\":\"neoforge:always\"}}]}]}");
            CentrifugeRecipes.publish(prepare(COAL, disabled)); // Skips fields only after masking the bundled ID.
            assertNull(CentrifugeRecipes.forManualInput(input));

            CentrifugeRecipes.publish(CentrifugeRecipes.prepare(tree));
            assertEquals(initial.ids(), CentrifugeRecipes.current().ids());
            CentrifugeRecipes.Bound restored = CentrifugeRecipes.forManualInput(input);
            assertEquals(2, restored.data.rotations);
            CentrifugeRecipe.Output eightCoal = restored.data.rollItems(sequence(.1, .01, .9)).get(0);
            assertEquals(8, restored.item(eightCoal).getCount());
            assertSame(Items.COAL, restored.item(eightCoal).getItem());
        }

        public static void conditionalCarrier() throws Exception {
            CentrifugeRecipes.Prepared baseline = CentrifugeRecipes.prepare(Collections.emptyMap());
            JsonObject wrapped = json("{\"neoforge:conditions\":[{\"type\":\"neoforge:always\"}],\"neoforge:value\":{"
                    + "\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"resourcefulbees:coal_honeycomb\",\"rotations\":9,"
                    + "\"itemOutputs\":[{\"pool\":[{\"item\":\"minecraft:coal\"}]}]}}");
            CentrifugeRecipes.Prepared candidate = prepare(COAL, wrapped);
            assertEquals(baseline.ids(), candidate.ids());
            ItemStack input = new ItemStack(coalComb, 17);
            assertEquals(9, candidate.forManualInput(input).data.rotations);
            assertTrue(wrapped.has("neoforge:conditions"));

            JsonObject disabled = json("{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}],\"neoforge:value\":false}");
            CentrifugeRecipes.Prepared removed = prepare(COAL, disabled);
            assertFalse(removed.ids().contains(COAL));
            assertNull(removed.forManualInput(input));
            assertTrue(baseline.ids().contains(COAL));
        }

        public static void fileOrder() throws Exception {
            Map<ResourceLocation, JsonObject> recipes = new LinkedHashMap<>();
            ResourceLocation plain = new ResourceLocation("a", "prefix/crush");
            ResourceLocation suffixed = new ResourceLocation("z", "prefix/crush-alt");
            JsonObject sticks = json("{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:stick\","
                    + "\"itemOutputs\":[{\"pool\":[{\"item\":\"minecraft:flint\"}]}]}");
            recipes.put(plain, sticks);
            recipes.put(suffixed, sticks);
            assertEquals(suffixed, CentrifugeRecipes.prepare(recipes).forManualInput(new ItemStack(Items.STICK)).data.id);
        }

        public static void codec() throws Exception {
            JsonObject modern = json("{\"type\":\"resourcefulbees:centrifuge\",\"rotations\":7,\"energyPerTick\":17,"
                    + "\"ingredient\":{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":["
                    + "{\"neoforge:ingredient_type\":\"neoforge:compound\",\"ingredients\":[[\"minecraft:charcoal\",\"coal\",\"stick\"],\"x:nectar\"]},"
                    + "{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":[\"charcoal\",\"stick\",\"x:nectar\"],\"subtracted\":\"stick\"}]},"
                    + "\"itemOutputs\":[{\"chance\":0.5,\"pool\":[{\"item\":\"minecraft:charcoal\",\"weight\":2},"
                    + "{\"item\":{\"id\":\"minecraft:coal\",\"count\":3,\"components\":{}},\"weight\":8}]}],"
                    + "\"fluidOutputs\":[{\"pool\":[{\"fluid\":\"minecraft:water\"},"
                    + "{\"fluid\":{\"id\":\"resourcefulbees:honey_fluid_flowing\",\"amount\":125,\"components\":{}},\"weight\":3}]}]}");
            CentrifugeRecipes.Prepared prepared = prepare(CUSTOM, modern);
            ItemStack charcoalStack = new ItemStack(Items.COAL, 64, 1);
            CentrifugeRecipes.Bound bound = prepared.forManualInput(charcoalStack);
            assertEquals(CUSTOM, bound.data.id);
            assertSame(bound, prepared.forManualInput(new ItemStack(nectar)));
            assertNull(prepared.forManualInput(new ItemStack(Items.COAL, 64, 0)));
            assertNull(prepared.forManualInput(new ItemStack(Items.STICK)));
            assertEquals(7, bound.data.rotations);
            assertEquals(17, bound.data.energyPerTick);
            assertEquals(1, bound.data.inputAmount);

            assertTrue(bound.data.rollItems(sequence(.5)).isEmpty());
            CentrifugeRecipe.Output charcoal = bound.data.rollItems(sequence(.49, .19)).get(0);
            assertEquals(1, bound.item(charcoal).getCount());
            assertEquals(1, bound.item(charcoal).getMetadata());
            CentrifugeRecipe.Output coal = bound.data.rollItems(sequence(.49, .2)).get(0);
            assertEquals(3, bound.item(coal).getCount());
            assertEquals(0, bound.item(coal).getMetadata());
            bound.item(coal).setCount(99);
            assertEquals(3, bound.item(coal).getCount());

            CentrifugeRecipe.Output water = bound.data.rollFluids(sequence(.99, .249)).get(0);
            assertSame(FluidRegistry.WATER, bound.fluid(water).getFluid());
            assertEquals(1000, bound.fluid(water).amount);
            CentrifugeRecipe.Output honey = bound.data.rollFluids(sequence(.99, .25)).get(0);
            assertSame(HoneyContent.fromUpstream(rb("honey_fluid_source")), bound.fluid(honey).getFluid());
            assertEquals(125, bound.fluid(honey).amount);
            bound.fluid(honey).amount = 0;
            assertEquals(125, bound.fluid(honey).amount);

            modern.addProperty("inputAmount", 2);
            prepared = prepare(CUSTOM, modern);
            assertTrue(prepared.ids().contains(CUSTOM));
            assertNull(prepared.forManualInput(charcoalStack));
            assertNull(prepared.forManualInput(new ItemStack(nectar, 2)));
        }

        public static void eggAlias() throws Exception {
            ResourceLocation cat = new ResourceLocation("farmers_future_delight", "cat");
            ForgeRegistries.ENTITIES.register(EntityEntryBuilder.<EntityCat>create().entity(EntityCat.class)
                    .id(cat, 14).name("cat").tracker(80, 3, true).egg(0x3B3834, 0xD6C6A8).build());
            JsonObject recipe = work(2, "minecraft:paper");
            recipe.addProperty("ingredient", "minecraft:cat_spawn_egg");
            CentrifugeRecipes.Prepared prepared = prepare(CUSTOM, recipe);
            ItemStack egg = new ItemStack(Items.SPAWN_EGG);
            ItemMonsterPlacer.applyEntityIdToItemStack(egg, cat);
            egg.setStackDisplayName("Not part of the ingredient identity");
            assertEquals(CUSTOM, prepared.forManualInput(egg).data.id);
            ItemMonsterPlacer.applyEntityIdToItemStack(egg, new ResourceLocation("minecraft", "ocelot"));
            assertNull(prepared.forManualInput(egg));
        }

        public static void validation() throws Exception {
            CentrifugeRecipes.load();
            CentrifugeRecipes.Prepared before = CentrifugeRecipes.current();
            invalid(before, recipe -> recipe.addProperty("ingredient", "#c:ores"), "Unknown item tag #c:ores");
            invalid(before, recipe -> recipe.add("ingredient", json("{\"neoforge:ingredient_type\":\"neoforge:components\"}")), "neoforge:components");
            invalid(before, recipe -> recipe.addProperty("ingredient", "x:unknown_item"), "x:unknown_item");
            invalid(before, recipe -> recipe.addProperty("inputAmount", 1.5), "inputAmount");
            invalid(before, recipe -> recipe.addProperty("rotations", 0), "rotations");
            invalid(before, recipe -> pool(recipe).addProperty("chance", 1.1), "chance");
            invalid(before, recipe -> product(recipe).addProperty("weight", 0), "weight");
            invalid(before, recipe -> product(recipe).add("item", json("{\"id\":\"paper\",\"count\":100}")), "count");
            invalid(before, recipe -> product(recipe).add("item", json("{\"id\":\"paper\",\"components\":{\"!minecraft:damage\":{}}}")), "!minecraft:damage");
            invalid(before, recipe -> recipe.add("fluidOutputs", new JsonParser().parse("[{\"pool\":[{\"fluid\":\"x:water\"}]}]")), "x:water");
            invalid(before, recipe -> recipe.add("fluidOutputs", new JsonParser().parse("[{\"pool\":[{\"fluid\":{\"id\":\"water\"}}]}]")), "amount");
            invalid(before, recipe -> recipe.remove("itemOutputs"), "No output pools");
        }

        public static void tileOutputRepairCost() throws Exception {
            for (int cost : new int[]{5, 0}) {
                JsonObject recipe = work(1, "minecraft:iron_ingot");
                product(recipe).add("item", json("{\"id\":\"minecraft:iron_ingot\",\"count\":2,"
                        + "\"components\":{\"minecraft:repair_cost\":" + cost + "}}"));
                CentrifugeRecipes.publish(prepare(CUSTOM, recipe));
                TileCentrifuge tile = attach(new TileCentrifuge(), new TestWorld());
                tile.inventory().setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 3));
                tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
                crank(tile, 16);
                assertTrue(tile.inventory().getStackInSlot(0).isEmpty());
                // Equal costs merge with each other. An explicitly default cost also merges with plain ingots.
                assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.IRON_INGOT, cost == 0 ? 7 : 3),
                        tile.inventory().getStackInSlot(1)));
                ItemStack separate = tile.inventory().getStackInSlot(2);
                if (cost == 0) {
                    assertTrue(separate.isEmpty());
                } else {
                    assertSame(Items.IRON_INGOT, separate.getItem());
                    assertEquals(4, separate.getCount());
                    assertEquals(cost, separate.getRepairCost());
                }
                TileCentrifuge restored = new TileCentrifuge();
                restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
                for (int slot = 1; slot <= 2; slot++) {
                    assertTrue(ItemStack.areItemStacksEqual(tile.inventory().getStackInSlot(slot),
                            restored.inventory().getStackInSlot(slot)));
                }
            }
        }

        public static void tileOutputComponents() throws Exception {
            JsonObject recipe = work(1, "minecraft:charcoal");
            product(recipe).add("item", json("{\"id\":\"minecraft:charcoal\",\"count\":2,\"components\":{"
                    + "\"damage\":9,\"custom_data\":{\"batch\":9007199254740993}}}"));
            recipe.getAsJsonArray("itemOutputs").add(json("{\"pool\":[{\"item\":{\"id\":\"minecraft:iron_pickaxe\","
                    + "\"components\":{\"minecraft:damage\":7,\"minecraft:unbreakable\":{}}}}]}"));
            CentrifugeRecipes.publish(prepare(CUSTOM, recipe));
            TileCentrifuge tile = attach(new TileCentrifuge(), new TestWorld());
            tile.inventory().setStackInSlot(1, new ItemStack(Items.COAL, 3, 1));
            tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
            crank(tile, 16);

            assertTrue(tile.inventory().getStackInSlot(0).isEmpty());
            assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.COAL, 3, 1), tile.inventory().getStackInSlot(1)));
            ItemStack marked = tile.inventory().getStackInSlot(2);
            assertSame(Items.COAL, marked.getItem());
            assertEquals(1, marked.getMetadata());
            assertEquals(4, marked.getCount());
            assertEquals(9, marked.getSubCompound("resourcefulbees:template_components").getInteger("minecraft:damage"));
            assertEquals(9007199254740993L, marked.getSubCompound("minecraft:custom_data").getLong("batch"));
            for (int slot = 3; slot <= 4; slot++) {
                ItemStack tool = tile.inventory().getStackInSlot(slot);
                assertSame(Items.IRON_PICKAXE, tool.getItem());
                assertEquals(1, tool.getCount());
                assertEquals(7, tool.getItemDamage());
                assertFalse(tool.isItemStackDamageable());
            }
            TileCentrifuge restored = new TileCentrifuge();
            restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
            for (int slot = 1; slot <= 4; slot++) {
                assertTrue(ItemStack.areItemStacksEqual(tile.inventory().getStackInSlot(slot), restored.inventory().getStackInSlot(slot)));
            }
        }

        public static void tileOutputSnbt() throws Exception {
            JsonObject recipe = work(1, "minecraft:charcoal");
            JsonObject item = json("{\"id\":\"minecraft:charcoal\",\"count\":2,\"components\":{}}");
            item.getAsJsonObject("components").add("custom_data", new JsonPrimitive(
                    "{n:0x10,l:[L;9007199254740993L],m:[1,'A'],label:'\\N{FACE WITH BAGS UNDER EYES}'}"));
            product(recipe).add("item", item);
            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            CentrifugeRecipes.Prepared prepared = prepare(CUSTOM, recipe);
            CentrifugeRecipes.publish(prepared);
            try {
                TileCentrifuge tile = attach(new TileCentrifuge(), new TestWorld());
                ItemStack expected = prepared.displayRecipes().stream().filter(row -> CUSTOM.equals(row.id())).findFirst().get()
                        .itemPools().get(0).stacks().get(0);
                ItemStack other = expected.copy();
                other.getSubCompound("minecraft:custom_data").setByte("n", (byte) 16);
                tile.inventory().setStackInSlot(1, other.copy());
                ItemStack matching = expected.copy();
                matching.setCount(1);
                matching.getSubCompound("minecraft:custom_data").setString("label", new String(Character.toChars(0x1fae9)));
                tile.inventory().setStackInSlot(2, matching);
                tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
                crank(tile, 16);
                assertTrue(tile.inventory().getStackInSlot(0).isEmpty());
                assertTrue(ItemStack.areItemStacksEqual(other, tile.inventory().getStackInSlot(1)));
                expected.setCount(5);
                assertTrue(ItemStack.areItemStacksEqual(expected, tile.inventory().getStackInSlot(2)));

                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                CompressedStreamTools.writeCompressed(tile.writeToNBT(new NBTTagCompound()), bytes);
                TileCentrifuge restored = new TileCentrifuge();
                restored.readFromNBT(CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
                assertTrue(ItemStack.areItemStacksEqual(other, restored.inventory().getStackInSlot(1)));
                assertTrue(ItemStack.areItemStacksEqual(expected, restored.inventory().getStackInSlot(2)));
            } finally {
                CentrifugeRecipes.publish(previous);
            }
        }

        public static void tileOutputLore() throws Exception {
            JsonObject recipe = work(1, "minecraft:charcoal");
            product(recipe).add("item", json("{\"id\":\"minecraft:charcoal\",\"count\":2,\"components\":{\"lore\":[\"Kiln batch\"]}}"));
            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            CentrifugeRecipes.publish(prepare(CUSTOM, recipe));
            try {
                TileCentrifuge tile = attach(new TileCentrifuge(), new TestWorld());
                ItemStack plain = new ItemStack(Items.COAL, 3, 1);
                ItemStack other = new ItemStack(Items.COAL, 5, 1);
                setLore(other, "Other batch");
                tile.inventory().setStackInSlot(1, plain.copy());
                tile.inventory().setStackInSlot(2, other.copy());
                tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
                crank(tile, 16);

                assertTrue(tile.inventory().getStackInSlot(0).isEmpty());
                assertTrue(ItemStack.areItemStacksEqual(plain, tile.inventory().getStackInSlot(1)));
                assertTrue(ItemStack.areItemStacksEqual(other, tile.inventory().getStackInSlot(2)));
                ItemStack kiln = new ItemStack(Items.COAL, 4, 1);
                setLore(kiln, "Kiln batch");
                assertTrue(ItemStack.areItemStacksEqual(kiln, tile.inventory().getStackInSlot(3)));

                TileCentrifuge restored = new TileCentrifuge();
                restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
                assertTrue(ItemStack.areItemStacksEqual(kiln, restored.inventory().getStackInSlot(3)));
            } finally {
                CentrifugeRecipes.publish(previous);
            }
        }

        private static void setLore(ItemStack stack, String line) {
            NBTTagList lore = new NBTTagList();
            lore.appendTag(new NBTTagString(line));
            stack.getOrCreateSubCompound("display").setTag("Lore", lore);
        }

        public static void tileProgress() throws Exception {
            assertFalse(ITickable.class.isAssignableFrom(TileCentrifuge.class));
            CentrifugeRecipes.publish(prepare(CUSTOM, work(2, "minecraft:iron_ingot")));
            TestWorld world = new TestWorld();
            NBTTagCompound portable = new NBTTagCompound();
            portable.setString("fixture", "portable tank record");
            TileCentrifuge tile = new TileCentrifuge();
            NBTTagCompound placed = new NBTTagCompound();
            placed.setTag("multi_tank_data", portable);
            tile.readFromNBT(placed);
            attach(tile, world);
            tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 4));
            tile.inventory().setStackInSlot(8, new ItemStack(Items.APPLE, 3));
            assertTrue(world.state.getValue(BlockCentrifuge.USABLE));
            CentrifugeTanks tanks = (CentrifugeTanks) tile.tanks();
            assertNull(tanks.contents(0));
            tanks.insertOutput(new FluidStack(FluidRegistry.LAVA, 150));
            crank(tile, 10);
            assertEquals(3, world.rotation());
            NBTTagCompound before = tile.writeToNBT(new NBTTagCompound());
            assertEquals(1, before.getInteger("rotations"));

            CentrifugeRecipes.publish(prepare(CUSTOM, work(1, "minecraft:paper")));
            assertEquals(3, world.rotation());
            assertEquals(before, tile.writeToNBT(new NBTTagCompound()));
            assertEquals(portable, tile.portableTankData());

            crank(tile, 5); // Keep the second turn of the old recipe; the reload must not select the shorter one yet.
            assertEquals(8, world.rotation());
            assertTrue(tile.inventory().getStackInSlot(1).isEmpty());
            tile.crank();
            assertEquals(1, world.rotation());
            assertSame(Items.IRON_INGOT, tile.inventory().getStackInSlot(1).getItem());
            assertEquals(3, tile.inventory().getStackInSlot(0).getCount());

            crank(tile, 7); // Completion was a lookup trigger: subsequent work uses the new recipe.
            assertTrue(tile.inventory().getStackInSlot(2).isEmpty());
            tile.crank();
            assertEquals(1, world.rotation());
            assertEquals(1, tile.inventory().getStackInSlot(1).getCount());
            assertSame(Items.PAPER, tile.inventory().getStackInSlot(2).getItem());
            assertEquals(2, tile.inventory().getStackInSlot(0).getCount());
            assertEquals(3, tile.inventory().getStackInSlot(8).getCount());
            assertEquals(150, tanks.contents(0).amount);
            assertEquals(portable, tile.portableTankData());
            assertFalse(tile.writeToNBT(new NBTTagCompound()).hasKey("multi_tank_data"));
        }

        public static void tileInventoryChange() throws Exception {
            CentrifugeRecipes.publish(prepare(CUSTOM, work(2, "minecraft:iron_ingot")));
            TestWorld world = new TestWorld();
            TileCentrifuge tile = attach(new TileCentrifuge(), world);
            tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
            crank(tile, 10);
            CentrifugeRecipes.publish(prepare(CUSTOM, work(1, "minecraft:paper")));
            assertEquals(3, world.rotation());

            assertTrue(tile.inventory().insertItem(0, new ItemStack(Items.STICK), false).isEmpty());
            assertEquals(1, world.rotation());
            assertEquals(0, tile.writeToNBT(new NBTTagCompound()).getInteger("rotations"));
            crank(tile, 8);
            assertSame(Items.PAPER, tile.inventory().getStackInSlot(1).getItem());
            assertEquals(2, tile.inventory().getStackInSlot(0).getCount());
        }

        public static void tileRemoval() throws Exception {
            finishCachedAfterRemoval(prepare(CUSTOM, json("{\"type\":\"minecraft:smelting\"}")));
            finishCachedAfterRemoval(CentrifugeRecipes.prepare(Collections.emptyMap()));
        }

        private static void finishCachedAfterRemoval(CentrifugeRecipes.Prepared withoutCustom) throws Exception {
            CentrifugeRecipes.publish(prepare(CUSTOM, work(1, "minecraft:paper")));
            TestWorld world = new TestWorld();
            TileCentrifuge tile = attach(new TileCentrifuge(), world);
            tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
            crank(tile, 7);
            assertEquals(8, world.rotation());

            CentrifugeRecipes.publish(withoutCustom);
            assertNull(CentrifugeRecipes.forManualInput(new ItemStack(Items.STICK)));
            tile.crank();
            assertSame(Items.PAPER, tile.inventory().getStackInSlot(1).getItem());
            assertEquals(1, tile.inventory().getStackInSlot(0).getCount());
            crank(tile, 8);
            assertEquals(1, world.rotation());
            assertEquals(1, tile.inventory().getStackInSlot(0).getCount());
            assertEquals(1, tile.inventory().getStackInSlot(1).getCount());
        }

        public static void tileFirstUse() throws Exception {
            CentrifugeRecipes.publish(prepare(CUSTOM, work(2, "minecraft:iron_ingot")));
            TestWorld world = new TestWorld();
            TileCentrifuge saved = attach(new TileCentrifuge(), world);
            saved.inventory().setStackInSlot(0, new ItemStack(Items.STICK, 2));
            TileCentrifuge restored = new TileCentrifuge();
            restored.readFromNBT(saved.writeToNBT(new NBTTagCompound()));
            attach(restored, world);

            CentrifugeRecipes.publish(prepare(CUSTOM, work(1, "minecraft:paper")));
            crank(restored, 8);
            assertSame(Items.PAPER, restored.inventory().getStackInSlot(1).getItem());
            assertEquals(1, restored.inventory().getStackInSlot(0).getCount());
        }

        public static void tileFirstUseMiss() throws Exception {
            CentrifugeRecipes.load();
            TestWorld world = new TestWorld();
            TileCentrifuge tile = new TileCentrifuge();
            tile.inventory().setStackInSlot(0, new ItemStack(Items.STICK)); // No world to look up a recipe in yet.
            attach(tile, world);
            tile.crank(); // Real first lookup, with no matching recipe.
            CentrifugeRecipes.publish(prepare(CUSTOM, work(1, "minecraft:paper")));
            crank(tile, 8);
            assertFalse(world.state.getValue(BlockCentrifuge.USABLE));
            assertEquals(1, world.rotation());
            assertTrue(tile.inventory().getStackInSlot(1).isEmpty());

            assertTrue(tile.inventory().insertItem(0, new ItemStack(Items.STICK), false).isEmpty());
            assertTrue(world.state.getValue(BlockCentrifuge.USABLE));
            crank(tile, 8);
            assertSame(Items.PAPER, tile.inventory().getStackInSlot(1).getItem());
            assertEquals(1, tile.inventory().getStackInSlot(0).getCount());
        }

        private static TileCentrifuge attach(TileCentrifuge tile, TestWorld world) {
            tile.setWorld(world);
            tile.setPos(TestWorld.POS);
            return tile;
        }

        private static void invalid(CentrifugeRecipes.Prepared before, Consumer<JsonObject> change, String detail) {
            Map<ResourceLocation, JsonObject> batch = new LinkedHashMap<>();
            batch.put(COAL, json("{\"type\":\"minecraft:smelting\"}"));
            JsonObject recipe = work(2, "minecraft:paper");
            change.accept(recipe);
            batch.put(CUSTOM, recipe);
            IOException error = assertThrows(IOException.class, () -> CentrifugeRecipes.prepare(batch));
            assertTrue(error.getMessage(), error.getMessage().contains("data/x/recipe/machines/test_centrifuge.json"));
            assertTrue(error.getMessage(), error.getMessage().contains(detail));
            assertSame(before, CentrifugeRecipes.current());
            assertEquals(COAL, CentrifugeRecipes.forManualInput(new ItemStack(coalComb)).data.id);
        }

        private static void crank(TileCentrifuge tile, int count) { for (int i = 0; i < count; i++) tile.crank(); }
        private static CentrifugeRecipes.Prepared prepare(ResourceLocation id, JsonObject value) throws IOException {
            return CentrifugeRecipes.prepare(Collections.singletonMap(id, value));
        }
        private static Item registerItem(ResourceLocation id) {
            Item item = new Item().setRegistryName(id);
            ForgeRegistries.ITEMS.register(item);
            return item;
        }
        private static JsonObject bundled(ResourceLocation id) throws IOException {
            try (InputStream stream = Checks.class.getResourceAsStream("/resourcefulbees-port/" + id.getResourcePath() + ".json")) {
                assertNotNull(stream);
                return new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }
        private static JsonObject work(int turns, String output) {
            return json("{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"stick\",\"rotations\":" + turns
                    + ",\"itemOutputs\":[{\"pool\":[{\"item\":\"" + output + "\"}]}]}");
        }
        private static JsonObject pool(JsonObject recipe) { return recipe.getAsJsonArray("itemOutputs").get(0).getAsJsonObject(); }
        private static JsonObject product(JsonObject recipe) { return pool(recipe).getAsJsonArray("pool").get(0).getAsJsonObject(); }
        private static JsonObject json(String value) { return new JsonParser().parse(value).getAsJsonObject(); }
        private static ResourceLocation rb(String name) { return new ResourceLocation("resourcefulbees", name); }
        private static Random sequence(double... values) {
            return new Random() {
                private int i;
                @Override public double nextDouble() { return values[i++]; }
            };
        }

        private static final class TestWorld extends World {
            static final BlockPos POS = new BlockPos(2, 64, 2);
            IBlockState state = block.getDefaultState();

            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "centrifuge"),
                        new WorldProviderSurface(), new Profiler(), false);
            }
            int rotation() { return state.getValue(BlockCentrifuge.ROTATION); }
            @Override public IBlockState getBlockState(BlockPos pos) { assertEquals(POS, pos); return state; }
            @Override public boolean setBlockState(BlockPos pos, IBlockState next, int flags) { assertEquals(POS, pos); state = next; return true; }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent event, SoundCategory category, float vol, float pitch) { }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }
    }
}
