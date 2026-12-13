package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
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
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

/** Real mapped GUI key input. Standalone sidecar: LWJGL modifier reads require a native library, but no display. */
public final class ColonyControllerVerticalFocusTest {
    private static final Field FOCUS = field(GuiColonyController.class, "focus");
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private static final Field KEYBOARD = field(Keyboard.class, "created");
    private static final int[][] SIZES = {{512, 384}, {427, 240}};
    private Locale priorLocale;
    private boolean keyboardCreated;
    private Minecraft client;
    private Player player;
    private ContainerColonyController menu;

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before public void setup() throws Exception {
        priorLocale = (Locale) LOCALE.get(null);
        LOCALE.set(null, new Locale());
        keyboardCreated = KEYBOARD.getBoolean(null);
        KEYBOARD.setBoolean(null, true); // Tab reads LWJGL's empty in-memory modifier state, not physical input.
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        player = (Player) unsafe.allocateInstance(Player.class);
        player.inventory = new InventoryPlayer(player);
        client.player = player;
        WorldClient world = (WorldClient) unsafe.allocateInstance(WorldClient.class);
        field(World.class, "isRemote").setBoolean(world, true);
        player.world = world;
        client.gameSettings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        KeyBinding close = (KeyBinding) unsafe.allocateInstance(KeyBinding.class);
        close.setKeyConflictContext(KeyConflictContext.UNIVERSAL);
        field(KeyBinding.class, "keyModifier").set(close, KeyModifier.NONE);
        close.setKeyCode(Keyboard.KEY_E);
        client.gameSettings.keyBindInventory = close;
    }

    @After public void restore() throws Exception {
        KEYBOARD.setBoolean(null, keyboardCreated);
        LOCALE.set(null, priorLocale);
    }

