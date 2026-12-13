package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/** Standalone mapped regression: LWJGL reads modifier state, but no window or game is started. */
@RunWith(Parameterized.class)
public class ColonyControllerTabInventoryR92Test {
    private static final Field FOCUS = field(GuiColonyController.class, "focus");
    private static final Field PICKER = field(GuiColonyController.class, "openPicker");
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private static final Field KEYBOARD = field(Keyboard.class, "created");
    private final int width, height;
    private boolean previousKeyboard;
    private Locale previousLocale;
    private KeyBinding inventory;
    private ContainerColonyController menu;
    private GuiColonyController gui;
    private Player player;

    @Parameterized.Parameters(name = "{0}x{1}")
    public static Object[][] sizes() { return new Object[][]{{512, 384}, {427, 240}}; }

    public ColonyControllerTabInventoryR92Test(int width, int height) {
        this.width = width;
        this.height = height;
    }

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before public void openRoutes() throws Exception {
        previousLocale = (Locale) LOCALE.get(null);
        previousKeyboard = KEYBOARD.getBoolean(null);
        LOCALE.set(null, new Locale());
        KEYBOARD.setBoolean(null, true); // Inert LWJGL key state; do not create a keyboard or a display.
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        Minecraft client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        client.gameSettings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        inventory = (KeyBinding) unsafe.allocateInstance(KeyBinding.class);
        inventory.setKeyConflictContext(KeyConflictContext.UNIVERSAL);
        field(KeyBinding.class, "keyModifier").set(inventory, KeyModifier.NONE);
        inventory.setKeyCode(Keyboard.KEY_E);
        client.gameSettings.keyBindInventory = inventory;
        player = (Player) unsafe.allocateInstance(Player.class);
        player.inventory = new InventoryPlayer(player);
        player.world = (WorldClient) unsafe.allocateInstance(WorldClient.class);
        field(World.class, "isRemote").setBoolean(player.world, true);
        client.player = player;

        Constructor<RouteView> ctor = RouteView.class.getDeclaredConstructor(UUID.class, Resource.class,
                Endpoint.class, Endpoint.class, boolean.class, boolean.class, boolean.class, boolean.class, int.class);
        ctor.setAccessible(true);
        RouteView route = ctor.newInstance(new UUID(0, 1), Resource.ITEM,
                new Endpoint(new BlockPos(1, 4, 0), EnumFacing.UP), new Endpoint(new BlockPos(2, 4, 0), EnumFacing.UP),
                true, false, true, false, 5);
        menu = new ContainerColonyController(player.inventory, new TileColonyController());
        menu.selectTab(ContainerColonyController.ROUTES);
        menu.receiveView(new View(16, 4, 2, 0, 0, Collections.singletonList(route), Collections.emptyList()));
        gui = new GuiColonyController(menu);
        gui.mc = client;
        gui.width = width;
        gui.height = height;
        gui.initGui();
        player.screen = gui;
    }

    @After public void restore() throws Exception {
        KEYBOARD.setBoolean(null, previousKeyboard);
        LOCALE.set(null, previousLocale);
    }

    @Test public void reboundTabFocusesEditSourceBeforeNativeClose() throws Exception {
        tabs(5); // Four tab buttons, then the route picker.
        assertFocus(12);
        assertReboundClose(4);
    }

    @Test public void reboundTabWrapsBackToTheFirstTabBeforeNativeClose() throws Exception {
        tabs(11);
        assertFocus(9); // Delete Route (focused, never pressed).
        assertReboundClose(0);
    }

    @Test public void defaultTabOnlyTraversesAndInventoryEStillCloses() throws Exception {
        tabs(6);
        assertFocus(4);
        assertEquals(0, player.closes);
        gui.keyTyped('\0', Keyboard.KEY_E);
        assertEquals(1, player.closes);
        assertEquals(4, player.focusAtClose);
    }

    @Test public void reboundTabStaysInsideTheOpenRoutePicker() throws Exception {
        Class<?> pickerType = PICKER.getType();
        Object routePicker = field(pickerType, "ROUTE").get(null);
        Method open = GuiColonyController.class.getDeclaredMethod("openPicker", pickerType);
        open.setAccessible(true);
        open.invoke(gui, routePicker); // Bypass only button audio; run the production popup setup.
        inventory.setKeyCode(Keyboard.KEY_TAB);
        tabs(1);
        assertFocus(32);
        assertSame(routePicker, PICKER.get(gui));
        assertEquals(0, player.closes);
        gui.keyTyped('\0', Keyboard.KEY_ESCAPE);
        assertFocus(-1);
        assertEquals(0, player.closes);
    }

    private void assertReboundClose(int nextFocus) throws Exception {
        assertEquals(0, player.closes);
        inventory.setKeyCode(Keyboard.KEY_TAB);
        tabs(1);
        assertFocus(nextFocus);
        assertEquals("Tab moved focus but did not reach the Inventory close binding", 1, player.closes);
        assertEquals("Close must run after focus traversal", nextFocus, player.focusAtClose);
    }

    private void tabs(int count) throws Exception {
        for (int i = 0; i < count; ++i) gui.keyTyped('\0', Keyboard.KEY_TAB);
    }

    private void assertFocus(int expected) throws Exception {
        assertEquals(expected, FOCUS.getInt(gui));
        assertEquals("Focus traversal never selects another page", ContainerColonyController.ROUTES, menu.tab());
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static final class Player extends EntityPlayerSP {
        GuiColonyController screen;
        int closes, focusAtClose;
        private Player() { super(null, null, null, null, null); }
        @Override public boolean isSpectator() { return false; }
        @Override public void closeScreen() {
            ++closes;
            try { focusAtClose = FOCUS.getInt(screen); }
            catch (IllegalAccessException e) { throw new AssertionError(e); }
        }
    }
}
