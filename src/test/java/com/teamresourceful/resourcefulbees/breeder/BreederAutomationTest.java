package com.teamresourceful.resourcefulbees.breeder;

import com.google.common.base.Predicate;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import org.junit.Test;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class BreederAutomationTest {
    @Test public void hoppersCannotTransferOnAnyMachineFace() throws Throwable {
        check("hopperAccess");
    }

    @Test public void blockedFirstRowRollsBackAndSecondRowCanUseLastOutputSlot() throws Throwable {
        check("blockedFirstRow");
    }

    @Test public void firstRowCommitsInSlotOrderAndRefreshesSecondRowBeforeItsTurn() throws Throwable {
        check("firstRowCommits");
    }

    @Test public void reopeningCarriesBothTimersAndOnlyInputChangesRefreshWarmRecipes() throws Throwable {
        check("reopenAndEdit");
    }

    @Test public void firstTickRechecksLatestRecipesAfterAReopenedInputWasEdited() throws Throwable {
        check("editBeforeFirstTick");
    }

    private static void check(String scenario) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederAutomationTest.class.getClassLoader()).getURLs(), null)) {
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
        private static final BlockPos POS = new BlockPos(2, 64, 2);
        private static final int LAST = 28;

        public static void hopperAccess() {
            Bootstrap.register();
            ASMDataTable capabilities = new ASMDataTable();
            capabilities.addASMData(null, CapabilityInject.class.getName(), CapabilityItemHandler.class.getName(),
                    "ITEM_HANDLER_CAPABILITY", Collections.<String, Object>singletonMap("value", Type.getType(IItemHandler.class)));
            CapabilityManager.INSTANCE.injectCapabilities(capabilities);
            CapabilityItemHandler.register();
            assertNotNull(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY);

            TestWorld world = new TestWorld();
            TileBreeder tile = world.breeder();
            ContainerBreeder menu = menu(tile);
            seed(menu, 0, Items.PAPER);
            seed(menu, 1, Items.SUGAR);
            tile.items().setStackInSlot(11, new ItemStack(Items.GOLD_INGOT));
            NBTTagCompound before = tile.inventoryTag();
            for (EnumFacing side : EnumFacing.values()) {
                assertFalse("has item capability on " + side, tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side));
                assertNull("exposed item handler on " + side, tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side));
            }
            assertFalse(tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null));
            assertNull(tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null));

            for (EnumFacing side : EnumFacing.values()) {
                // A vanilla hopper cannot push upward. At the bottom it can only pull from the machine.
                boolean pull = side == EnumFacing.DOWN;
                TileEntityHopper hopper = world.hopper(POS.offset(side), pull ? EnumFacing.DOWN : side.getOpposite());
                if (!pull) hopper.setInventorySlotContents(0, new ItemStack(Items.PAPER, 2));
                hopper.update();
                if (pull) assertTrue(hopper.isEmpty());
                else assertStack(hopper.getStackInSlot(0), Items.PAPER, 2);
                assertEquals("hopper reached breeder from " + side, before, tile.inventoryTag());

                // Same hopper and coordinates, with a chest that must transfer a real item.
                TileEntityChest chest = new TileEntityChest();
                world.put(POS, Blocks.CHEST.getDefaultState(), chest);
                if (pull) chest.setInventorySlotContents(0, new ItemStack(Items.PAPER, 2));
                hopper.setTransferCooldown(0);
                hopper.update();
                assertStack(hopper.getStackInSlot(0), Items.PAPER, 1);
                assertStack(chest.getStackInSlot(0), Items.PAPER, 1);
                world.put(POS, BreederContent.BREEDER.getDefaultState(), tile);
                world.clear(POS.offset(side));
            }
        }

        public static void blockedFirstRow() throws Exception {
            BreederRecipesTest.Checks.register();
            publish(100, "gold_ingot", 100, "iron_ingot");
            TileBreeder tile = new TestWorld().breeder();
            ContainerBreeder menu = seedBoth(tile);
            fillOutputs(tile, LAST);
            NBTTagCompound before = tile.inventoryTag();
            tick(tile, 99);
            assertEquals(before, tile.inventoryTag());
            publish(100, "gold_ingot", 100, "diamond");

            tile.update();
            assertTiming(tile, 0, 0, 100);
            assertTiming(tile, 1, 0, 100);
            assertInputs(tile, 0, Items.PAPER, 3, 2, 1);
            assertInputs(tile, 1, Items.SUGAR, 2, 1, 0);
            // Row 0 can stage its child but cannot fit the return. Its rollback leaves
            // room for row 1, which still has the cached recipe because nothing committed in row 0.
            for (int slot = TileBreeder.OUTPUT_START; slot < LAST; slot++) {
                assertStack(tile.items().getStackInSlot(slot), Item.getItemFromBlock(Blocks.COBBLESTONE), 64);
            }
            assertStack(menu.getSlot(LAST).decrStackSize(1), Items.IRON_INGOT, 1);
            assertTrue(tile.items().getStackInSlot(LAST).isEmpty());
            tick(tile, 99);
            assertTiming(tile, 0, 99, 100);
            assertTiming(tile, 1, 0, 0);
            assertTrue(tile.items().getStackInSlot(LAST).isEmpty());
        }

        public static void firstRowCommits() throws Exception {
            BreederRecipesTest.Checks.register();
            publish(100, "gold_ingot", 100, "iron_ingot");
            TileBreeder tile = new TestWorld().breeder();
            ContainerBreeder menu = seedBoth(tile);
            fillOutputs(tile, LAST - 1);
            tick(tile, 99);
            publish(100, "gold_ingot", 120, "diamond");

            tile.update();
            assertInputs(tile, 0, Items.PAPER, 2, 1, 0);
            assertInputs(tile, 1, Items.SUGAR, 3, 2, 1);
            assertTiming(tile, 1, 100, 120);
            assertStack(menu.getSlot(LAST - 1).decrStackSize(1), Items.GOLD_INGOT, 1);
            assertStack(menu.getSlot(LAST).decrStackSize(1), Items.GLASS_BOTTLE, 1);
            tick(tile, 19);
            assertTiming(tile, 1, 119, 120);
            assertTrue(tile.items().getStackInSlot(LAST - 1).isEmpty());
            tile.update();
            assertStack(tile.items().getStackInSlot(LAST - 1), Items.DIAMOND, 1);
            assertTrue(tile.items().getStackInSlot(LAST).isEmpty());
            assertInputs(tile, 1, Items.SUGAR, 2, 1, 0);
        }

        public static void reopenAndEdit() throws Exception {
            TileBreeder tile = reopen(80, 10);
            ContainerBreeder menu = menu(tile);
            tile.update();
            assertTiming(tile, 0, 81, 200);
            assertTiming(tile, 1, 11, 200);

            publish(100, "diamond", 120, "emerald");
            assertStack(menu.getSlot(TileBreeder.OUTPUT_START).decrStackSize(1), Items.BRICK, 1);
            tile.update();
            assertTiming(tile, 0, 82, 200);
            assertTiming(tile, 1, 12, 200);
            menu.getSlot(TileBreeder.start(1) + 1).putStack(new ItemStack(Items.SUGAR, 4));
            assertTiming(tile, 0, 82, 100);
            assertTiming(tile, 1, 12, 120);
            tick(tile, 18);
            assertStack(tile.items().getStackInSlot(TileBreeder.OUTPUT_START), Items.DIAMOND, 1);
            assertTiming(tile, 0, 0, 100);
            assertTiming(tile, 1, 30, 120);
            assertInputs(tile, 1, Items.SUGAR, 4, 2, 1);
        }

        public static void editBeforeFirstTick() throws Exception {
            TileBreeder tile = reopen(130, 35);
            ContainerBreeder menu = menu(tile);
            menu.getSlot(TileBreeder.start(1) + 1).putStack(new ItemStack(Items.SUGAR, 4));
            assertTiming(tile, 0, 130, 200);
            assertTiming(tile, 1, 35, 200);
            publish(100, "diamond", 0, null);

            tile.update();
            assertTiming(tile, 0, 0, 100);
            assertTiming(tile, 1, 0, 0);
            assertStack(tile.items().getStackInSlot(TileBreeder.OUTPUT_START + 1), Items.DIAMOND, 1);
            assertInputs(tile, 0, Items.PAPER, 2, 1, 0);
            assertInputs(tile, 1, Items.SUGAR, 4, 2, 1);
        }

        private static TileBreeder reopen(int leftElapsed, int rightElapsed) throws Exception {
            BreederRecipesTest.Checks.register();
            BreederContent.registerTile();
            publish(200, "gold_ingot", 200, "iron_ingot");
            TileBreeder original = new TestWorld().breeder();
            ContainerBreeder menu = menu(original);
            seed(menu, 0, Items.PAPER);
            tick(original, leftElapsed - rightElapsed);
            seed(menu, 1, Items.SUGAR);
            tick(original, rightElapsed);
            original.items().setStackInSlot(TileBreeder.OUTPUT_START, new ItemStack(Items.BRICK));
            assertTiming(original, 0, leftElapsed, 200);
            assertTiming(original, 1, rightElapsed, 200);
            NBTTagCompound saved = original.writeToNBT(new NBTTagCompound());
            TileBreeder reopened = new TileBreeder();
            reopened.readFromNBT(saved);
            new TestWorld().put(POS, BreederContent.BREEDER.getDefaultState(), reopened);
            assertEquals(saved.getCompoundTag("Items"), reopened.inventoryTag());
            return reopened;
        }

        private static void publish(int leftTime, String leftChild, int rightTime, String rightChild) throws IOException {
            Map<ResourceLocation, JsonObject> pack = new HashMap<>();
            pack.put(new ResourceLocation("rbbreederautomation", "paper"), recipe("paper", leftTime, leftChild, true));
            if (rightChild != null) {
                pack.put(new ResourceLocation("rbbreederautomation", "sugar"), recipe("sugar", rightTime, rightChild, false));
            }
            BreederRecipes.publish(BreederRecipes.prepare(pack, RecipeItemTags.none(), LegacyRecipeOrder.FILE_ORDER));
        }

        private static JsonObject recipe(String feed, int time, String child, boolean hasReturn) {
            String returnItem = hasReturn ? ",\"returnItem\":\"minecraft:glass_bottle\"" : "";
            return new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"time\":" + time
                    + ",\"optional\":\"minecraft:prismarine_shard\",\"parent1\":{\"parent\":\"minecraft:coal\",\"feedItems\":\"minecraft:"
                    + feed + "\"" + returnItem + "},\"parent2\":{\"parent\":\"minecraft:clay_ball\",\"feedItems\":\"minecraft:flint\"},"
                    + "\"outputs\":[{\"child\":{\"id\":\"minecraft:" + child + "\"}}]}").getAsJsonObject();
        }

        private static ContainerBreeder menu(TileBreeder tile) {
            return new ContainerBreeder(new InventoryPlayer(null), tile);
        }

        private static ContainerBreeder seedBoth(TileBreeder tile) {
            ContainerBreeder menu = menu(tile);
            seed(menu, 0, Items.PAPER);
            seed(menu, 1, Items.SUGAR);
            return menu;
        }

        private static void seed(ContainerBreeder menu, int row, Item feed) {
            int slot = TileBreeder.start(row);
            menu.getSlot(slot).putStack(new ItemStack(Items.COAL));
            menu.getSlot(slot + 1).putStack(new ItemStack(feed, 3));
            menu.getSlot(slot + 2).putStack(new ItemStack(Items.CLAY_BALL));
            menu.getSlot(slot + 3).putStack(new ItemStack(Items.FLINT, 2));
            menu.getSlot(slot + 4).putStack(new ItemStack(Items.PRISMARINE_SHARD));
        }

        private static void fillOutputs(TileBreeder tile, int end) {
            for (int slot = TileBreeder.OUTPUT_START; slot < end; slot++) {
                tile.items().setStackInSlot(slot, new ItemStack(Blocks.COBBLESTONE, 64));
            }
        }

        private static void assertInputs(TileBreeder tile, int row, Item feed, int feed1, int feed2, int extra) {
            int slot = TileBreeder.start(row);
            assertStack(tile.items().getStackInSlot(slot), Items.COAL, 1);
            assertStack(tile.items().getStackInSlot(slot + 1), feed, feed1);
            assertStack(tile.items().getStackInSlot(slot + 2), Items.CLAY_BALL, 1);
            assertStack(tile.items().getStackInSlot(slot + 3), Items.FLINT, feed2);
            if (extra == 0) assertTrue(tile.items().getStackInSlot(slot + 4).isEmpty());
            else assertStack(tile.items().getStackInSlot(slot + 4), Items.PRISMARINE_SHARD, extra);
        }

        private static void assertStack(ItemStack actual, Item item, int count) {
            assertEquals(item.getRegistryName().toString(), item, actual.getItem());
            assertEquals(item.getRegistryName().toString(), count, actual.getCount());
        }

        private static void assertTiming(TileBreeder tile, int row, int elapsed, int end) {
            assertEquals("elapsed row " + row, elapsed, tile.elapsed(row));
            assertEquals("end row " + row, end, tile.end(row));
        }

        private static void tick(TileBreeder tile, int ticks) {
            for (int i = 0; i < ticks; i++) tile.update();
        }

        private static final class TestWorld extends World {
            private final Map<BlockPos, IBlockState> blocks = new HashMap<>();
            private final Map<BlockPos, TileEntity> tiles = new HashMap<>();

            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-automation"),
                        new WorldProviderSurface(), new Profiler(), false);
            }

            TileBreeder breeder() {
                TileBreeder tile = new TileBreeder();
                put(POS, BreederContent.BREEDER.getDefaultState(), tile);
                return tile;
            }

            TileEntityHopper hopper(BlockPos pos, EnumFacing facing) {
                TileEntityHopper hopper = new TileEntityHopper();
                put(pos, Blocks.HOPPER.getDefaultState().withProperty(BlockHopper.FACING, facing), hopper);
                return hopper;
            }

            void put(BlockPos pos, IBlockState state, TileEntity tile) {
                blocks.put(pos, state);
                tiles.put(pos, tile);
                tile.setWorld(this);
                tile.setPos(pos);
            }

            void clear(BlockPos pos) {
                blocks.remove(pos);
                tiles.remove(pos);
            }

            @Override public IBlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
            @Override public List<Entity> getEntitiesInAABBexcluding(Entity entity, AxisAlignedBB bounds, Predicate<? super Entity> filter) {
                return Collections.emptyList();
            }
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB bounds,
                                                                            Predicate<? super T> filter) {
                return Collections.emptyList();
            }
        }
    }
}