    @Test public void verticalArrowsRetainTheFocusedTabWithNoActionableBody() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (int[] size : SIZES) for (int page = 0; page < 4; ++page) {
            for (int arrow : new int[]{Keyboard.KEY_UP, Keyboard.KEY_DOWN}) {
                GuiColonyController gui = open(size, page, false);
                for (int i = 0; i <= page; ++i) send(gui, Keyboard.KEY_TAB);
                assertEquals("Tab setup", page, focus(gui));
                send(gui, arrow);
                int actual = focus(gui);
                if (actual != page) wrong.add(scenario(size, page, arrow) + " got=" + actual);
                assertEquals("focus navigation does not select a page", page, menu.tab());
                assertEquals("default arrows do not close the screen", 0, player.closes);
            }
        }
        assertEquals("vertical key must not walk the horizontal strip: " + wrong, 0, wrong.size());
    }

    @Test public void verticalHeaderArrowPreservesNativeInventoryCloseBinding() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (int[] size : SIZES) for (int page = 0; page < 4; ++page) {
            for (int arrow : new int[]{Keyboard.KEY_UP, Keyboard.KEY_DOWN}) {
                GuiColonyController gui = open(size, page, false);
                for (int i = 0; i <= page; ++i) send(gui, Keyboard.KEY_TAB);
                client.gameSettings.keyBindInventory.setKeyCode(arrow);
                player.closes = 0;
                send(gui, arrow);
                int actual = focus(gui);
                if (player.closes != 1 || actual != page) wrong.add(scenario(size, page, arrow)
                        + " close=" + player.closes + " focus=" + actual);
                assertEquals(page, menu.tab());
            }
        }
        assertEquals("native inventory-close must receive vertical arrow: " + wrong, 0, wrong.size());
    }

    @Test public void tabCyclesButHorizontalArrowsStillStopAtTheEnds() throws Exception {
        for (int[] size : SIZES) {
            GuiColonyController gui = open(size, ContainerColonyController.OVERVIEW, false);
            assertPath(gui, Keyboard.KEY_TAB, 0, 1, 2, 3, 0);
            assertPath(gui, Keyboard.KEY_RIGHT, 1, 2, 3, 3);
            assertPath(gui, Keyboard.KEY_LEFT, 2, 1, 0, 0);
            assertEquals(ContainerColonyController.OVERVIEW, menu.tab());
        }
    }

    private static void assertPath(GuiColonyController gui, int key, int... path) throws Exception {
        for (int expected : path) {
            send(gui, key);
            assertEquals(expected, focus(gui));
        }
    }

    @Test public void populatedDetailAndModalVerticalNavigationRemainLocal() throws Exception {
        for (int[] size : SIZES) {
            GuiColonyController gui = open(size, ContainerColonyController.ROUTES, true);
            assertPath(gui, Keyboard.KEY_TAB, 0, 1, 2, 3);
            assertPath(gui, Keyboard.KEY_DOWN, 12); // Route selector, not an inert top strip
            assertPath(gui, Keyboard.KEY_UP, 3);
            assertPath(gui, Keyboard.KEY_DOWN, 12, 4); // selector and first details action, Edit Source
            assertPath(gui, Keyboard.KEY_UP, 12);
            openPicker(gui, "ROUTE");
            client.gameSettings.keyBindInventory.setKeyCode(Keyboard.KEY_DOWN);
            player.closes = 0;
            assertPath(gui, Keyboard.KEY_DOWN, 32, 33, 34, 35, 32); // Four choices are not four tabs.
            assertPath(gui, Keyboard.KEY_UP, 35);
            assertEquals("modal navigation does not fall through to inventory close", 0, player.closes);
            assertEquals(ContainerColonyController.ROUTES, menu.tab());
        }
    }

    private GuiColonyController open(int[] size, int page, boolean filled) throws Exception {
        return open(size, page, filled ? Arrays.asList(route(1), route(2), route(3), route(4)) : Collections.emptyList());
    }

    private GuiColonyController open(int[] size, int page, List<RouteView> routes) {
        return open(size, page, routes, Collections.emptyList());
    }

    private GuiColonyController open(int[] size, int page, List<RouteView> routes, List<CourierSnapshot> couriers) {
        menu = new ContainerColonyController(player.inventory, new TileColonyController());
        menu.selectTab(page);
        if (!routes.isEmpty() || !couriers.isEmpty()) menu.receiveView(new View(16, 4, 2, 0, 0, routes, couriers));
        GuiColonyController gui = new GuiColonyController(menu);
        gui.mc = client;
        gui.width = size[0];
        gui.height = size[1];
        gui.initGui();
        return gui;
    }

    private static RouteView route(int idx) throws Exception {
        Constructor<RouteView> ctor = RouteView.class.getDeclaredConstructor(UUID.class, Resource.class,
                Endpoint.class, Endpoint.class, boolean.class, boolean.class, boolean.class, boolean.class, int.class);
        ctor.setAccessible(true);
        return ctor.newInstance(new UUID(0, idx), Resource.ITEM,
                new Endpoint(new BlockPos(1, 4, 0), EnumFacing.UP), new Endpoint(new BlockPos(2, 4, 0), EnumFacing.UP),
                true, false, true, false, 5);
    }
    private static void openPicker(GuiColonyController gui, String name) throws Exception {
        Class<?> picker = Class.forName(GuiColonyController.class.getName() + "$Picker");
        Method open = GuiColonyController.class.getDeclaredMethod("openPicker", picker);
        open.setAccessible(true);
        open.invoke(gui, field(picker, name).get(null));
    }
    private static String scenario(int[] size, int page, int arrow) {
        return size[0] + "x" + size[1] + " page=" + page + " " + (arrow == Keyboard.KEY_UP ? "UP" : "DOWN");
    }
    private static void send(GuiColonyController gui, int key) throws Exception { gui.keyTyped('\0', key); }
    private static int focus(GuiColonyController gui) throws Exception { return FOCUS.getInt(gui); }
    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Exception error) { throw new AssertionError(error); }
    }

    /** Run only the new populated-route case without rerunning the existing page/overlay tests. */
    public static final class RouteBoundaries {
        @Test public void unboundAndReboundArrowsStopAtThePopulatedRouteBoundaries() throws Exception {
            bootstrap();
            ColonyControllerVerticalFocusTest fixture = new ColonyControllerVerticalFocusTest();
            fixture.setup();
            List<String> wrong = new ArrayList<>();
            try {
                List<RouteView> routes = Collections.singletonList(route(1));
                for (int[] size : SIZES) for (int start = 0; start <= 4; start++) {
                    boolean top = start < 4;
                    int arrow = top ? Keyboard.KEY_UP : Keyboard.KEY_DOWN;
                    int expected = top ? start : 9; // Last detail button is Delete Route.
                    for (boolean rebound : new boolean[]{false, true}) {
                        fixture.client.gameSettings.keyBindInventory.setKeyCode(rebound ? arrow : Keyboard.KEY_E);
                        GuiColonyController gui = fixture.open(size, ContainerColonyController.ROUTES, routes);
                        fixture.player.closes = 0;
                        for (int i = 0; i < (top ? start + 1 : 11); ++i) send(gui, Keyboard.KEY_TAB);
                        assertEquals("Tab setup", expected, focus(gui));
                        send(gui, arrow);
                        int after = focus(gui);
                        int closes = fixture.player.closes;
                        assertEquals("Arrow never activates a tab by itself", ContainerColonyController.ROUTES, fixture.menu.tab());
                        if (after != expected || closes != (rebound ? 1 : 0)) {
                            String key = scenario(size, ContainerColonyController.ROUTES, arrow) + " start=" + expected;
                            wrong.add(key + " rebound=" + rebound + " focus=" + after + " closes=" + closes);
                        } else if (!top && !rebound) {
                            send(gui, Keyboard.KEY_TAB);
                            assertEquals("Tab still wraps from Delete Route to Overview", 0, focus(gui));
                        }
                    }
                }
            } finally {
                fixture.restore();
            }
            assertEquals("Wrong populated route boundaries: " + wrong, 0, wrong.size());
        }
    }

    public static final class CourierArrows {
        @Test public void populatedCouriersUseDirectionalFocusWithoutLosingInventoryClose() throws Exception {
            bootstrap();
            ColonyControllerVerticalFocusTest fixture = new ColonyControllerVerticalFocusTest();
            fixture.setup();
            List<String> wrong = new ArrayList<>();
            try {
                // UI focus IDs for the four tabs, courier selector, mode, and preferred route.
                int[] controls = {0, 1, 2, 3, 13, 11, 14};
                int[] keys = {Keyboard.KEY_UP, Keyboard.KEY_DOWN};
                for (int[] size : SIZES) for (boolean manual : new boolean[]{false, true}) {
                    CourierSnapshot bee = new CourierSnapshot(new UUID(0, 1), "Courier Bee", CourierSnapshot.Location.ACTIVE,
                            null, CourierTrip.State.IDLE, "", 0, manual, null);
                    int[][] targets = {{0, 4}, {1, 4}, {2, 4}, {3, 4}, {0, 5}, {4, manual ? 6 : 5}, {5, 6}};
                    int last = manual ? 6 : 5;
                    int[] failures = new int[2];
                    for (int start = 0; start <= last; ++start) {
                        for (int direction = 0; direction < 2; ++direction) for (int rebound = 0; rebound < 2; ++rebound) {
                            int key = keys[direction];
                            fixture.client.gameSettings.keyBindInventory.setKeyCode(rebound == 0 ? Keyboard.KEY_E : key);
                            fixture.player.closes = 0;
                            GuiColonyController gui = fixture.open(size, ContainerColonyController.COURIERS,
                                    Collections.emptyList(), Collections.singletonList(bee));
                            for (int i = 0; i <= start; ++i) send(gui, Keyboard.KEY_TAB);
                            assertEquals("Tab setup", controls[start], focus(gui));
                            send(gui, key);
                            int after = focus(gui), closes = fixture.player.closes;
                            assertEquals("Arrows do not activate a tab", ContainerColonyController.COURIERS, fixture.menu.tab());
                            if (after != controls[targets[start][direction]] || closes != rebound) {
                                ++failures[rebound];
                                wrong.add(scenario(size, ContainerColonyController.COURIERS, key) + " manual=" + manual
                                        + " start=" + controls[start] + " rebound=" + rebound + " focus=" + after + " closes=" + closes);
                            }
                            if (start == last && direction == 1 && rebound == 0 && after == controls[last]) {
                                assertPath(gui, Keyboard.KEY_TAB, 0); // Tab still wraps at the bottom.
                            }
                        }
                    }
                    fixture.client.gameSettings.keyBindInventory.setKeyCode(Keyboard.KEY_DOWN);
                    fixture.player.closes = 0;
                    GuiColonyController gui = fixture.open(size, ContainerColonyController.COURIERS,
                            Collections.emptyList(), Collections.singletonList(bee));
                    openPicker(gui, "COURIER");
                    assertPath(gui, Keyboard.KEY_DOWN, 32, 32);
                    assertEquals("Courier popup keeps the arrow local", 0, fixture.player.closes);
                    send(gui, Keyboard.KEY_ESCAPE);
                    assertEquals("Escape only dismisses the popup", 0, fixture.player.closes);
                    assertEquals(-1, focus(gui));
                    System.out.printf("COURIER_ARROW_MAPPED %dx%d manual=%b default-wrong=%d rebound-wrong=%d%n",
                            size[0], size[1], manual, failures[0], failures[1]);
                }
            } finally {
                fixture.restore();
            }
            assertEquals("Wrong courier arrow dispatch: " + wrong, 0, wrong.size());
        }
    }

    private static final class Player extends EntityPlayerSP {
        int closes;
        private Player() { super(null, null, null, null, null); }
        @Override public boolean isSpectator() { return false; }
        @Override public void closeScreen() { ++closes; }
    }
}
