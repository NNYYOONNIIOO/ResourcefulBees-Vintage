package com.teamresourceful.resourcefulbees.hive;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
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
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class HiveRecipesTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void bootstrap() throws Throwable {
        // Isolate the FFD registry fixtures and the active recipe snapshot from other suites.
        isolated = new URLClassLoader(((URLClassLoader) HiveRecipesTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void archivedRecipeBindsNativeFfdBeeAndCombItemsAtAllTiers() throws Throwable { run("archived"); }
    @Test public void sameIdReplacesMasksAndRestoresTheNativeDefault() throws Throwable { run("overlays"); }
    @Test public void firstBeeMatchDoesNotContinueToLaterRecipesOrFallbackForAnAbsentTier() throws Throwable { run("firstMatch"); }
    @Test public void generatedCombVariationUsesItsUpstreamIdAndNormalRecipeOrder() throws Throwable { run("generated"); }
    @Test public void literalEntityListsAndResolvedTagsUseExactRegisteredIdentities() throws Throwable { run("selectors"); }
    @Test public void invalidCandidateNeverChangesLiveOutputs() throws Throwable { run("invalidCandidate"); }
    @Test public void nativeNestReleaseUsesCurrentRecipeWithoutReplacingStoredCombs() throws Throwable { run("nestDelivery"); }
    @Test public void apiaryNectarDeliveryUsesTheSelectedTierAndKeepsEarlierInventory() throws Throwable { run("apiaryDelivery"); }
    @Test public void nestRecipeComponentsReachReleasedCombAndItsStoredNbt() throws Throwable { run("nestComponents"); }
    @Test public void apiaryRecipeComponentsControlStackingAndReachDisplayRows() throws Throwable { run("apiaryComponents"); }

    private static void run(String name) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(name).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation VANILLA = rb("hive/vanilla_hive_output");
        private static final ResourceLocation COAL = rb("coal_bee");
        private static final ResourceLocation COAL_GENERATED = rb("hive/coal_bee_hive_output");
        private static final ResourceLocation CUSTOM = new ResourceLocation("x", "pack_bee");
        private static final ResourceLocation FIRST = new ResourceLocation("z", "a_favorite");
        private static Item ffdComb, ffdBlock, coalComb, coalBlock;

        public static void register() throws Exception {
            Bootstrap.register();
            assertFalse("The bundled native recipe is optional when FFD's native bee is disabled",
                    HiveRecipes.prepare(Collections.emptyMap()).ids().contains(VANILLA));
            BundledDefaults definitions = BundledDefaults.load(false, false);
            PortContent.loadCombVariations(definitions);
            BeeContent.load(definitions);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(FFDEntities.BEE_ID));
            ForgeRegistries.ENTITIES.register(new EntityEntry(PackBee.class, "pack_fixture").setRegistryName(CUSTOM));
            // FFD's item holder itself needs its LaunchWrapper creative-tab remapping. The IDs are
            // those registered by pinned FFD 9963505; the bee entity class is the actual FFD class.
            ffdComb = registerItem(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "honeycomb"));
            ffdBlock = registerItem(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "honeycomb_block"));
            coalComb = registerItem(rb("coal_honeycomb"));
            coalBlock = registerItem(rb("coal_honeycomb_block"));
            GameRegistry.registerTileEntity(TileResourcefulNest.class, rb("fixture_nest"));
            GameRegistry.registerTileEntity(TileApiary.class, rb("fixture_apiary"));
        }

        public static void archived() throws Exception {
            HiveRecipes.Prepared before = HiveRecipes.current();
            HiveRecipes.Prepared bundled = HiveRecipes.prepare(Collections.emptyMap());
            assertSame(before, HiveRecipes.current());
            assertTrue(bundled.ids().contains(VANILLA));
            assertThrows(UnsupportedOperationException.class, bundled.ids()::clear);
            HiveRecipes.publish(bundled);
            EntityBee bee = nativeBee();
            for (HiveTier tier : HiveTier.values()) assertStack(ffdComb, 1, HiveRecipes.hiveOutput(tier, bee));
            assertStack(ffdComb, 8, HiveRecipes.apiaryOutput(ApiaryTier.ONE, bee));
            assertStack(ffdComb, 16, HiveRecipes.apiaryOutput(ApiaryTier.TWO, bee));
            assertStack(ffdBlock, 4, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));
            assertStack(ffdBlock, 8, HiveRecipes.apiaryOutput(ApiaryTier.FOUR, bee));
            HiveRecipes.apiaryOutput(ApiaryTier.TWO, bee).setCount(2);
            assertStack(ffdComb, 16, HiveRecipes.apiaryOutput(ApiaryTier.TWO, bee));
        }

        public static void overlays() throws Exception {
            EntityBee bee = nativeBee();
            HiveRecipes.publish(prepare(VANILLA, rule("\"farmers_future_delight:bee\"", "\"resourcefulbees:t1\":\"iron_ingot\"", "")));
            assertStack(Items.IRON_INGOT, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
            PortConfig.ApiaryOutput savedType = PortConfig.apiary.tierThreeApiaryOutput;
            int savedQuantity = PortConfig.apiary.tierThreeApiaryQuantity;
            try {
                PortConfig.apiary.tierThreeApiaryOutput = PortConfig.ApiaryOutput.COMB;
                PortConfig.apiary.tierThreeApiaryQuantity = 7;
                HiveRecipes.publish(prepare(VANILLA, retyped()));
                assertFalse(HiveRecipes.current().ids().contains(VANILLA));
                assertStack(ffdComb, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
                assertStack(ffdComb, 7, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));

                JsonObject disabled = json("{\"type\":\"resourcefulbees:hive\",\"neoforge:conditions\":[{"
                        + "\"type\":\"neoforge:not\",\"value\":{\"type\":\"neoforge:always\"}}]}");
                HiveRecipes.publish(prepare(VANILLA, disabled));
                assertFalse(HiveRecipes.current().ids().contains(VANILLA));
                assertStack(ffdComb, 7, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));

                HiveRecipes.publish(HiveRecipes.prepare(Collections.emptyMap()));
                assertTrue(HiveRecipes.current().ids().contains(VANILLA));
                assertStack(ffdBlock, 4, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));
            } finally {
                PortConfig.apiary.tierThreeApiaryOutput = savedType;
                PortConfig.apiary.tierThreeApiaryQuantity = savedQuantity;
            }
        }

        public static void firstMatch() throws Exception {
            EntityBee bee = nativeBee();
            Map<ResourceLocation, JsonObject> recipes = new LinkedHashMap<>();
            recipes.put(new ResourceLocation("a", "zz_other"), rule("\"minecraft:bee\"",
                    "\"resourcefulbees:t2\":\"diamond\"", "\"resourcefulbees:t1\":\"emerald\""));
            recipes.put(FIRST, rule("\"minecraft:bee\"", "\"resourcefulbees:t1\":\"paper\"", ""));
            HiveRecipes.publish(HiveRecipes.prepare(recipes));
            assertStack(Items.PAPER, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
            assertTrue(HiveRecipes.hiveOutput(HiveTier.TWO, bee).isEmpty());
            assertTrue(HiveRecipes.apiaryOutput(ApiaryTier.ONE, bee).isEmpty());

            recipes.put(new ResourceLocation("a", FIRST.getResourcePath()), rule("\"minecraft:bee\"",
                    "\"resourcefulbees:t1\":\"gold_ingot\"", ""));
            HiveRecipes.publish(HiveRecipes.prepare(recipes));
            assertStack(Items.GOLD_INGOT, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
        }

        public static void generated() throws Exception {
            EntityResourcefulBee bee = coalBee(new TestWorld(Blocks.AIR));
            JsonObject output = rule("\"resourcefulbees:coal_bee\"", "\"resourcefulbees:t1\":\"diamond\"", "");
            HiveRecipes.publish(prepare(new ResourceLocation("pack", "zz_follows_defaults"), output));
            assertTrue(HiveRecipes.current().ids().contains(COAL_GENERATED));
            assertStack(coalComb, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
            assertStack(coalBlock, 4, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));

            HiveRecipes.publish(prepare(COAL_GENERATED, output));
            assertStack(Items.DIAMOND, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
            assertTrue(HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee).isEmpty());

            HiveRecipes.publish(prepare(COAL_GENERATED, retyped()));
            assertFalse(HiveRecipes.current().ids().contains(COAL_GENERATED));
            assertStack(coalComb, 1, HiveRecipes.hiveOutput(HiveTier.ONE, bee));
            assertStack(coalBlock, 4, HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee));
        }

        public static void selectors() throws Exception {
            TestWorld world = new TestWorld(Blocks.AIR);
            EntityBee packBee = (EntityBee) EntityList.createEntityByIDFromName(CUSTOM, world);
            assertEquals(CUSTOM, EntityList.getKey(packBee));
            EntityBee nativeBee = nativeBee();
            EntityResourcefulBee coalBee = coalBee(world);
            JsonObject list = rule("[\"x:pack_bee\",\"minecraft:bee\"]", "\"resourcefulbees:t1\":\"iron_ingot\"", "");
            HiveRecipes.publish(prepare(FIRST, list));
            assertStack(Items.IRON_INGOT, 1, HiveRecipes.hiveOutput(HiveTier.ONE, packBee));
            assertStack(Items.IRON_INGOT, 1, HiveRecipes.hiveOutput(HiveTier.ONE, nativeBee));
            assertStack(coalComb, 1, HiveRecipes.hiveOutput(HiveTier.ONE, coalBee));

            List<ResourceLocation> members = new ArrayList<>(Arrays.asList(COAL, new ResourceLocation("minecraft", "bee")));
            JsonObject tag = rule("\"#x:bees\"", "\"resourcefulbees:t1\":\"redstone\"", "");
            HiveRecipes.Prepared candidate = HiveRecipes.prepare(Collections.singletonMap(FIRST, tag),
                    Collections.singletonMap(new ResourceLocation("x", "bees"), members));
            tag.remove("hiveCombs");
            members.clear();
            HiveRecipes.publish(candidate);
            assertStack(Items.REDSTONE, 1, HiveRecipes.hiveOutput(HiveTier.ONE, nativeBee));
            assertStack(Items.REDSTONE, 1, HiveRecipes.hiveOutput(HiveTier.ONE, coalBee));
            assertStack(ffdComb, 1, HiveRecipes.hiveOutput(HiveTier.ONE, packBee));
        }

        public static void invalidCandidate() throws Exception {
            HiveRecipes.Prepared initial = HiveRecipes.prepare(Collections.emptyMap());
            HiveRecipes.publish(initial);
            invalid(initial, rule("\"#x:missing\"", "", ""), "Unresolved entity-type tag #x:missing");
            invalid(initial, rule("\"x:missing\"", "", ""), "Unresolved bee entity x:missing");
            invalid(initial, rule("\"minecraft:bee\"", "\"x:t1\":\"paper\"", ""), "Unsupported tier x:t1");
            invalid(initial, rule("\"minecraft:bee\"", "\"resourcefulbees:t1\":\"x:missing\"", ""), "Unresolved output item x:missing");
            invalid(initial, rule("\"minecraft:bee\"", "\"resourcefulbees:t1\":{\"id\":\"paper\",\"count\":100}", ""), "count");
            invalid(initial, rule("\"minecraft:bee\"", "\"resourcefulbees:t1\":{\"id\":\"paper\",\"components\":{\"minecraft:custom_name\":\"label\"}}", ""), "Invalid item component minecraft:custom_name");
            invalid(initial, rule("\"minecraft:bee\"", "", "\"resourcefulbees:t1\":{\"id\":\"paper\",\"components\":{\"minecraft:custom_data\":false}}"), "Invalid item component minecraft:custom_data");
            invalid(initial, rule("\"minecraft:bee\"", "\"resourcefulbees:t1\":{\"id\":\"paper\",\"components\":{\"!minecraft:unbreakable\":{}}}", ""), "Unsupported item component removal");
            assertStack(ffdBlock, 4, HiveRecipes.apiaryOutput(ApiaryTier.THREE, nativeBee()));
        }

        private static void invalid(HiveRecipes.Prepared live, JsonObject value, String detail) {
            Map<ResourceLocation, JsonObject> batch = new LinkedHashMap<>();
            batch.put(VANILLA, retyped());
            batch.put(FIRST, value);
            IOException failure = assertThrows(IOException.class, () -> HiveRecipes.prepare(batch));
            assertTrue(failure.getMessage(), failure.getMessage().contains("data/z/recipe/a_favorite.json"));
            assertTrue(failure.getMessage(), failure.getMessage().contains(detail));
            assertSame(live, HiveRecipes.current());
        }

        public static void nestDelivery() throws Exception {
            HiveRecipes.publish(HiveRecipes.prepare(Collections.emptyMap()));
            TestWorld world = new TestWorld(new BlockResourcefulNest(NestMaterial.OAK, HiveTier.TWO));
            TileResourcefulNest tile = new TileResourcefulNest();
            bind(tile, world);
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            saved.getTagList("Honeycombs", 10).appendTag(new ItemStack(Items.APPLE).writeToNBT(new NBTTagCompound()));
            NBTTagCompound bee = new NBTTagCompound();
            assertTrue(new EntityBee(world).writeToNBTAtomically(bee));
            bee.setBoolean("HasNectar", true);
            HiveOccupant occupant = new HiveOccupant(bee, 0);
            occupant.advanceTick();
            saved.getTagList("Bees", 10).appendTag(occupant.write());
            tile.readFromNBT(saved);

            HiveRecipes.publish(prepare(VANILLA, rule("\"minecraft:bee\"",
                    "\"resourcefulbees:t2\":{\"id\":\"iron_ingot\",\"count\":2}", "")));
            assertEquals(saved, tile.writeToNBT(new NBTTagCompound()));
            tile.update();
            assertNotNull("Occupant was released", world.spawn);
            assertEquals(FFDEntities.BEE_ID, EntityList.getKey(world.spawn));
            NBTTagList output = tile.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", 10);
            assertEquals(2, output.tagCount());
            assertStack(Items.APPLE, 1, new ItemStack(output.getCompoundTagAt(0)));
            assertStack(Items.IRON_INGOT, 2, new ItemStack(output.getCompoundTagAt(1)));
        }

        public static void apiaryDelivery() throws Exception {
            TestWorld world = new TestWorld(new BlockApiary(ApiaryTier.THREE));
            TileApiary tile = new TileApiary();
            bind(tile, world);
            EntityResourcefulBee bee = coalBee(world);
            Method deliver = TileApiary.class.getDeclaredMethod("deliverNectar", EntityResourcefulBee.class);
            deliver.setAccessible(true);
            HiveRecipes.publish(HiveRecipes.prepare(Collections.emptyMap()));
            deliver.invoke(tile, bee);
            assertStack(coalBlock, 4, tile.items().getStackInSlot(1));

            HiveRecipes.publish(prepare(COAL_GENERATED, rule("\"resourcefulbees:coal_bee\"", "",
                    "\"resourcefulbees:t1\":\"gold_ingot\",\"resourcefulbees:t3\":{\"id\":\"diamond\",\"count\":3,\"components\":{}}")));
            assertStack(coalBlock, 4, tile.items().getStackInSlot(1));
            deliver.invoke(tile, bee);
            assertStack(Items.DIAMOND, 3, tile.items().getStackInSlot(2));
        }

        public static void nestComponents() throws Exception {
            HiveRecipes.publish(prepare(VANILLA, rule("\"minecraft:bee\"", "\"resourcefulbees:t2\":"
                    + "{\"id\":\"iron_pickaxe\",\"components\":{\"minecraft:damage\":7,\"minecraft:repair_cost\":3,"
                    + "\"minecraft:unbreakable\":{},\"minecraft:custom_data\":{\"batch\":\"nest\",\"serial\":9007199254740993,"
                    + "\"Unbreakable\":false,\"RepairCost\":0}}}", "")));
            TestWorld world = new TestWorld(new BlockResourcefulNest(NestMaterial.OAK, HiveTier.TWO));
            TileResourcefulNest tile = new TileResourcefulNest();
            bind(tile, world);
            NBTTagCompound tag = tile.writeToNBT(new NBTTagCompound());
            NBTTagCompound bee = new NBTTagCompound();
            assertTrue(new EntityBee(world).writeToNBTAtomically(bee));
            bee.setBoolean("HasNectar", true);
            HiveOccupant occupant = new HiveOccupant(bee, 0);
            occupant.advanceTick();
            tag.getTagList("Bees", 10).appendTag(occupant.write());
            tile.readFromNBT(tag);
            tile.update();
            assertNotNull(world.spawn);

            NBTTagCompound written = tile.writeToNBT(new NBTTagCompound());
            NBTTagList combs = written.getTagList("Honeycombs", 10);
            assertEquals(1, combs.tagCount());
            ItemStack delivered = new ItemStack(combs.getCompoundTagAt(0));
            assertStack(Items.IRON_PICKAXE, 1, delivered);
            assertEquals(7, delivered.getItemDamage());
            assertEquals(3, delivered.getRepairCost());
            assertTrue(delivered.getTagCompound().getBoolean("Unbreakable"));
            NBTTagCompound custom = customData(delivered, "nest");
            assertTrue(custom.hasKey("Unbreakable"));
            assertFalse(custom.getBoolean("Unbreakable"));
            assertEquals(0, custom.getInteger("RepairCost"));
            TileResourcefulNest restored = new TileResourcefulNest();
            bind(restored, world);
            restored.readFromNBT(written);
            assertEquals(combs, restored.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", 10));
        }

        public static void apiaryComponents() throws Exception {
            JsonObject source = rule("\"resourcefulbees:coal_bee\"", "",
                    "\"resourcefulbees:t3\":{\"id\":\"minecraft:honeycomb\",\"count\":2,"
                    + "\"components\":{\"minecraft:custom_data\":\"{batch:'apiary',serial:9007199254740993L}\"}}");
            HiveRecipes.Prepared candidate = prepare(COAL_GENERATED, source);
            source.remove("apiaryCombs");
            HiveRecipes.publish(candidate);
            TestWorld world = new TestWorld(new BlockApiary(ApiaryTier.THREE));
            TileApiary tile = new TileApiary();
            bind(tile, world);
            EntityResourcefulBee bee = coalBee(world);
            Method deliver = TileApiary.class.getDeclaredMethod("deliverNectar", EntityResourcefulBee.class);
            deliver.setAccessible(true);
            tile.items().setStackInSlot(1, new ItemStack(ffdComb));
            deliver.invoke(tile, bee);
            deliver.invoke(tile, bee);
            assertStack(ffdComb, 1, tile.items().getStackInSlot(1));
            assertFalse(tile.items().getStackInSlot(1).hasTagCompound());
            assertStack(ffdComb, 4, tile.items().getStackInSlot(2));
            NBTTagCompound expected = customData(tile.items().getStackInSlot(2), "apiary");
            assertTrue(tile.items().getStackInSlot(3).isEmpty());

            HiveDisplay display = candidate.displays().stream()
                    .filter(row -> row.recipe.equals(COAL_GENERATED) && row.apiary && row.tier == 3 && row.bee.equals(COAL))
                    .findFirst().orElseThrow(AssertionError::new);
            ItemStack preview = display.output();
            assertStack(ffdComb, 2, preview);
            assertEquals(expected, customData(preview, "apiary"));
            preview.getTagCompound().removeTag("minecraft:custom_data");
            assertEquals(expected, customData(display.output(), "apiary"));
            assertEquals(expected, customData(HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee), "apiary"));

            TileApiary restored = new TileApiary();
            bind(restored, world);
            restored.readFromNBT(tile.writeToNBT(new NBTTagCompound()));
            assertStack(ffdComb, 4, restored.items().getStackInSlot(2));
            assertEquals(expected, customData(restored.items().getStackInSlot(2), "apiary"));
        }

        private static NBTTagCompound customData(ItemStack stack, String batch) {
            assertTrue(stack.hasTagCompound());
            NBTTagCompound custom = stack.getTagCompound().getCompoundTag("minecraft:custom_data");
            assertEquals(batch, custom.getString("batch"));
            assertTrue(custom.hasKey("serial", 4));
            assertEquals(9007199254740993L, custom.getLong("serial"));
            return custom;
        }

        private static EntityBee nativeBee() {
            return (EntityBee) EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, new TestWorld(Blocks.AIR));
        }
        private static EntityResourcefulBee coalBee(TestWorld world) {
            return (EntityResourcefulBee) EntityList.createEntityByIDFromName(COAL, world);
        }
        private static void bind(TileEntity tile, TestWorld world) { tile.setWorld(world); tile.setPos(TestWorld.POS); }
        private static Item registerItem(ResourceLocation id) {
            Item item = new Item().setRegistryName(id);
            ForgeRegistries.ITEMS.register(item);
            return item;
        }
        private static void assertStack(Item item, int count, ItemStack stack) {
            assertSame(item, stack.getItem());
            assertEquals(count, stack.getCount());
        }
        private static HiveRecipes.Prepared prepare(ResourceLocation id, JsonObject value) throws IOException {
            return HiveRecipes.prepare(Collections.singletonMap(id, value));
        }
        private static ResourceLocation rb(String path) { return new ResourceLocation("resourcefulbees", path); }
        private static JsonObject retyped() { return json("{\"type\":\"minecraft:smelting\"}"); }
        private static JsonObject rule(String selector, String hive, String apiary) {
            return json("{\"type\":\"resourcefulbees:hive\",\"bees\":" + selector + ",\"hiveCombs\":{" + hive
                    + "},\"apiaryCombs\":{" + apiary + "}}");
        }
        private static JsonObject json(String json) { return new JsonParser().parse(json).getAsJsonObject(); }
    }

    public static final class PackBee extends EntityBee {
        public PackBee(World world) { super(world); }
    }

    private static final class TestWorld extends World {
        static final BlockPos POS = new BlockPos(0, 64, 0);
        private final IBlockState center;
        private Entity spawn;

        TestWorld(Block block) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "hive"),
                    new WorldProviderSurface(), new Profiler(), false);
            center = block.getDefaultState();
            provider.setWorld(this);
        }
        @Override public IBlockState getBlockState(BlockPos pos) { return POS.equals(pos) ? center : Blocks.AIR.getDefaultState(); }
        @Override public boolean isDaytime() { return true; }
        @Override public boolean spawnEntity(Entity entity) { spawn = entity; return true; }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public void notifyBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState, int flags) { }
        @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
