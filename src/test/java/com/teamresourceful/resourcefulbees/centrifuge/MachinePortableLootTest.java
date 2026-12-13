package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.breeder.BlockBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.Explosion;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class MachinePortableLootTest {
    private static final BlockPos POS = new BlockPos(2, 64, 2);
    private static BlockCentrifuge centrifuge;
    private static BlockBreeder breeder;
    private static MinecraftServer server;

    @ClassRule public static final TemporaryFolder ROOT = new TemporaryFolder();

    @BeforeClass
    public static void bootstrap() throws Exception {
        Bootstrap.register();
        centrifuge = register(new BlockCentrifuge(), "centrifuge");
        breeder = register(new BlockBreeder(), "breeder");
        if (TileEntity.getKey(TileCentrifuge.class) == null) GameRegistry.registerTileEntity(TileCentrifuge.class, new ResourceLocation("resourcefulbees", "centrifuge"));
        if (TileEntity.getKey(TileBreeder.class) == null) GameRegistry.registerTileEntity(TileBreeder.class, new ResourceLocation("resourcefulbees", "breeder"));
        server = new UnstartedServer(ROOT.newFolder());
    }

    private static <B extends Block> B register(B block, String name) {
        block.setRegistryName(new ResourceLocation("machine_loot_test", name));
        ForgeRegistries.BLOCKS.register(block);
        ForgeRegistries.ITEMS.register(new ItemBlock(block).setRegistryName(block.getRegistryName()));
        return block;
    }

    @Test
    public void survivalScattersTheInventoryBeforeHarvestingAnEmptyMachine() {
        TestWorld world = new TestWorld();
        TileCentrifuge before = stockCentrifuge(world);
        NBTTagCompound liveFluids = before.writeToNBT(new NBTTagCompound()).getCompoundTag("fluids").copy();
        TestPlayer player = new TestPlayer(world, false);
        IBlockState state = world.getBlockState(POS);
        assertTrue(player.getHeldItemMainhand().isEmpty());
        assertTrue(centrifuge.canHarvestBlock(world, POS, player));
        // The interaction manager keeps this tile reference and calls these two hooks in order.
        assertTrue(centrifuge.removedByPlayer(state, world, POS, player, true));
        assertCentrifugeInventoryDrops(world.drops);
        assertRemovedCentrifuge(world, before);
        centrifuge.harvestBlock(world, player, POS, state, before, ItemStack.EMPTY);
        ItemStack machine = centrifugeDrop(world, true);
        NBTTagCompound emptyItems = new TileCentrifuge().inventory().serializeNBT();
        TileCentrifuge placed = placePortableCentrifuge(world, player, machine, emptyItems, liveFluids);
        for (int i = 0; i < TileCentrifuge.SLOTS; i++) assertTrue(placed.inventory().getStackInSlot(i).isEmpty());
    }

    @Test
    public void worldDestroyDropsThePackedInventoryBeforeScatteringIt() {
        TestWorld world = new TestWorld();
        TileCentrifuge before = stockCentrifuge(world);
        NBTTagCompound live = before.writeToNBT(new NBTTagCompound()).copy();
        assertTrue(world.destroyBlock(POS, true));
        assertRemovedCentrifuge(world, before);
        ItemStack machine = centrifugeDrop(world, false);
        TileCentrifuge placed = placePortableCentrifuge(world, new TestPlayer(world, false), machine,
                live.getCompoundTag("items"), live.getCompoundTag("fluids"));
        assertStack(placed.inventory().getStackInSlot(2), Items.DIAMOND, 37);
        assertStack(placed.inventory().getStackInSlot(7), Items.IRON_INGOT, 3);
    }

    @Test
    public void worldSaveStillLoadsRealFluidWithoutAPortableRecord() {
        TileCentrifuge before = stockCentrifuge(new TestWorld());
        NBTTagCompound saved = before.writeToNBT(new NBTTagCompound()).copy();
        TileCentrifuge loaded = new TileCentrifuge();
        loaded.readFromNBT(saved);
        assertTrue(loaded.portableTankData().hasNoTags());
        assertEquals(saved.getCompoundTag("fluids"), loaded.writeToNBT(new NBTTagCompound()).getCompoundTag("fluids"));
        assertSourceFluid(loaded);
        assertEquals(1750, loaded.tanks().drain(1750, true).amount);
        assertNull(loaded.tanks().drain(1, true));
    }

    @Test
    public void aRestoredRecipeCanBeCrankedWithoutTouchingTheInputSlot() throws Exception {
        String json = "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:coal\",\"rotations\":2,"
                + "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"minecraft:redstone\"}}]}]}";
        ResourceLocation id = new ResourceLocation("machine_loot_test", "crank_input");
        CentrifugeRecipes.Prepared original = CentrifugeRecipes.current();
        CentrifugeRecipes.publish(CentrifugeRecipes.prepare(Collections.singletonMap(id, new JsonParser().parse(json).getAsJsonObject())));
        try {
            TestWorld world = new TestWorld();
            world.setBlockState(POS, centrifuge.getDefaultState(), 3);
            TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(POS);
            tile.inventory().setStackInSlot(0, new ItemStack(Items.COAL, 2));
            assertTrue(world.destroyBlock(POS, true));

            TestPlayer player = new TestPlayer(world, false);
            assertEquals(2, world.drops.size());
            assertStack(world.drops.get(0), Item.getItemFromBlock(centrifuge), 1);
            assertStack(world.drops.get(1), Items.COAL, 2);
            place(world, player, world.drops.get(0));
            assertTrue(world.getBlockState(POS).getValue(BlockCentrifuge.USABLE));
            assertEquals(1, (int) world.getBlockState(POS).getValue(BlockCentrifuge.ROTATION));
            BlockCentrifugeCrank crank = new BlockCentrifugeCrank();
            world.setBlockState(POS.up(), crank.getDefaultState(), 3);
            assertTrue(crank.onBlockActivated(world, POS.up(), world.getBlockState(POS.up()), player,
                    EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F));
            assertEquals(2, (int) world.getBlockState(POS).getValue(BlockCentrifuge.ROTATION));
        } finally {
            CentrifugeRecipes.publish(original);
        }
    }

    @Test
    public void repeatedLootQueriesDoNotDrainOrShareTheInventoryAndTankTags() {
        TestWorld world = new TestWorld();
        TileCentrifuge tile = stockCentrifuge(world);
        IBlockState state = world.getBlockState(POS);
        NonNullList<ItemStack> first = NonNullList.create(), second = NonNullList.create();
        centrifuge.getDrops(first, world, POS, state, 0);
        centrifuge.getDrops(second, world, POS, state, 3);
        assertEquals(1, first.size());
        assertEquals(1, second.size());
        NBTTagCompound a = first.get(0).getSubCompound("BlockEntityTag");
        NBTTagCompound b = second.get(0).getSubCompound("BlockEntityTag");
        assertEquals(a, b);
        a.getCompoundTag("items").getTagList("Items", 10).getCompoundTagAt(0).getCompoundTag("tag").setString("test", "changed");
        a.getCompoundTag("multi_tank_data").getCompoundTag("tank0").getCompoundTag("Tag").setString("test", "changed");
        assertEquals(b, tile.portableContents());
        assertNotEquals(a, b);
        assertSame(tile, world.getTileEntity(POS));
        assertTrue(world.drops.isEmpty());
    }

    @Test
    public void breederRoofBreakStillDropsOneInventoryAndPlacementDoesNotCarryTimers() {
        TestWorld world = new TestWorld();
        TileBreeder before = stockBreeder(world);
        IBlockState roof = world.getBlockState(POS.up());
        // Direct creative harvest of the roof delegates to the base's ordinary world-destruction path.
        assertTrue(roof.getBlock().removedByPlayer(roof, world, POS.up(), new TestPlayer(world, true), false));
        assertTrue(world.isAirBlock(POS));
        assertNull(world.getTileEntity(POS));
        ItemStack packed = onlyDrop(world, breeder);
        assertEquals(Collections.singleton("Items"), packed.getSubCompound("BlockEntityTag").getKeySet());
        place(world, new TestPlayer(world, false), packed);
        TileBreeder restored = (TileBreeder) world.getTileEntity(POS);
        assertEquals(before.inventoryTag(), restored.inventoryTag());
        assertEquals(0, restored.elapsed(0));
        assertEquals(0, restored.elapsed(1));
        assertEquals(0, restored.end(0));
        assertEquals(0, restored.end(1));
        assertSame(BeeHouseContent.ROOF, world.getBlockState(POS.up()).getBlock());
    }

    @Test
    public void blastDropsAFullMachineWithNoDecayAndNoSecondDropForTheBreederRoof() {
        TestWorld world = new TestWorld();
        NBTTagCompound contents = stockCentrifuge(world).portableContents();
        explode(world, POS);
        assertTrue(world.isAirBlock(POS));
        assertEquals(contents, centrifugeDrop(world, false).getSubCompound("BlockEntityTag"));

        for (List<BlockPos> order : Arrays.asList(Arrays.asList(POS, POS.up()), Arrays.asList(POS.up(), POS))) {
            TestWorld breederWorld = new TestWorld();
            NBTTagCompound inventory = stockBreeder(breederWorld).inventoryTag().copy();
            explode(breederWorld, order.toArray(new BlockPos[0]));
            assertTrue(breederWorld.isAirBlock(POS));
            assertTrue(breederWorld.isAirBlock(POS.up()));
            assertEquals(inventory, onlyDrop(breederWorld, breeder).getSubCompound("BlockEntityTag").getCompoundTag("Items"));
        }
    }

    @Test
    public void creativeBaseRemovalAndNoDropRulesDoNotCreatePackedItems() {
        TestWorld world = new TestWorld();
        stockCentrifuge(world);
        assertTrue(centrifuge.removedByPlayer(world.getBlockState(POS), world, POS, new TestPlayer(world, true), false));
        assertTrue(world.isAirBlock(POS));
        assertCentrifugeInventoryDrops(world.drops);

        TestWorld breederWorld = new TestWorld();
        stockBreeder(breederWorld);
        assertTrue(breeder.removedByPlayer(breederWorld.getBlockState(POS), breederWorld, POS, new TestPlayer(breederWorld, true), false));
        assertTrue(breederWorld.isAirBlock(POS.up()));
        assertTrue(breederWorld.drops.isEmpty());

        for (boolean snapshot : new boolean[]{false, true}) {
            TestWorld blocked = new TestWorld();
            if (snapshot) blocked.restoringBlockSnapshots = true;
            else blocked.getGameRules().setOrCreateGameRule("doTileDrops", "false");
            stockCentrifuge(blocked);
            assertTrue(centrifuge.removedByPlayer(blocked.getBlockState(POS), blocked, POS, new TestPlayer(blocked, true), false));
            stockCentrifuge(blocked);
            explode(blocked, POS);
            stockBreeder(blocked);
            explode(blocked, POS, POS.up());
            assertTrue(blocked.drops.isEmpty());
        }
    }

    private static TileCentrifuge stockCentrifuge(TestWorld world) {
        world.setBlockState(POS, centrifuge.getDefaultState(), 3);
        TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(POS);
        ItemStack diamonds = new ItemStack(Items.DIAMOND, 37);
        diamonds.setTagInfo("test", new NBTTagString("output"));
        tile.inventory().setStackInSlot(2, diamonds);
        tile.inventory().setStackInSlot(7, new ItemStack(Items.IRON_INGOT, 3));
        NBTTagCompound label = new NBTTagCompound();
        label.setString("test", "first");
        // Stock the real handler; water stands in for mod honey in this unstarted Forge fixture.
        ((CentrifugeTanks) tile.tanks()).insertOutput(new FluidStack(FluidRegistry.WATER, 1750, label));
        assertSourceFluid(tile);
        world.setBlockState(POS, centrifuge.getDefaultState().withProperty(BlockCentrifuge.ROTATION, 8)
                .withProperty(BlockCentrifuge.USABLE, true), 3);
        assertSame(tile, world.getTileEntity(POS));
        assertTrue(world.drops.isEmpty());
        return tile;
    }

    private static void assertSourceFluid(TileCentrifuge tile) {
        FluidStack available = tile.tanks().drain(2000, false);
        assertNotNull(available);
        assertSame(FluidRegistry.WATER, available.getFluid());
        assertEquals(1750, available.amount);
        assertEquals("first", available.tag.getString("test"));
    }

    private static void assertRemovedCentrifuge(TestWorld world, TileCentrifuge before) {
        assertTrue(world.isAirBlock(POS));
        assertNull(world.getTileEntity(POS));
        assertTrue(before.isInvalid());
        for (int i = 0; i < TileCentrifuge.SLOTS; i++) assertTrue(before.inventory().getStackInSlot(i).isEmpty());
        assertSourceFluid(before);
    }

    private static ItemStack centrifugeDrop(TestWorld world, boolean machineLast) {
        Item machineItem = Item.getItemFromBlock(centrifuge);
        int index = machineLast ? world.drops.size() - 1 : 0;
        ItemStack machine = world.drops.get(index);
        assertStack(machine, machineItem, 1);
        // Count totals, not stack split sizes. This also rules out a second machine.
        assertCentrifugeInventoryDrops(machineLast ? world.drops.subList(0, index) : world.drops.subList(1, world.drops.size()));
        return machine;
    }

    private static void assertCentrifugeInventoryDrops(List<ItemStack> drops) {
        int diamonds = 0, iron = 0;
        for (ItemStack stack : drops) {
            if (stack.getItem() == Items.DIAMOND) {
                assertEquals("output", stack.getTagCompound().getString("test"));
                diamonds += stack.getCount();
            } else {
                assertSame(Items.IRON_INGOT, stack.getItem());
                iron += stack.getCount();
            }
        }
        assertEquals(37, diamonds);
        assertEquals(3, iron);
    }

    private static TileCentrifuge placePortableCentrifuge(TestWorld world, TestPlayer player, ItemStack machine,
                                                         NBTTagCompound items, NBTTagCompound fluids) {
        NBTTagCompound payload = machine.getSubCompound("BlockEntityTag");
        assertNotNull(payload);
        assertEquals(new HashSet<>(Arrays.asList("items", "multi_tank_data")), payload.getKeySet());
        assertEquals(items, payload.getCompoundTag("items"));
        assertEquals(fluids, payload.getCompoundTag("multi_tank_data"));
        assertEquals(CentrifugeTanks.COUNT, fluids.getKeySet().size());
        assertEquals(1750, fluids.getCompoundTag("tank0").getInteger("Amount"));
        for (int i = 1; i < CentrifugeTanks.COUNT; i++) assertTrue(fluids.getCompoundTag("tank" + i).hasKey("Empty"));
        assertEquals(payload, new ItemStack(machine.writeToNBT(new NBTTagCompound())).getSubCompound("BlockEntityTag"));

        place(world, player, machine); // Place the actual drop, not the NBT round-trip control.
        TileCentrifuge placed = (TileCentrifuge) world.getTileEntity(POS);
        assertNotNull(placed);
        assertEquals(centrifuge.getDefaultState(), world.getBlockState(POS));
        assertEquals(fluids, placed.portableTankData());
        placed.portableTankData().removeTag("tank0");
        assertEquals(fluids, placed.portableTankData());
        IFluidTankProperties[] properties = placed.tanks().getTankProperties();
        assertEquals(CentrifugeTanks.COUNT, properties.length);
        for (IFluidTankProperties property : properties) assertNull(property.getContents());
        assertNull(placed.tanks().drain(1750, true));

        NBTTagCompound saved = placed.writeToNBT(new NBTTagCompound());
        assertEquals(items, saved.getCompoundTag("items"));
        assertEquals(0, saved.getInteger("rotations"));
        assertEquals(new CentrifugeTanks(() -> {}).write(), saved.getCompoundTag("fluids"));
        assertFalse(saved.hasKey("multi_tank_data"));
        TileCentrifuge reloaded = new TileCentrifuge();
        reloaded.readFromNBT(saved);
        assertTrue(reloaded.portableTankData().hasNoTags());
        assertNull(reloaded.tanks().drain(1750, true));
        return placed;
    }

    private static TileBreeder stockBreeder(TestWorld world) {
        world.setBlockState(POS, breeder.getDefaultState(), 3);
        world.setBlockState(POS.up(), BeeHouseContent.ROOF.getDefaultState(), 3);
        TileBreeder tile = (TileBreeder) world.getTileEntity(POS);
        tile.items().setStackInSlot(1, new ItemStack(Items.PAPER, 3));
        ItemStack output = new ItemStack(Items.LEAD, 4);
        output.setStackDisplayName("Breeder output");
        tile.items().setStackInSlot(TileBreeder.SLOTS - 1, output);
        NBTTagCompound live = tile.writeToNBT(new NBTTagCompound());
        live.setIntArray("Times", new int[]{20, 30});
        live.setIntArray("EndTimes", new int[]{40, 50});
        tile.readFromNBT(live);
        return tile;
    }

    private static void place(TestWorld world, TestPlayer player, ItemStack stack) {
        player.setHeldItem(EnumHand.MAIN_HAND, stack.copy());
        Item item = stack.getItem();
        assertEquals(EnumActionResult.SUCCESS, item.onItemUse(player, world, POS, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F));
        assertTrue(player.getHeldItemMainhand().isEmpty());
    }

    private static void explode(TestWorld world, BlockPos... affected) {
        world.rand.setSeed(0); // At size 24, the unmodified 1.12 1/radius roll would discard the base item.
        new Explosion(world, null, POS.getX(), POS.getY(), POS.getZ(), 24, false, true, Arrays.asList(affected)).doExplosionB(false);
    }

    private static ItemStack onlyDrop(TestWorld world, Block block) {
        assertEquals(1, world.drops.size());
        ItemStack stack = world.drops.get(0);
        assertStack(stack, Item.getItemFromBlock(block), 1);
        return stack;
    }

    private static void assertStack(ItemStack stack, Item item, int count) {
        assertSame(item, stack.getItem());
        assertEquals(count, stack.getCount());
    }

    /** In-memory states; the real World.destroyBlock, ItemBlock and Explosion loot paths drive these hooks. */
    private static final class TestWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final Map<BlockPos, TileEntity> tiles = new HashMap<>();
        private final List<ItemStack> drops = new ArrayList<>();

        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "loot"),
                    new WorldProviderSurface(), new Profiler(), false);
        }

        @Override public MinecraftServer getMinecraftServer() { return server; }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public void removeTileEntity(BlockPos pos) {
            TileEntity tile = tiles.remove(pos);
            if (tile != null) tile.invalidate();
        }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public BlockPos getSpawnPoint() { return POS.north(10); }
        @Override public boolean mayPlace(Block block, BlockPos pos, boolean skipCollision, EnumFacing side, Entity entity) {
            return block.canPlaceBlockAt(this, pos);
        }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            IBlockState old = getBlockState(pos);
            if (state == old) return false;
            states.put(pos, state);
            if (old.getBlock() != state.getBlock()) {
                old.getBlock().breakBlock(this, pos, old);
                TileEntity tile = state.getBlock().createTileEntity(this, state);
                if (tile != null) {
                    tile.setWorld(this);
                    tile.setPos(pos);
                    tiles.put(pos, tile);
                }
            }
            return true;
        }
        @Override public boolean spawnEntity(Entity entity) {
            assertTrue(entity instanceof EntityItem);
            drops.add(((EntityItem) entity).getItem());
            return true;
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class TestPlayer extends EntityPlayer {
        TestPlayer(World world, boolean creative) {
            super(world, new GameProfile(UUID.fromString("eb2ac3b3-012d-454b-86eb-9d3864f450e6"), "MachineLoot"));
            capabilities.isCreativeMode = creative;
        }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
    }

    /** ItemBlock's NBT placement requires a server object, but this fixture never starts a server or loads chunks. */
    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File path) { super(path, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null); }
        @Override public boolean init() { throw new AssertionError("A unit test must not start Minecraft"); }
        @Override public boolean canStructuresSpawn() { return false; }
        @Override public GameType getGameType() { return GameType.SURVIVAL; }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public boolean isHardcore() { return false; }
        @Override public int getOpPermissionLevel() { return 0; }
        @Override public boolean shouldBroadcastRconToOps() { return false; }
        @Override public boolean shouldBroadcastConsoleToOps() { return false; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean shouldUseNativeTransport() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public String shareToLAN(GameType gameType, boolean allowCheats) { throw new UnsupportedOperationException(); }
    }
}
