package com.teamresourceful.resourcefulbees.advancement;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.advancements.Criterion;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.command.CommandClearInventory;
import net.minecraft.command.CommandGive;
import net.minecraft.command.CommandReplaceItem;
import net.minecraft.command.CommandResultStats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.fml.common.DummyModContainer;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.SlotItemHandler;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;
import xy177.farmersfuturedelight.common.inventory.ContainerCookingFurnace;
import xy177.farmersfuturedelight.common.inventory.ContainerLectern;
import xy177.farmersfuturedelight.common.registry.FFDCookingRecipeBook;
import xy177.farmersfuturedelight.common.tile.TileEntityCookingFurnace;
import xy177.farmersfuturedelight.common.tile.TileEntityLectern;

import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.*;

/** Exercises native slot reads, stock packet/criterion calls, and actual progress/listener lifecycle. */
public final class R95InventoryChangeFixture {
    private static final String STONE = "{\"item\":\"minecraft:stone\",\"data\":0}";
    private static final String APPLE = "{\"item\":\"minecraft:apple\"}";
    private static final String CHARCOAL = "{\"type\":\"resourcefulbees:item_set\",\"items\":[{\"item\":\"minecraft:coal\",\"data\":[1]}]}";
    private static final ResourceLocation HONEYCOMBS = new ResourceLocation("c", "honeycombs");
    private static RecipeItemTags bundled;
    private static Item serverTagItem;
    private static int nextAdvancement;

    @BeforeClass public static void setup() throws Exception {
        LegacyAdvancementChecks.registerBaseContent(true);
        bundled = LegacyAdvancementChecks.prepareItemTags(Collections.emptyMap());
        LegacyAdvancementChecks.publishItemTags(bundled);
        serverTagItem = new Item() {
            @Override public NBTTagCompound getNBTShareTag(ItemStack stack) { return null; }
        }.setRegistryName("r95", "server_tag");
        ForgeRegistries.ITEMS.register(serverTagItem);
        assertSame(ChangedInventoryStackTrigger.INSTANCE, CriteriaTriggers.get(ChangedInventoryStackTrigger.ID));
        assertSame(CriteriaTriggers.INVENTORY_CHANGED, CriteriaTriggers.get(new ResourceLocation("inventory_changed")));

        // Skip automatic FML mod discovery, not the stock EventBus, its priority, or the native close post.
        registerCloseListener(ChangedInventoryStackHooks.class, ChangedInventoryStackHooks.class);
    }

    private static void registerCloseListener(Object subscriber, Class<?> type) throws ReflectiveOperationException {
        Method handler = type.getMethod("onClose", PlayerContainerEvent.Close.class);
        Method register = EventBus.class.getDeclaredMethod("register", Class.class, Object.class, Method.class, ModContainer.class);
        register.setAccessible(true);
        register.invoke(MinecraftForge.EVENT_BUS, PlayerContainerEvent.Close.class, subscriber,
                handler, new DummyModContainer(new ModMetadata()));
    }

