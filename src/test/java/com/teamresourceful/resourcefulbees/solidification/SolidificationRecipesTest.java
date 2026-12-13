package com.teamresourceful.resourcefulbees.solidification;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandBlockData;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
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
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SolidificationRecipesTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void register() throws Throwable {
        // The real Forge/FFD registries must not leak into tests that use other startup defaults.
        forge = new URLClassLoader(((URLClassLoader) SolidificationRecipesTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void startupRecipesKeepOriginalIdsAndRealFfdOutput() throws Throwable { run("startup"); }
    @Test public void commandOutputCanBePreparedPublishedOverriddenAndRemoved() throws Throwable { run("reload"); }
    @Test public void codecDefaultsAndAmountSensitiveOverlapsMatch() throws Throwable { run("sizedIngredients"); }
    @Test public void tagMembershipIsResolvedFromTheSameReload() throws Throwable { run("tags"); }
    @Test public void typesAndConditionsMaskSameIdWithoutDecodingUnrelatedRecipes() throws Throwable { run("masks"); }
    @Test public void invalidCandidateAndMutableResultsCannotCorruptLiveRecipes() throws Throwable { run("rollback"); }
    @Test public void bundledRecipeFinishesOnTicks201And402() throws Throwable { run("defaultTickBoundary"); }
    @Test public void completionNotifiesWithBothHoneyAndOutputCommitted() throws Throwable { run("committedBatchUpdate"); }
    @Test public void refusedDrainDoesNotCreateOutputOrResetProgress() throws Throwable { run("refusedBatchDrain"); }
    @Test public void oneTickRecipeNeedsTwoEligibleTicksPerBatch() throws Throwable { run("shortTickBoundary"); }
    @Test public void zeroTickRecipeStillFinishesOnFirstEligibleTick() throws Throwable { run("zeroTickBoundary"); }
    @Test public void blockDataMergeDoesNotRestartAnInFlightBatch() throws Throwable { run("liveBlockData"); }
    @Test public void freshLoadRestoresInventoryButStartsANewBatch() throws Throwable { run("freshBlockData"); }
    @Test public void nativeResultComponentsReachOutputAndItsSavedItem() throws Throwable { run("resultComponents"); }
    @Test public void unsupportedOrUnrepresentableComponentsDoNotReplaceLiveRecipes() throws Throwable { run("invalidComponents"); }
    @Test public void tileDoesNotSpendHoneyOnDifferentNbtOrInsufficientOutputSpace() throws Throwable { run("blockedOutput"); }

    @Test public void customDataBatchReachesOutputWithoutOverwritingNativeFields() throws Throwable { run("customDataOutput"); }
    @Test public void customDataBatchControlsStackingAndHoneyUse() throws Throwable { run("customDataStacking"); }
    @Test public void invalidCustomDataDoesNotReplaceLiveRecipes() throws Throwable { run("invalidCustomData"); }

    @Test public void holderIntersectionOnlyProcessesCommonHoney() throws Throwable { run("holderIntersectionOutput"); }
    @Test public void holderIntersectionWithEmptyTagIsInert() throws Throwable { run("holderIntersectionEmptyTag"); }
    @Test public void invalidHolderIntersectionLeavesPublishedSnapshot() throws Throwable { run("invalidHolderIntersection"); }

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
        private static final ResourceLocation HONEY = id("resourcefulbees:solidification/honey_block");
        private static final ResourceLocation RAINBOW = id("resourcefulbees:solidification/rainbow_honey_block");
        private static final ResourceLocation STAR = id("resourcefulbees:solidification/starry_honey_block");
        private static final ResourceLocation CATNIP = id("resourcefulbees:solidification/catnip_honey_block");
        private static final ResourceLocation PACK_RECIPE = id("garden:machines/water_to_clay");
        private static final String CUSTOM_DATA = "minecraft:custom_data";
        private static final String EXPORT = "{\"type\":\"resourcefulbees:solidification\",\"fluid\":{"
                + "\"ingredient\":\"resourcefulbees:rainbow_honey_fluid_source\",\"amount\":1000},"
                + "\"result\":{\"id\":\"resourcefulbees:rainbow_honey_block\"},\"time\":200}";

        public static void register() throws Exception {
            Bootstrap.register();
            // A plain JUnit loader does not run the Forge tweaker that maps FFD's SRG reflection names.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            setMapping("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setMapping("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setMapping("methodNameMaps", ImmutableMap.of());
            // No optional compat providers in the JUnit mod-list fixture.
            Field mods = Loader.class.getDeclaredField("namedMods");
            mods.setAccessible(true);
            mods.set(Loader.instance(), Collections.emptyMap());
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEY_BLOCK);
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BLOCK);
            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            SolidificationContent.registerTile();
        }

        private static void setMapping(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        public static void startup() throws IOException {
            SolidificationRecipes.load();
            assertEquals(Arrays.asList(CATNIP, HONEY, RAINBOW, STAR),
                    new ArrayList<>(SolidificationRecipes.prepare(Collections.emptyMap()).ids()));
            assertNull(find(honey("honey"), 999));
            SolidificationRecipes.Recipe recipe = find(honey("honey"), 1000);
            assertEquals(HONEY, recipe.id);
            assertEquals(200, recipe.time);
            assertSame(FFDItems.HONEY_BLOCK, recipe.result.getItem());
            assertEquals(1, recipe.result.getCount());
            for (String variant : Arrays.asList("rainbow_honey", "starry_honey", "catnip_honey")) {
                recipe = find(honey(variant), 1000);
                assertEquals(id("resourcefulbees:solidification/" + variant + "_block"), recipe.id);
                assertEquals(id("resourcefulbees:" + variant + "_block"), recipe.result.getItem().getRegistryName());
            }
        }

        public static void reload() throws IOException {
            SolidificationRecipes.load();
            Fluid rainbow = honey("rainbow_honey");
            // Exact recipe chamber export (data/resourcefulbees/recipe/solidification/rainbow_honey_block.json).
            JsonObject generated = json(EXPORT);
            SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(RAINBOW, generated)));
            assertEquals(RAINBOW, find(rainbow, 1000).id);
            assertEquals(id("resourcefulbees:rainbow_honey_block"), find(rainbow, 1000).result.getItem().getRegistryName());

            generated.getAsJsonObject("fluid").addProperty("amount", 375);
            generated.getAsJsonObject("result").addProperty("count", 2);
            generated.addProperty("time", 32);
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(RAINBOW, generated);
            pack.put(PACK_RECIPE, recipe("\"minecraft:water\"", ",\"amount\":5", "\"clay_ball\"", ""));
            SolidificationRecipes.Prepared prior = SolidificationRecipes.current();
            SolidificationRecipes.Prepared prepared = SolidificationRecipes.prepare(pack);
            assertSame(prior, SolidificationRecipes.current());
            assertTrue(prepared.ids().contains(PACK_RECIPE));
            assertNull(find(rainbow, 375));
            assertNull(find(FluidRegistry.WATER, 5));
            generated.getAsJsonObject("result").addProperty("count", 9);
            pack.clear();
            SolidificationRecipes.publish(prepared);
            assertSame(prepared, SolidificationRecipes.current());
            assertNull(find(rainbow, 374));
            assertEquals(32, find(rainbow, 375).time);
            assertEquals(375, find(rainbow, 375).amount);
            assertEquals(2, find(rainbow, 375).result.getCount());
            assertEquals(PACK_RECIPE, find(FluidRegistry.WATER, 5).id);
            assertSame(Items.CLAY_BALL, find(FluidRegistry.WATER, 5).result.getItem());

            SolidificationRecipes.publish(SolidificationRecipes.prepare(pack));
            assertNull(find(FluidRegistry.WATER, 5));
            assertNull(find(rainbow, 375));
            assertEquals(200, find(rainbow, 1000).time);
            assertEquals(1, find(rainbow, 1000).result.getCount());
        }

        public static void sizedIngredients() throws IOException {
            ResourceLocation second = id("a:second");
            ResourceLocation first = id("z:first");
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(second, recipe("\"minecraft:water\"", ",\"amount\":10", "\"minecraft:stick\"", ",\"time\":0"));
            pack.put(first, recipe("[\"minecraft:water\",\"minecraft:lava\"]", "",
                    "{\"id\":\"minecraft:brick\",\"count\":4,\"components\":{}}", ",\"time\":-1"));
            SolidificationRecipes.publish(SolidificationRecipes.prepare(pack));
            assertNull(find(FluidRegistry.WATER, 9));
            assertEquals(second, find(FluidRegistry.WATER, 999).id);
            assertEquals(0, find(FluidRegistry.WATER, 10).time);
            for (Fluid fluid : Arrays.asList(FluidRegistry.WATER, FluidRegistry.LAVA)) {
                SolidificationRecipes.Recipe result = find(fluid, 1000);
                assertEquals(first, result.id);
                assertEquals(200, result.time); // fieldOf().orElse(), not a strict optional field
                assertEquals(1000, result.amount);
                assertSame(Items.BRICK, result.result.getItem());
                assertEquals(4, result.result.getCount());
            }
        }

        public static void tags() throws IOException {
            SolidificationRecipes.load();
            ResourceLocation tag = id("garden:ingredient");
            ResourceLocation key = id("garden:mine");
            // #c:honey matches the port's accepted honey variants unless replaced by the caller's resolved tag.
            JsonObject builtIn = recipe("\"#c:honey\"", ",\"amount\":2", "\"stick\"", "");
            SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(key, builtIn)));
            assertEquals(key, find(honey("catnip_honey"), 2).id);
            assertNull(find(FluidRegistry.WATER, 2));

            List<Fluid> members = new ArrayList<>(Arrays.asList(FluidRegistry.WATER, FluidRegistry.LAVA, honey("honey")));
            Map<ResourceLocation, List<Fluid>> tags = new LinkedHashMap<>();
            tags.put(tag, members);
            String ingredient = "{\"neoforge:ingredient_type\":\"neoforge:difference\",\"base\":{"
                    + "\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[\"#garden:ingredient\","
                    + "[\"minecraft:water\",\"minecraft:lava\"]]},\"subtracted\":\"minecraft:water\"}";
            SolidificationRecipes.Prepared next = SolidificationRecipes.prepare(
                    Collections.singletonMap(key, recipe(ingredient, ",\"amount\":2", "\"stick\"", "")), tags);
            members.clear();
            SolidificationRecipes.publish(next);
            assertNull(find(honey("honey"), 2));
            assertNull(find(FluidRegistry.WATER, 2));
            assertEquals(key, find(FluidRegistry.LAVA, 2).id);

            next = SolidificationRecipes.prepare(Collections.singletonMap(key, builtIn),
                    Collections.singletonMap(id("c:honey"), Collections.emptyList()));
            assertTrue(next.ids().contains(key));
            SolidificationRecipes.publish(next);
            assertNull(find(honey("catnip_honey"), 2));
        }

        public static void masks() throws IOException {
            SolidificationRecipes.load();
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(RAINBOW, json("{\"type\":\"minecraft:crafting_shaped\"}"));
            pack.put(STAR, json("{\"type\":\"resourcefulbees:solidification\",\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}"));
            ResourceLocation compat = id("resourcefulbees:compat/solidification_honey_to_block_cyclic");
            pack.put(compat, recipe("\"cyclic:honey\"", ",\"amount\":1000", "{\"id\":\"minecraft:honey_block\"}",
                    ",\"neoforge:conditions\":[{\"type\":\"neoforge:mod_loaded\",\"modid\":\"cyclic\"}]"));
            SolidificationRecipes.Prepared next = SolidificationRecipes.prepare(pack);
            assertFalse(next.ids().contains(compat));
            assertNotNull(find(honey("rainbow_honey"), 1000));
            SolidificationRecipes.publish(next);
            assertNull(find(honey("rainbow_honey"), 1000));
            assertNull(find(honey("starry_honey"), 1000));
            assertNotNull(find(honey("honey"), 1000));
        }

        public static void rollback() throws IOException {
            JsonObject valid = recipe("\"minecraft:water\"", ",\"amount\":5", "{\"id\":\"stick\",\"count\":3}", "");
            SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(PACK_RECIPE, valid)));
            find(FluidRegistry.WATER, 5).result.setCount(19);
            // The old snapshot survives a failure after other valid candidates have already been decoded.
            Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
            pack.put(RAINBOW, recipe("\"resourcefulbees:rainbow_honey_fluid_source\"", ",\"amount\":1", "\"clay_ball\"", ""));
            ResourceLocation bad = id("garden:broken/bad");
            for (JsonObject invalid : Arrays.asList(
                    recipe("\"minecraft:water\"", ",\"amount\":0", "\"stick\"", ""),
                    recipe("\"garden:water\"", "", "\"stick\"", ""),
                    recipe("\"#garden:unknown\"", "", "\"stick\"", ""),
                    recipe("[]", "", "\"stick\"", ""),
                    recipe("\"minecraft:water\"", "", "\"garden:missing\"", ""),
                    recipe("\"minecraft:water\"", "", "{\"id\":\"stick\",\"count\":100}", ""),
                    recipe("\"minecraft:water\"", "", "{\"id\":\"stick\",\"components\":{\"minecraft:damage\":1}}", ""))) {
                pack.put(bad, invalid);
                IOException failure = assertThrows(IOException.class, () -> SolidificationRecipes.prepare(pack));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/garden/recipe/broken/bad.json"));
                assertEquals(3, find(FluidRegistry.WATER, 5).result.getCount());
                assertNull(find(honey("rainbow_honey"), 1));
            }
        }

        public static void defaultTickBoundary() throws IOException {
            SolidificationRecipes.load();
            TileSolidificationChamber tile = new ChamberWorld().tile;
            assertEquals(2000, tile.tank().fill(new FluidStack(honey("honey"), 2000), true));

            tick(tile, 200);
            assertEquals("no debit at the bundled recipe's elapsed-time boundary", 2000, tile.tank().getFluidAmount());
            assertTrue(tile.output().getStackInSlot(0).isEmpty());
            assertEquals(200, tile.processTime());
            tick(tile, 1);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertSame(FFDItems.HONEY_BLOCK, tile.output().getStackInSlot(0).getItem());
            assertEquals(1, tile.output().getStackInSlot(0).getCount());
            assertEquals(0, tile.processTime());

            tick(tile, 200);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertEquals(1, tile.output().getStackInSlot(0).getCount());
            tick(tile, 1);
            assertEquals(0, tile.tank().getFluidAmount());
            assertEquals(2, tile.output().getStackInSlot(0).getCount());
        }

        public static void committedBatchUpdate() throws IOException {
            SolidificationRecipes.load();
            ChamberWorld world = new ChamberWorld();
            TileSolidificationChamber tile = world.tile;
            assertEquals(1000, tile.tank().fill(new FluidStack(honey("honey"), 1000), true));
            tick(tile, 200);
            assertFfdOutput(tile, 1000, 0);
            world.tankUpdates.clear();
            tick(tile, 1);
            assertFfdOutput(tile, 0, 1);
            assertEquals("the block update must see both stores committed",
                    Collections.singletonList("0/1"), world.tankUpdates);
        }

        public static void refusedBatchDrain() throws IOException {
            TileSolidificationChamber tile = fastChamber(1);
            tile.tank().setCanDrain(false);
            tick(tile, 2);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertTrue(tile.output().getStackInSlot(0).isEmpty());
            assertEquals(2, tile.processTime());

            tile.tank().setCanDrain(true);
            tick(tile, 1);
            assertEquals(750, tile.tank().getFluidAmount());
            assertSame(Items.IRON_INGOT, tile.output().getStackInSlot(0).getItem());
            assertEquals(1, tile.output().getStackInSlot(0).getCount());
            assertEquals(0, tile.processTime());
        }

        public static void shortTickBoundary() throws IOException {
            TileSolidificationChamber tile = fastChamber(1);
            for (int batch = 0; batch < 4; batch++) {
                int before = 1000 - batch * 250;
                tick(tile, 1);
                assertEquals("time 1 cannot debit on the first eligible tick of a batch", before, tile.tank().getFluidAmount());
                assertEquals(batch, tile.output().getStackInSlot(0).getCount());
                assertEquals(1, tile.processTime());
                tick(tile, 1);
                assertEquals(before - 250, tile.tank().getFluidAmount());
                assertEquals(batch + 1, tile.output().getStackInSlot(0).getCount());
                assertSame(Items.IRON_INGOT, tile.output().getStackInSlot(0).getItem());
                assertEquals(0, tile.processTime());
            }
        }

        public static void zeroTickBoundary() throws IOException {
            TileSolidificationChamber tile = fastChamber(0);
            tile.output().setStackInSlot(0, new ItemStack(Items.STICK));
            tick(tile, 1);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertSame(Items.STICK, tile.output().getStackInSlot(0).getItem());
            tile.output().setStackInSlot(0, ItemStack.EMPTY);
            tick(tile, 1);
            assertEquals(750, tile.tank().getFluidAmount());
            assertSame(Items.IRON_INGOT, tile.output().getStackInSlot(0).getItem());
            assertEquals(1, tile.output().getStackInSlot(0).getCount());
            assertEquals(0, tile.processTime());
        }

        private static TileSolidificationChamber fastChamber(int time) throws IOException {
            publishRainbow(recipe("\"resourcefulbees:rainbow_honey_fluid_source\"", ",\"amount\":250",
                    "{\"id\":\"minecraft:iron_ingot\"}", ",\"time\":" + time));
            return filledChamber(honey("rainbow_honey"));
        }

        public static void resultComponents() throws IOException {
            Fluid rainbow = honey("rainbow_honey");
            JsonObject definition = rainbowOutput("minecraft:iron_pickaxe", 1,
                    "{\"unbreakable\":{},\"minecraft:damage\":7,\"repair_cost\":3}");
            SolidificationRecipes.Prepared prepared = SolidificationRecipes.prepare(Collections.singletonMap(RAINBOW, definition));
            definition.getAsJsonObject("result").getAsJsonObject("components").addProperty("minecraft:damage", 31);
            SolidificationRecipes.publish(prepared);
            ItemStack template = find(rainbow, 250).result;
            assertNativeTool(template);
            template.setRepairCost(99); // A machine caller cannot mutate the prepared template or display snapshot.
            MachineDisplays.Solidification display = prepared.displays().stream().filter(row -> RAINBOW.equals(row.id)).findFirst().get();
            assertNativeTool(display.result());
            assertNativeTool(find(rainbow, 250).result);

            TileSolidificationChamber tile = filledChamber(rainbow);
            tick(tile, 3);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertTrue(tile.output().getStackInSlot(0).isEmpty());
            tick(tile, 1);
            assertEquals(750, tile.tank().getFluidAmount());
            assertNativeTool(tile.output().getStackInSlot(0));

            TileSolidificationChamber restored = new TileSolidificationChamber();
            restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
            assertEquals(750, restored.tank().getFluidAmount());
            assertNativeTool(restored.output().getStackInSlot(0));

            for (String patch : Arrays.asList("null", "{}", "{\"minecraft:repair_cost\":2}")) {
                publishRainbow(rainbowOutput("minecraft:honey_block", 1, patch));
                ItemStack alias = find(rainbow, 250).result;
                assertSame(FFDItems.HONEY_BLOCK, alias.getItem());
                assertEquals(patch.contains("repair_cost") ? 2 : 0, alias.getRepairCost());
            }
        }

        public static void invalidComponents() throws IOException {
            publishRainbow(rainbowOutput("minecraft:iron_pickaxe", 1, "{\"damage\":7,\"repair_cost\":3,\"unbreakable\":{}}"));
            SolidificationRecipes.Prepared live = SolidificationRecipes.current();
            String[][] cases = {
                    {"minecraft:stick", "{\"minecraft:damage\":7}", "requires a damageable item"},
                    {"minecraft:iron_pickaxe", "{\"minecraft:damage\":-1}", "minecraft:damage"},
                    {"minecraft:iron_pickaxe", "{\"minecraft:damage\":999}", "exceeds the legacy max damage"},
                    {"minecraft:iron_pickaxe", "{\"minecraft:repair_cost\":-1}", "minecraft:repair_cost"},
                    {"minecraft:iron_pickaxe", "{\"minecraft:unbreakable\":true}", "minecraft:unbreakable"},
                    {"minecraft:iron_pickaxe", "{\"damage\":7,\"minecraft:damage\":8}", "Duplicate item component minecraft:damage"},
                    {"minecraft:iron_pickaxe", "{\"!minecraft:damage\":{}}", "!minecraft:damage"},
                    {"minecraft:iron_pickaxe", "{\"minecraft:lore\":[]}", "minecraft:lore"},
                    {"resourcefulbees:bee_jar", "[]", "result.components"}
            };
            for (String[] invalid : cases) {
                JsonObject definition = rainbowOutput(invalid[0], 1, invalid[1]);
                IOException failure = assertThrows(IOException.class, () -> SolidificationRecipes.prepare(Collections.singletonMap(RAINBOW, definition)));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/resourcefulbees/recipe/solidification/rainbow_honey_block.json"));
                assertTrue(failure.getMessage(), failure.getMessage().contains(invalid[2]));
                assertSame(live, SolidificationRecipes.current());
                assertNativeTool(find(honey("rainbow_honey"), 250).result);
            }
        }

        public static void blockedOutput() throws IOException {
            Fluid rainbow = honey("rainbow_honey");
            publishRainbow(rainbowOutput("minecraft:iron_ingot", 2, "{\"minecraft:repair_cost\":3}"));
            TileSolidificationChamber tile = filledChamber(rainbow);
            ItemStack matching = find(rainbow, 250).result;
            assertEquals(64, matching.getMaxStackSize());
            tick(tile, 3); // Stop just before completion, then introduce an incompatible result.
            assertEquals(3, tile.processTime());
            ItemStack different = matching.copy();
            different.setRepairCost(4);
            assertTrue(ItemStack.areItemsEqual(matching, different));
            assertFalse(ItemStack.areItemStackTagsEqual(matching, different));
            assertBlocked(tile, different);

            ItemStack tooFull = matching.copy();
            tooFull.setCount(63); // A two-item batch cannot fit, even when all data matches.
            assertBlocked(tile, tooFull);

            matching.setCount(62);
            tile.output().setStackInSlot(0, matching);
            tick(tile, 3); // A newly unblocked output must accumulate the full elapsed time again.
            assertEquals(1000, tile.tank().getFluidAmount());
            assertEquals(62, tile.output().getStackInSlot(0).getCount());
            tick(tile, 1);
            ItemStack merged = tile.output().getStackInSlot(0);
            assertEquals(64, merged.getCount());
            assertEquals(3, merged.getRepairCost());
            assertEquals(750, tile.tank().getFluidAmount());
            tick(tile, 4);
            assertEquals(750, tile.tank().getFluidAmount());
            assertEquals(64, tile.output().getStackInSlot(0).getCount());
        }

        public static void customDataOutput() throws IOException {
            NBTTagCompound expected = new NBTTagCompound();
            expected.setString("quest_batch", "rainbow");
            expected.setLong("serial", 4294967337L);
            expected.setByte("Damage", (byte) 91);
            expected.setByte("RepairCost", (byte) 77);
            expected.setBoolean("Unbreakable", false);
            NBTTagCompound display = new NBTTagCompound();
            display.setString("Name", "Not the tool name");
            expected.setTag("display", display);
            JsonObject definition = rainbowOutput("minecraft:iron_pickaxe", 1,
                    "{\"damage\":7,\"repair_cost\":3,\"unbreakable\":{},\"minecraft:custom_data\":{"
                            + "\"quest_batch\":\"rainbow\",\"serial\":4294967337,\"Damage\":91,\"RepairCost\":77,"
                            + "\"Unbreakable\":false,\"display\":{\"Name\":\"Not the tool name\"}}}");
            for (boolean snbt : new boolean[] {false, true}) {
                if (snbt) definition.getAsJsonObject("result").getAsJsonObject("components").addProperty(CUSTOM_DATA, expected.toString());
                publishRainbow(definition);
                TileSolidificationChamber tile = filledChamber(honey("rainbow_honey"));
                tick(tile, 4);
                ItemStack stack = tile.output().getStackInSlot(0);
                assertNativeTool(stack);
                assertFalse(stack.hasDisplayName()); // The payload's display is not an actual name override.
                assertFalse(stack.getTagCompound().hasKey("Damage"));
                assertEquals(expected, stack.getSubCompound(CUSTOM_DATA)); // Verify values and NBT types together.
                assertEquals(750, tile.tank().getFluidAmount());

                TileSolidificationChamber restored = new TileSolidificationChamber();
                restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
                ItemStack saved = restored.output().getStackInSlot(0);
                assertTrue(ItemStack.areItemStacksEqual(stack, saved));
                assertEquals(expected, saved.getSubCompound(CUSTOM_DATA));
                assertEquals(750, restored.tank().getFluidAmount());
            }
        }

        public static void customDataStacking() throws IOException {
            publishRainbow(rainbowOutput("minecraft:iron_ingot", 2, "{\"minecraft:custom_data\":{\"quest_batch\":\"rainbow\"}}"));
            TileSolidificationChamber tile = filledChamber(honey("rainbow_honey"));
            ItemStack wrong = new ItemStack(Items.IRON_INGOT, 62);
            wrong.getOrCreateSubCompound(CUSTOM_DATA).setString("quest_batch", "other");
            ItemStack matching = wrong.copy();
            matching.getOrCreateSubCompound(CUSTOM_DATA).setString("quest_batch", "rainbow");
            assertTrue(ItemStack.areItemsEqual(wrong, matching));
            assertFalse(ItemStack.areItemStackTagsEqual(wrong, matching));
            assertBlocked(tile, wrong); // Space for two in both cases; only the batch NBT differs.

            tile.output().setStackInSlot(0, matching);
            tick(tile, 3);
            assertEquals(1000, tile.tank().getFluidAmount());
            assertEquals(62, tile.output().getStackInSlot(0).getCount());
            tick(tile, 1);
            ItemStack expected = matching.copy();
            expected.setCount(64);
            assertTrue(ItemStack.areItemStacksEqual(expected, tile.output().getStackInSlot(0)));
            assertEquals(750, tile.tank().getFluidAmount());
        }

        public static void invalidCustomData() throws IOException {
            publishRainbow(rainbowOutput("minecraft:iron_ingot", 2, "{\"minecraft:custom_data\":{\"quest_batch\":\"rainbow\"}}"));
            SolidificationRecipes.Prepared live = SolidificationRecipes.current();
            Fluid rainbow = honey("rainbow_honey");
            for (String value : Arrays.asList("42", "[]", "null", "{\"quest_batch\":null}", "\"{quest_batch:\"")) {
                JsonObject invalid = rainbowOutput("minecraft:iron_ingot", 2, "{\"minecraft:custom_data\":" + value + "}");
                IOException failure = assertThrows(value, IOException.class, () -> publishRainbow(invalid));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/resourcefulbees/recipe/solidification/rainbow_honey_block.json"));
                assertTrue(failure.getMessage(), failure.getMessage().contains("Invalid item component minecraft:custom_data"));
                assertSame(live, SolidificationRecipes.current());
                assertEquals("rainbow", find(rainbow, 250).result.getSubCompound(CUSTOM_DATA).getString("quest_batch"));
            }
        }

        public static void holderIntersectionOutput() throws IOException {
            ResourceLocation key = id("garden:solidification/intersection");
            ResourceLocation eligibleTag = id("garden:eligible_honey");
            Fluid rainbow = honey("rainbow_honey"), catnip = honey("catnip_honey"), starry = honey("starry_honey");
            String tag = "\"#garden:eligible_honey\"";
            String nested = holderIntersection("[\"resourcefulbees:rainbow_honey_fluid_source\","
                    + "\"resourcefulbees:starry_honey_fluid_source\"]");
            // The donor encoder wraps non-object children when their serialization types differ.
            String encodedTag = "{\"type\":\"neoforge:or\",\"values\":[" + tag + "]}";
            for (String left : Arrays.asList(tag, encodedTag)) {
                List<Fluid> eligible = new ArrayList<>(Arrays.asList(rainbow, catnip));
                JsonObject entry = recipe(holderIntersection(left + "," + nested), ",\"amount\":250",
                        "{\"id\":\"minecraft:honey_block\",\"count\":2}", ",\"time\":2");
                SolidificationRecipes.Prepared prepared = SolidificationRecipes.prepare(Collections.singletonMap(key, entry),
                        Collections.singletonMap(eligibleTag, eligible));
                eligible.clear();
                SolidificationRecipes.publish(prepared);

                MachineDisplays.Solidification row = prepared.displays().stream().filter(display -> key.equals(display.id))
                        .findFirst().orElseThrow(AssertionError::new);
                assertEquals(Collections.singleton(rainbow), row.fluids);
                assertEquals(250, row.amount);
                assertSame(FFDItems.HONEY_BLOCK, row.result().getItem());
                for (Fluid fluid : Arrays.asList(rainbow, catnip, starry)) {
                    TileSolidificationChamber tile = new ChamberWorld().tile;
                    assertEquals(375, tile.tank().fill(new FluidStack(fluid, 375), true));
                    tick(tile, 6);
                    ItemStack output = tile.output().getStackInSlot(0);
                    if (fluid == rainbow) {
                        assertSame(FFDItems.HONEY_BLOCK, output.getItem());
                        assertEquals(2, output.getCount());
                        assertEquals(125, tile.tank().getFluidAmount());
                    } else {
                        assertTrue(output.isEmpty());
                        assertEquals(375, tile.tank().getFluidAmount());
                    }
                }
            }
        }

        public static void holderIntersectionEmptyTag() throws IOException {
            ResourceLocation key = id("garden:solidification/inactive");
            String ingredient = holderIntersection("\"#garden:empty\",\"resourcefulbees:rainbow_honey_fluid_source\"");
            SolidificationRecipes.Prepared prepared = SolidificationRecipes.prepare(
                    Collections.singletonMap(key, recipe(ingredient, ",\"amount\":250", "\"stick\"", "")),
                    Collections.singletonMap(id("garden:empty"), Collections.emptyList()));
            assertTrue(prepared.ids().contains(key));
            assertFalse(prepared.displays().stream().anyMatch(display -> key.equals(display.id)));
            SolidificationRecipes.publish(prepared);
            assertNull(find(honey("rainbow_honey"), 375));
        }

        public static void invalidHolderIntersection() throws IOException {
            SolidificationRecipes.load();
            SolidificationRecipes.Prepared active = SolidificationRecipes.current();
            ResourceLocation key = id("garden:solidification/broken");
            Map<String, String> malformed = ImmutableMap.of(
                    "{\"type\":\"neoforge:and\",\"values\":\"minecraft:water\"}", "Expected a list for holder set values",
                    holderIntersection(""), "Empty fluid holder intersection",
                    holderIntersection("\"minecraft:water\",\"minecraft:lava\""), "Empty fluid holder intersection",
                    holderIntersection("[],\"#garden:missing\""), "Unknown fluid tag #garden:missing",
                    holderIntersection("{\"neoforge:ingredient_type\":\"neoforge:intersection\",\"children\":[\"minecraft:water\"]}"),
                    "Expected a fluid holder set");
            for (Map.Entry<String, String> input : malformed.entrySet()) {
                JsonObject bad = recipe(input.getKey(), ",\"amount\":250", "\"stick\"", "");
                IOException failure = assertThrows(IOException.class,
                        () -> SolidificationRecipes.prepare(Collections.singletonMap(key, bad)));
                assertTrue(failure.getMessage(), failure.getMessage().contains("data/garden/recipe/solidification/broken.json"));
                assertTrue(failure.getMessage(), failure.getMessage().contains(input.getValue()));
                assertSame(active, SolidificationRecipes.current());
            }
        }

        private static String holderIntersection(String values) {
            return "{\"type\":\"neoforge:and\",\"values\":[" + values + "]}";
        }

        public static void liveBlockData() throws Exception {
            publishBlockDataRecipe();
            TileSolidificationChamber tile = blockDataChamber(375);
            tick(tile, 3);
            assertEquals(3, tile.processTime());
            assertFfdOutput(tile, 375, 0);
            NBTTagCompound before = tile.writeToNBT(new NBTTagCompound());
            World world = tile.getWorld();
            // Exercise the stock command's actual in-place read, not a simulated save/reopen.
            new CommandBlockData().execute(null, new ICommandSender() {
                @Override public String getName() { return "solidification-test"; }
                @Override public boolean canUseCommand(int level, String command) { return true; }
                @Override public World getEntityWorld() { return world; }
                @Override public MinecraftServer getServer() { return null; }
            }, new String[] {"0", "64", "0", "{r71_witness:1b}"});
            assertSame(tile, world.getTileEntity(tile.getPos()));
            assertEquals(before, tile.writeToNBT(new NBTTagCompound()));

            tick(tile, 1);
            assertFfdOutput(tile, 125, 2);
            assertEquals(0, tile.processTime());
        }

        public static void freshBlockData() throws IOException {
            publishBlockDataRecipe();
            TileSolidificationChamber tile = blockDataChamber(625);
            tick(tile, 7); // First batch finished on 4; second batch is one eligible tick from finishing.
            assertEquals(3, tile.processTime());
            assertFfdOutput(tile, 375, 2);

            TileSolidificationChamber reopened = new ChamberWorld().tile;
            reopened.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
            assertFfdOutput(reopened, 375, 2);
            assertEquals(0, reopened.processTime());
            tick(reopened, 3);
            assertFfdOutput(reopened, 375, 2);
            tick(reopened, 1);
            assertFfdOutput(reopened, 125, 4);
            assertEquals(0, reopened.processTime());
        }

        private static void assertFfdOutput(TileSolidificationChamber tile, int amount, int count) {
            assertEquals("remaining mB", amount, tile.tank().getFluidAmount());
            ItemStack result = tile.output().getStackInSlot(0);
            assertEquals("FFD honey blocks", count, result.getCount());
            if (count == 0) assertTrue(result.isEmpty());
            else assertSame(FFDItems.HONEY_BLOCK, result.getItem());
        }

        private static void publishBlockDataRecipe() throws IOException {
            SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(
                    id("rbr71:solidification/live_blockdata"), recipe("\"resourcefulbees:honey_fluid_source\"", ",\"amount\":250",
                            "{\"id\":\"minecraft:honey_block\",\"count\":2}", ",\"time\":3"))));
        }

        private static TileSolidificationChamber blockDataChamber(int amount) {
            TileSolidificationChamber tile = new ChamberWorld().tile;
            assertEquals(amount, tile.tank().fill(new FluidStack(honey("honey"), amount), true));
            return tile;
        }

        private static void assertBlocked(TileSolidificationChamber tile, ItemStack existing) {
            ItemStack expected = existing.copy();
            tile.output().setStackInSlot(0, existing);
            tick(tile, 4);
            assertEquals(0, tile.processTime());
            assertEquals(1000, tile.tank().getFluidAmount());
            assertTrue(ItemStack.areItemStacksEqual(expected, tile.output().getStackInSlot(0)));
        }

        private static void assertNativeTool(ItemStack stack) {
            assertSame(Items.IRON_PICKAXE, stack.getItem());
            assertEquals(1, stack.getCount());
            assertEquals(7, stack.getItemDamage());
            assertEquals(3, stack.getRepairCost());
            assertTrue(stack.getTagCompound().getBoolean("Unbreakable"));
            assertFalse(stack.isItemStackDamageable());
            assertFalse(stack.getTagCompound().hasKey("resourcefulbees:template_components"));
        }

        private static TileSolidificationChamber filledChamber(Fluid fluid) {
            TileSolidificationChamber tile = new ChamberWorld().tile;
            assertEquals(1000, tile.tank().fill(new FluidStack(fluid, 1000), true));
            return tile;
        }

        private static void tick(TileSolidificationChamber tile, int times) {
            for (int step = 0; step < times; step++) tile.update();
        }

        private static void publishRainbow(JsonObject definition) throws IOException {
            SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(RAINBOW, definition)));
        }

        private static JsonObject rainbowOutput(String item, int count, String patch) {
            return recipe("\"resourcefulbees:rainbow_honey_fluid_source\"", ",\"amount\":250",
                    "{\"id\":\"" + item + "\",\"count\":" + count + ",\"components\":" + patch + "}", ",\"time\":3");
        }

        private static Fluid honey(String stem) {
            Fluid fluid = HoneyContent.fromUpstream(id("resourcefulbees:" + stem + "_fluid_source"));
            assertNotNull(stem, fluid);
            return fluid;
        }
        private static SolidificationRecipes.Recipe find(Fluid fluid, int amount) {
            return SolidificationRecipes.find(new FluidStack(fluid, amount));
        }
        private static ResourceLocation id(String value) {
            String[] parts = value.split(":", 2);
            return new ResourceLocation(parts[0], parts[1]);
        }
        private static JsonObject json(String value) { return new JsonParser().parse(value).getAsJsonObject(); }
        private static JsonObject recipe(String ingredient, String amount, String result, String extra) {
            return json("{\"type\":\"resourcefulbees:solidification\",\"fluid\":{\"ingredient\":" + ingredient + amount
                    + "},\"result\":" + result + extra + "}");
        }
    }

    /** In-memory logical server side only. No chunk, save, network or Minecraft process. */
    private static final class ChamberWorld extends World {
        private static final BlockPos POS = new BlockPos(0, 64, 0);
        private final TileSolidificationChamber tile = new TileSolidificationChamber();
        private final List<String> tankUpdates = new ArrayList<>();

        ChamberWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "solidification"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            tile.setWorld(this);
            tile.setPos(POS);
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : null; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public void notifyBlockUpdate(BlockPos pos, IBlockState before, IBlockState after, int flags) {
            if (POS.equals(pos)) tankUpdates.add(tile.tank().getFluidAmount() + "/" + tile.output().getStackInSlot(0).getCount());
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
