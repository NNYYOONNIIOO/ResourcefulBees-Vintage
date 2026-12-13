package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ColonyControllerOffhandMouseTest {
    private static final int MOUSE_FOUR = 3, WINDOW = 73;
    private static final int HOTBAR_FIRST = ContainerColonyController.INVENTORY_START + 27;
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private static final Field HOVER = field(GuiContainer.class, "hoveredSlot");
    private static final Field KEYBOARD_CREATED = field(Keyboard.class, "created");
    private Locale previousLocale;
    private boolean keyboardCreated;
    private Minecraft client;
    private HeadlessPlayer player;
    private RecordingController controller;
    private ContainerColonyController menu;

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before public void setUp() throws Exception {
        previousLocale = (Locale) LOCALE.get(null);
        LOCALE.set(null, new Locale());
        // Vanilla click and Forge modifier checks read LWJGL's zeroed in-memory keys.
        // No Keyboard.create() or Display.create(); restore the input gate after each test.
        keyboardCreated = KEYBOARD_CREATED.getBoolean(null);
        KEYBOARD_CREATED.setBoolean(null, true);
        // Run the real Forge GUI methods without a display, world, connection, or key registration.
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        player = (HeadlessPlayer) unsafe.allocateInstance(HeadlessPlayer.class);
        player.inventory = new InventoryPlayer(player);
        client.player = player;
        controller = new RecordingController(client);
        client.playerController = controller;
        client.gameSettings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        client.gameSettings.keyBindInventory = binding(unsafe, Keyboard.KEY_E, KeyConflictContext.UNIVERSAL);
        client.gameSettings.keyBindPickBlock = binding(unsafe, -98, KeyConflictContext.UNIVERSAL);
        client.gameSettings.keyBindSwapHands = binding(unsafe, MOUSE_FOUR - 100, KeyConflictContext.IN_GAME);
        client.gameSettings.keyBindsHotbar = new KeyBinding[9];
        for (int i = 0; i < 9; ++i) {
            client.gameSettings.keyBindsHotbar[i] = binding(unsafe, Keyboard.KEY_1 + i, KeyConflictContext.UNIVERSAL);
        }
    }

    @After public void restoreInputAndLocale() throws Exception {
        KEYBOARD_CREATED.setBoolean(null, keyboardCreated);
        LOCALE.set(null, previousLocale);
    }

    @Test public void sideBindingSendsOneSwapForTheClickedHotbarSlotNotThePreviousHover() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.UPGRADES);
        HOVER.set(gui, menu.getSlot(HOTBAR_FIRST + 1));
        ItemStack inOffhand = new ItemStack(Items.STICK);
        player.inventory.setInventorySlotContents(ContainerColonyController.OFFHAND_SWAP_SLOT, inOffhand);
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        assertClick(HOTBAR_FIRST, ContainerColonyController.OFFHAND_SWAP_SLOT, ClickType.SWAP);
        assertSame(player, controller.lastPlayer);
        assertSame("no local mutation at the dispatch boundary", inOffhand, player.getHeldItemOffhand());
        assertTrue(player.inventory.getItemStack().isEmpty());
    }

    @Test public void sideBindingNeedsAnOwnedVisibleSlotAndAnEmptyCursor() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.OVERVIEW);
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        gui = open(ContainerColonyController.UPGRADES);
        HOVER.set(gui, menu.getSlot(HOTBAR_FIRST));
        gui.mouseClicked(150, 170, MOUSE_FOUR); // empty upgrade-page canvas, despite a stale hover
        gui.mouseReleased(150, 170, MOUSE_FOUR);
        click(gui, HOTBAR_FIRST, MOUSE_FOUR + 1); // unbound
        assertTrue(controller.clicks.toString(), controller.clicks.isEmpty());
        player.inventory.setItemStack(new ItemStack(Items.STICK));
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        // Forge's unhandled release with a carried stack still reaches its original path, not SWAP.
        assertClick(HOTBAR_FIRST, MOUSE_FOUR, ClickType.PICKUP);
        controller.clicks.clear();
        player.inventory.setItemStack(ItemStack.EMPTY);
        player.openContainer = null;
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        assertTrue(controller.clicks.isEmpty());
    }

    @Test public void primarySecondaryAndPickBlockPreserveVanillaClicks() throws Exception {
        for (int button = 0; button <= 1; ++button) {
            GuiColonyController gui = open(ContainerColonyController.UPGRADES);
            client.gameSettings.keyBindSwapHands.setKeyCode(button - 100);
            click(gui, HOTBAR_FIRST, button);
            assertClick(HOTBAR_FIRST, button, ClickType.PICKUP);
            controller.clicks.clear();
        }
        GuiColonyController gui = open(ContainerColonyController.UPGRADES);
        client.gameSettings.keyBindSwapHands.setKeyCode(MOUSE_FOUR - 100);
        client.gameSettings.keyBindPickBlock.setKeyCode(MOUSE_FOUR - 100);
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        assertClick(HOTBAR_FIRST, MOUSE_FOUR, ClickType.CLONE);
    }

    @Test public void sideBindingDoesNotInterruptAnInventoryMouseGesture() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.UPGRADES);
        Slot slot = menu.getSlot(HOTBAR_FIRST);
        gui.mouseClicked(128 + slot.xPos + 8, 42 + slot.yPos + 8, 0);
        click(gui, HOTBAR_FIRST, MOUSE_FOUR);
        assertClick(HOTBAR_FIRST, 0, ClickType.PICKUP);
    }

    @Test public void keyboardBindingStillUsesRenderedHover() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.UPGRADES);
        HOVER.set(gui, menu.getSlot(HOTBAR_FIRST));
        client.gameSettings.keyBindSwapHands.setKeyCode(Keyboard.KEY_F);
        gui.keyTyped('f', Keyboard.KEY_F);
        assertClick(HOTBAR_FIRST, ContainerColonyController.OFFHAND_SWAP_SLOT, ClickType.SWAP);
    }

    private GuiColonyController open(int page) {
        menu = new ContainerColonyController(player.inventory, new TileColonyController());
        menu.windowId = WINDOW;
        menu.selectTab(page);
        GuiColonyController gui = new GuiColonyController(menu);
        gui.mc = client;
        gui.width = 512;
        gui.height = 384;
        gui.initGui();
        return gui;
    }

    private void click(GuiColonyController gui, int index, int button) throws Exception {
        Slot slot = menu.getSlot(index);
        int x = 128 + slot.xPos + 8, y = 42 + slot.yPos + 8;
        gui.mouseClicked(x, y, button);
        gui.mouseReleased(x, y, button);
    }

    private void assertClick(int slot, int button, ClickType type) {
        assertEquals("one original windowClick call", 1, controller.clicks.size());
        assertEquals(WINDOW + ":" + slot + ":" + button + ":" + type, controller.clicks.get(0));
    }

    private static KeyBinding binding(Unsafe unsafe, int code, KeyConflictContext context) throws Exception {
        KeyBinding key = (KeyBinding) unsafe.allocateInstance(KeyBinding.class);
        key.setKeyCode(code);
        key.setKeyConflictContext(context);
        field(KeyBinding.class, "keyModifier").set(key, KeyModifier.NONE);
        return key;
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final class HeadlessPlayer extends EntityPlayerSP {
        private HeadlessPlayer() { super(null, null, null, null, null); }
        @Override public boolean isSpectator() { return false; }
    }

    private static final class RecordingController extends PlayerControllerMP {
        private final List<String> clicks = new ArrayList<>();
        private EntityPlayer lastPlayer;
        private RecordingController(Minecraft client) { super(client, null); }
        @Override public ItemStack windowClick(int window, int slot, int button, ClickType type, EntityPlayer player) {
            lastPlayer = player;
            clicks.add(window + ":" + slot + ":" + button + ":" + type);
            return ItemStack.EMPTY;
        }
    }
}