    @Test public void warmedInventoryDoesNotRescanAfterTagReplacement() throws Exception {
        TestPlayer player = player();
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.COAL, 1, 1));
        player.openContainer.detectAndSendChanges();
        JsonObject criterion;
        try (InputStreamReader input = new InputStreamReader(getClass().getResourceAsStream(
                "/assets/resourcefulbees/advancements/resourcefulbees/honeycomb.json"), StandardCharsets.UTF_8)) {
            criterion = new JsonParser().parse(input).getAsJsonObject().getAsJsonObject("criteria").getAsJsonObject("has_honeycomb");
        }
        assertEquals(ChangedInventoryStackTrigger.ID.toString(), criterion.get("trigger").getAsString());
        Advancement changed = listen(player, criterion);
        criterion.addProperty("trigger", "minecraft:inventory_changed");
        Advancement stock = listen(player, criterion);
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new HashMap<>();
        try {
            LegacyAdvancementChecks.replaceTag(layers, HONEYCOMBS, "minecraft:charcoal");
            RecipeItemTags replacement = LegacyAdvancementChecks.prepareItemTags(layers);
            LegacyAdvancementChecks.publishItemTags(replacement);
            assertTrue("the server snapshot really contains charcoal", RecipeItemTags.matchesActive(HONEYCOMBS, player.inventory.getStackInSlot(0)));
            player.inventory.setInventorySlotContents(1, new ItemStack(Items.STICK));
            player.openContainer.detectAndSendChanges();
            assertTrue("native inventory scan still sees the held charcoal", obtained(player, stock));
            assertFalse("unrelated stack must not re-test held charcoal", obtained(player, changed));
            player.inventory.setInventorySlotContents(2, new ItemStack(Items.COAL));
            player.openContainer.detectAndSendChanges();
            assertFalse("tag preserves the coal/charcoal metadata distinction", obtained(player, changed));
            player.inventory.getStackInSlot(0).grow(1);
            player.openContainer.detectAndSendChanges();
            assertTrue("changed stack must see the new tag without reparsing", obtained(player, changed));
        } finally {
            LegacyAdvancementChecks.publishItemTags(bundled);
        }
    }

    @Test public void freshChestSeedsOwnedSlotsAndShiftClickSeesOnlyThePlayerSide() throws Exception {
        TestPlayer player = player();
        player.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        player.openContainer.detectAndSendChanges();
        Advancement seed = listen(player, true, STONE);
        Advancement changed = listen(player, true, APPLE);
        Advancement stock = listen(player, false, APPLE);
        InventoryBasic contents = chestContents();
        Container chest = openChest(player, contents);
        assertTrue("a fresh native view compares already-held stacks with empty", obtained(player, seed));
        contents.setInventorySlotContents(0, new ItemStack(Items.APPLE, 2));
        player.inventory.setItemStack(new ItemStack(Items.APPLE));
        chest.detectAndSendChanges();
        assertFalse("chest storage and cursor are not player slots", obtained(player, changed));
        player.inventory.setItemStack(ItemStack.EMPTY);
        assertFalse(chest.transferStackInSlot(player, 0).isEmpty());
        chest.detectAndSendChanges();
        assertTrue("real chest transfer changes a mapped player slot", obtained(player, changed));
        assertFalse("the native criterion never used the chest listener", obtained(player, stock));
    }

    @Test public void closeDoesNotReplayAStackAlreadyObservedInTheChest() throws Exception {
        TestPlayer player = player();
        player.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        player.openContainer.detectAndSendChanges();
        Container chest = openChest(player, chestContents());
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        chest.detectAndSendChanges();
        Advancement changed = listen(player, true, APPLE);
        Advancement stock = listen(player, false, APPLE);
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertTrue("do not change the stock window-zero cache or listener", obtained(player, stock));
        assertFalse("closing must not replay the chest's last observed stack", obtained(player, changed));
    }

    @Test public void closeCatchesTheChangeToWindowZerosAlreadyCachedStack() throws Exception {
        TestPlayer player = player();
        player.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        player.openContainer.detectAndSendChanges();
        Container chest = openChest(player, new InventoryBasic("fixture", true, 27) {
            @Override public void closeInventory(EntityPlayer who) {
                // A real close prelude can return an item before Forge posts Close; do not sample here.
                who.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
            }
        });
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        chest.detectAndSendChanges();
        Advancement changed = listen(player, true, STONE);
        Advancement stock = listen(player, false, STONE);
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertFalse("no window-zero packet delta for A -> B -> A", obtained(player, stock));
        assertTrue("compare the real last observed B with A, not current inventory at close", obtained(player, changed));
    }

    @Test public void lateClosePollDoesNotReseedAWarmedMenu() throws Exception {
        TestPlayer player = player();
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        Container chest = openChest(player, chestContents());
        Advancement held = listen(player, true, APPLE);
        Advancement inserted = listen(player, true, STONE);

        // Same priority, registered after the production handoff listener.
        LateClosePoll late = new LateClosePoll(player, chest);
        registerCloseListener(late, LateClosePoll.class);
        try {
            player.closeContainer();
        } finally {
            MinecraftForge.EVENT_BUS.unregister(late);
        }
        assertEquals("the real Forge close post invoked the fixture listener", 1, late.calls);
        assertSame(player.inventoryContainer, player.openContainer);
        assertFalse("a close-event re-poll must not replay the unchanged held apple", obtained(player, held));
        assertTrue("a real late delta still delivers without polling window zero", obtained(player, inserted));
    }

    @Test public void fullStackChangeCanBeShareTagEqual() throws Exception {
        TestPlayer player = player();
        ItemStack stack = new ItemStack(serverTagItem);
        player.inventory.setInventorySlotContents(0, stack);
        player.openContainer.detectAndSendChanges();
        int sent = player.sink.slots;
        String filter = "{\"item\":\"r95:server_tag\",\"nbt\":\"{server_only:2}\"}";
        Advancement changed = listen(player, true, filter);
        Advancement stock = listen(player, false, filter);
        ItemStack previous = stack.copy();
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("server_only", 2);
        stack.setTagCompound(tag);
        assertFalse(ItemStack.areItemStacksEqual(previous, stack));
        assertTrue(ItemStack.areItemStacksEqualUsingNBTShareTag(previous, stack));
        player.openContainer.detectAndSendChanges();
        assertEquals("preserve Forge's network filter", sent, player.sink.slots);
        assertFalse("no new native callback", obtained(player, stock));
        assertTrue("observe the full stack before the share-tag filter", obtained(player, changed));
    }

    @Test public void ffdStacklessDiscoveryOnlyCallsNativeListeners() throws Exception {
        TestPlayer player = player();
        Advancement changed = listen(player, true, CHARCOAL);
        Advancement stock = listen(player, false, CHARCOAL);
        Advancement nativeMulti = listen(player, "minecraft:inventory_changed",
                "{\"items\":[" + CHARCOAL + "," + APPLE + "],\"slots\":{\"occupied\":{\"min\":2}}}");
        Advancement nativeBounds = listen(player, "minecraft:inventory_changed",
                "{\"items\":[" + CHARCOAL + "," + APPLE + "],\"slots\":{\"occupied\":{\"min\":3}}}");
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.COAL));
        player.inventory.setInventorySlotContents(1, new ItemStack(Items.APPLE));
        FFDCookingRecipeBook.discover(player);
        assertFalse("the old registered item_set modifier still excludes coal", obtained(player, stock));
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.COAL, 1, 1));
        FFDCookingRecipeBook.discover(player);
        assertTrue(obtained(player, stock));
        assertTrue(obtained(player, nativeMulti));
        assertFalse(obtained(player, nativeBounds));
        assertFalse("FFD's direct vanilla call supplies no stack", obtained(player, changed));
        player.openContainer.detectAndSendChanges();
        assertTrue(obtained(player, changed));
    }

    @Test public void actualFfdMenusDeliverOnlyThePlayerSlotsTheyExpose() throws Exception {
        TestPlayer player = player();
        TileEntityCookingFurnace machine = new TileEntityCookingFurnace();
        Container furnace = new ContainerCookingFurnace(player.inventory, machine);
        player.openContainer = furnace;
        furnace.addListener(player);
        Advancement changed = listen(player, true, APPLE);
        machine.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        furnace.detectAndSendChanges();
        assertFalse("FFD machine storage is not player inventory", obtained(player, changed));
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        furnace.detectAndSendChanges();
        assertTrue("FFD furnace override delegates to the native detection loop", obtained(player, changed));
        player.closeContainer();

        TileEntityLectern tile = new TileEntityLectern();
        tile.setWorld(player.world);
        Container lectern = new ContainerLectern(tile);
        player.openContainer = lectern;
        lectern.addListener(player);
        Advancement hidden = listen(player, true, STONE);
        player.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        lectern.detectAndSendChanges();
        assertFalse("real FFD lectern exposes no player slots", obtained(player, hidden));
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertTrue(obtained(player, hidden));
    }

    @Test public void nativeCommandsObserveActiveSlotsAndIgnoreProbesAndOverflow() throws Exception {
        TestPlayer player = player();
        PlayerList players = shell(DedicatedPlayerList.class);
        put(PlayerList.class, players, "playerEntityList", Collections.singletonList(player));
        player.mcServer.setPlayerList(players);
        Container chest = openChest(player, chestContents());
        Advancement nativeGive = listen(player, false, APPLE);
        Advancement changedGive = listen(player, true, "{\"item\":\"minecraft:apple\",\"count\":2}");
        new CommandGive().execute(player.mcServer, player, new String[]{"fixture", "minecraft:apple", "2"});
        assertTrue("native command polls window zero", obtained(player, nativeGive));
        assertFalse("inactive window-zero poll is not an active observation", obtained(player, changedGive));
        chest.detectAndSendChanges();
        assertTrue("active chest view sees the result, not a fake pickup", obtained(player, changedGive));
        new CommandClearInventory().execute(player.mcServer, player, new String[]{"fixture", "minecraft:apple", "0", "0"});
        Advancement one = listen(player, true, "{\"item\":\"minecraft:apple\",\"count\":1}");
        chest.detectAndSendChanges();
        assertEquals("/clear probe didn't mutate", 2, player.inventory.getStackInSlot(0).getCount());
        assertFalse(obtained(player, one));
        new CommandClearInventory().execute(player.mcServer, player, new String[]{"fixture", "minecraft:apple", "0", "1"});
        chest.detectAndSendChanges();
        assertTrue("partial clear matches the remainder", obtained(player, one));
        Advancement offhand = listen(player, true, STONE);
        new CommandReplaceItem().execute(player.mcServer, player,
                new String[]{"entity", "fixture", "slot.weapon.offhand", "minecraft:stone"});
        chest.detectAndSendChanges();
        assertFalse("actual /replaceitem offhand stays hidden while chest is active", obtained(player, offhand));
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertTrue("window zero catches up when it is active", obtained(player, offhand));
        for (int i = 0; i < 36; i++) player.inventory.setInventorySlotContents(i, new ItemStack(Items.STICK, 64));
        player.openContainer.detectAndSendChanges();
        Advancement overflow = listen(player, true, APPLE);
        new CommandGive().execute(player.mcServer, player, new String[]{"fixture", "minecraft:apple", "2"});
        assertEquals("overflow took the drop branch", 2, player.lastDrop.getCount());
        player.openContainer.detectAndSendChanges();
        assertFalse("command overflow isn't a player-slot delta", obtained(player, overflow));
    }

    @Test public void insertionMergeAndPartialRemovalMatchTheAfterCount() throws Exception {
        TestPlayer player = player();
        assertTrue(player.inventory.addItemStackToInventory(new ItemStack(Items.APPLE, 2)));
        player.openContainer.detectAndSendChanges();
        Advancement five = listen(player, true, "{\"item\":\"minecraft:apple\",\"count\":5}");
        assertTrue(player.inventory.addItemStackToInventory(new ItemStack(Items.APPLE, 3)));
        int packets = player.sink.slots;
        put(EntityPlayerMP.class, player, "isChangingQuantityOnly", true);
        player.openContainer.detectAndSendChanges();
        assertEquals("accepted click suppression affects packets only", packets, player.sink.slots);
        assertTrue("match the resulting stack, not the incoming count", obtained(player, five));
        Advancement two = listen(player, true, "{\"item\":\"minecraft:apple\",\"count\":2}");
        Advancement outgoing = listen(player, true, "{\"item\":\"minecraft:apple\",\"count\":3}");
        assertEquals(3, player.inventory.decrStackSize(0, 3).getCount());
        player.openContainer.detectAndSendChanges();
        assertTrue(obtained(player, two));
        assertFalse("not the removed count", obtained(player, outgoing));
        Advancement wildcard = listen(player, true, "{}");
        player.inventory.removeStackFromSlot(0);
        player.openContainer.detectAndSendChanges();
        assertFalse("no award for an EMPTY after-stack, even for a wildcard", obtained(player, wildcard));
    }

    @Test public void inactiveWindowZeroAndUnmappedSlotsWaitForAnActualObservation() throws Exception {
        TestPlayer player = player();
        TestMenu opaque = new TestMenu();
        opaque.add(new SlotItemHandler(new PlayerMainInvWrapper(player.inventory), 0, 0, 0));
        opaque.add(new Slot(player.inventory, 1, 0, 0));
        opaque.add(new Slot(player.inventory, 1, 0, 0));
        player.openContainer = opaque;
        opaque.addListener(player);
        Advancement changed = listen(player, true, APPLE);
        Advancement nativeApple = listen(player, false, APPLE);
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.APPLE));
        player.inventory.setInventorySlotContents(1, new ItemStack(Items.APPLE));
        opaque.detectAndSendChanges();
        player.inventoryContainer.detectAndSendChanges();
        assertTrue("inactive window-zero stock semantics are unchanged", obtained(player, nativeApple));
        assertFalse("wrapper and aliased indices aren't unambiguous player slots", obtained(player, changed));
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertTrue("private active view catches up even after native inactive detection", obtained(player, changed));

        Container chest = openChest(player, chestContents());
        Advancement offhand = listen(player, true, STONE);
        player.inventory.setInventorySlotContents(40, new ItemStack(Blocks.STONE));
        chest.detectAndSendChanges();
        assertFalse("no offhand in chest projection", obtained(player, offhand));
        player.closeContainer();
        player.openContainer.detectAndSendChanges();
        assertTrue("offhand is visible in the real ContainerPlayer", obtained(player, offhand));
    }

    @Test public void nestedNativeFailureDoesNotLeakOrEatTheEnclosingObservation() throws Exception {
        TestPlayer player = player();
        Advancement a = listen(player, true, STONE);
        Advancement b = listen(player, true, APPLE);
        Container menu = player.openContainer;
        menu.addListener(new Observer() {
            @Override public void sendSlotContents(Container container, int slot, ItemStack stack) {
                if (stack.getItem() == Items.APPLE) throw new IllegalStateException("fixture nested failure");
                if (stack.getItem() == Item.getItemFromBlock(Blocks.STONE)) {
                    player.inventory.setInventorySlotContents(1, new ItemStack(Items.APPLE));
                    try {
                        container.detectAndSendChanges();
                        fail("expected native callback failure");
                    } catch (IllegalStateException expected) {
                        assertEquals("fixture nested failure", expected.getMessage());
                    }
                    assertFalse("never grant while native callbacks are still running", obtained(player, a));
                }
            }
        });
        player.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        menu.detectAndSendChanges();
        assertTrue("the enclosing observation survived the caught nested failure", obtained(player, a));
        menu.detectAndSendChanges();
        assertFalse("no deferred award from the failed nested pass", obtained(player, b));
        player.inventory.getStackInSlot(1).grow(1);
        try {
            menu.detectAndSendChanges();
            fail("expected top-level callback failure");
        } catch (IllegalStateException expected) {
            assertEquals("fixture nested failure", expected.getMessage());
        }
        menu.detectAndSendChanges();
        assertFalse("no deferred award from the failed outer pass", obtained(player, b));
        player.inventory.setInventorySlotContents(2, new ItemStack(Items.STICK));
        Advancement recovered = listen(player, true, "{\"item\":\"minecraft:stick\"}");
        menu.detectAndSendChanges();
        assertTrue("subsequent native passes still grant", obtained(player, recovered));
    }

    @Test public void independentPlayersAndNativeDisposeKeepListenersAndViewsSeparate() throws Exception {
        TestPlayer first = player();
        first.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        first.openContainer.detectAndSendChanges();
        TestPlayer second = player();
        assertTrue("fixture reuses the numeric entity ID", first.equals(second));
        Advancement early = listen(first, true, STONE);
        first.inventory.setInventorySlotContents(1, new ItemStack(Items.STICK));
        first.openContainer.detectAndSendChanges();
        assertFalse("another player must not replace the warmed comparison view", obtained(first, early));
        first.getAdvancements().dispose();
        first.inventory.getStackInSlot(0).grow(1);
        first.openContainer.detectAndSendChanges();
        assertFalse("native dispose removed the opt-in listener", obtained(first, early));
        Advancement late = listen(second, true, STONE);
        second.inventory.setInventorySlotContents(0, new ItemStack(Blocks.STONE));
        second.openContainer.detectAndSendChanges();
        assertTrue("a new inventory with the same entity ID gets its own observations", obtained(second, late));
    }

    @Test public void strictConditionsRejectSlotBoundsAndMultipleItems() {
        for (String bad : new String[]{"{}", "{\"items\":[]}", "{\"items\":[null]}",
                "{\"items\":[" + APPLE + "," + STONE + "]}", "{\"items\":[" + APPLE + "],\"slots\":{}}"}) {
            try {
                ChangedInventoryStackTrigger.INSTANCE.deserializeInstance(json(bad), null);
                fail("accepted " + bad);
            } catch (JsonSyntaxException expected) {
                assertTrue(expected.getMessage().contains("exactly one"));
            }
        }
    }

    private static <T> T shell(Class<T> type) throws Exception {
        Field singleton = Unsafe.class.getDeclaredField("theUnsafe");
        singleton.setAccessible(true);
        return type.cast(((Unsafe) singleton.get(null)).allocateInstance(type));
    }

    private static TestPlayer player() throws Exception {
        TestPlayer player = shell(TestPlayer.class);
        player.sink = shell(Sink.class);
        player.connection = player.sink;
        put(EntityPlayer.class, player, "inventory", new InventoryPlayer(player));
        player.inventoryContainer = new ContainerPlayer(player.inventory, true, player);
        player.openContainer = player.inventoryContainer;
        WorldServer world = shell(SilentWorld.class);
        MinecraftServer server = shell(DedicatedServer.class);
        server.worlds = new WorldServer[]{world};
        player.world = world;
        player.capabilities = new PlayerCapabilities();
        put(Entity.class, player, "rand", new Random(95));
        put(EntityPlayerMP.class, player, "mcServer", server);
        put(EntityPlayer.class, player, "gameProfile", new GameProfile(UUID.randomUUID(), "fixture"));
        PlayerAdvancements progress = shell(PlayerAdvancements.class);
        put(PlayerAdvancements.class, progress, "player", player);
        put(PlayerAdvancements.class, progress, "progress", new HashMap<>());
        put(PlayerAdvancements.class, progress, "visible", new HashSet<>());
        put(PlayerAdvancements.class, progress, "visibilityChanged", new HashSet<>());
        put(PlayerAdvancements.class, progress, "progressChanged", new HashSet<>());
        put(EntityPlayerMP.class, player, "advancements", progress);
        player.addSelfToInternalCraftingInventory();
        return player;
    }

    private static Container openChest(EntityPlayerMP player, InventoryBasic contents) {
        Container chest = new ContainerChest(player.inventory, contents, player);
        chest.windowId = 1;
        player.openContainer = chest;
        chest.addListener(player);
        return chest;
    }

    private static InventoryBasic chestContents() { return new InventoryBasic("fixture", true, 27); }

    private static Advancement listen(TestPlayer p, boolean changed, String filter) throws Exception {
        return listen(p, changed ? ChangedInventoryStackTrigger.ID.toString() : "minecraft:inventory_changed",
                "{\"items\":[" + filter + "]}");
    }

    private static Advancement listen(TestPlayer p, String trigger, String conditions) throws Exception {
        return listen(p, json("{\"trigger\":\"" + trigger + "\",\"conditions\":" + conditions + "}"));
    }

    private static Advancement listen(TestPlayer p, JsonObject criterion) throws Exception {
        Map<String, Criterion> criteria = Collections.singletonMap("observed", Criterion.criterionFromJson(criterion, null));
        Advancement result = new Advancement(new ResourceLocation("r95", "fixture_" + nextAdvancement++), null, null,
                AdvancementRewards.EMPTY, criteria, new String[][]{{"observed"}});
        Method register = PlayerAdvancements.class.getDeclaredMethod("registerListeners", Advancement.class);
        register.setAccessible(true);
        register.invoke(p.getAdvancements(), result);
        return result;
    }

    private static boolean obtained(TestPlayer p, Advancement advancement) {
        return p.getAdvancements().getProgress(advancement).getCriterionProgress("observed").isObtained();
    }

    private static JsonObject json(String text) { return new JsonParser().parse(text).getAsJsonObject(); }

    private static void put(Class<?> type, Object instance, String field, Object value) throws ReflectiveOperationException {
        Field target = type.getDeclaredField(field);
        target.setAccessible(true);
        target.set(instance, value);
    }

    private static final class TestPlayer extends EntityPlayerMP {
        private Sink sink;
        private ItemStack lastDrop;
        private TestPlayer() { super(null, null, null, null); }
        @Override public void addExperience(int amount) { assertEquals(0, amount); }
        @Override public float getLuck() { return 0; }
        @Override public void setCommandStat(CommandResultStats.Type type, int amount) {}
        @Override public void sendMessage(ITextComponent message) {}
        @Override public EntityItem dropItem(ItemStack stack, boolean scatter) {
            lastDrop = stack.copy();
            return null; // Record the native command branch without spawning a world entity.
        }
    }

    private static final class SilentWorld extends WorldServer {
        private SilentWorld() { super(null, null, null, 0, null); }
        @Override public void playSound(EntityPlayer excluded, double x, double y, double z, SoundEvent sound,
                                        SoundCategory category, float volume, float pitch) {}
    }

    private static final class Sink extends NetHandlerPlayServer {
        private int slots;
        private Sink() { super(null, null, null); }
        @Override public void sendPacket(Packet<?> packet) { if (packet instanceof SPacketSetSlot) slots++; }
    }

    public static final class LateClosePoll {
        private final TestPlayer player;
        private final Container chest;
        private int calls;

        private LateClosePoll(TestPlayer player, Container chest) {
            this.player = player;
            this.chest = chest;
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onClose(PlayerContainerEvent.Close event) {
            if (event.getEntityPlayer() != player || event.getContainer() != chest) return;
            assertSame("Forge has not switched to window zero during Close", chest, player.openContainer);
            player.inventory.setInventorySlotContents(1, new ItemStack(Blocks.STONE));
            int packets = player.sink.slots;
            chest.detectAndSendChanges();
            assertEquals("stock diff only saw the new stone slot", packets + 1, player.sink.slots);
            calls++;
        }
    }

    private abstract static class Observer implements IContainerListener {
        @Override public void sendAllContents(Container menu, NonNullList<ItemStack> items) {}
        @Override public void sendWindowProperty(Container menu, int varToUpdate, int newValue) {}
        @Override public void sendAllWindowProperties(Container menu, IInventory inventory) {}
    }

    private static final class TestMenu extends Container {
        private void add(Slot slot) { addSlotToContainer(slot); }
        @Override public boolean canInteractWith(EntityPlayer player) { return true; }
    }
}
