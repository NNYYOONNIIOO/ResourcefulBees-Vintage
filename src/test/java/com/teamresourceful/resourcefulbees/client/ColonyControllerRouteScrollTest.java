package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import sun.misc.Unsafe;

import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.Assert.*;

/** Exercises the mapped GUI wheel/button paths, not a second implementation of selection or scrolling. */
@RunWith(Parameterized.class)
public final class ColonyControllerRouteScrollTest {
    @Parameterized.Parameters(name = "{0}x{1}")
    public static Object[][] sizes() { return new Object[][] {{512, 384}, {427, 240}}; }

    private static final Field PICKER = field(GuiColonyController.class, "openPicker");
    private static final Field SELECTED = field(GuiColonyController.class, "selectedRoute");
    private static final Field MAIN = field(GuiColonyController.class, "main");
    private static final Field DETAILS = field(GuiColonyController.class, "routes");
    private static final Field OPTIONS = field(GuiColonyController.class, "options");
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private static final Class<?> PANEL = DETAILS.getType();
    private static final Field ROWS = field(PANEL, "rows");
    private static final Field SCROLL = field(PANEL, "scroll");
    private static final List<String> TARGET_ROWS = Arrays.asList("Selected route", "Status: Disabled", "Resource: FLUID",
            "Priority: 72", "Source: 81, 64, -42", "Destination: 84, 63, -39");

    private final int width, height;
    private final List<RouteView> routes = new ArrayList<>();
    private Locale previousLocale;
    private GuiColonyController gui;
    private ContainerColonyController menu;

    public ColonyControllerRouteScrollTest(int width, int height) {
        this.width = width;
        this.height = height;
    }

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before @SuppressWarnings("unchecked") public void openRoutes() throws Exception {
        previousLocale = (Locale) LOCALE.get(null);
        Locale locale = new Locale();
        Properties lang = new Properties();
        try (InputStreamReader in = new InputStreamReader(getClass().getResourceAsStream(
                "/assets/resourcefulbees/lang/en_us.lang"), StandardCharsets.UTF_8)) {
            lang.load(in);
        }
        Map<String, String> labels = (Map<String, String>) field(Locale.class, "properties").get(locale);
        for (String key : lang.stringPropertyNames()) labels.put(key, lang.getProperty(key));
        LOCALE.set(null, locale);

        // No game/client constructor, window, native audio, world tick or network connection.
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        Minecraft client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        EntityPlayerSP player = (EntityPlayerSP) unsafe.allocateInstance(EntityPlayerSP.class);
        player.inventory = new InventoryPlayer(player);
        client.player = player;
        WorldClient world = (WorldClient) unsafe.allocateInstance(WorldClient.class);
        field(World.class, "isRemote").setBoolean(world, true);
        player.world = world;
        field(Minecraft.class, "mcSoundHandler").set(client, unsafe.allocateInstance(SilentSoundHandler.class));

        menu = new ContainerColonyController(player.inventory, new TileColonyController());
        menu.selectTab(ContainerColonyController.ROUTES);
        for (int i = 1; i <= 7; i++) routes.add(route(i));
        receive(routes);
        gui = new GuiColonyController(menu);
        gui.mc = client;
        gui.width = width;
        gui.height = height;
        gui.initGui();
    }

    @After public void restoreLocale() throws Exception { LOCALE.set(null, previousLocale); }

    @Test public void aDifferentRouteStartsAtTop() throws Exception { chooseLast(false); }

    @Test public void aDifferentRouteFromReorderedPopupStartsAtTop() throws Exception { chooseLast(true); }

    @Test public void dismissAndSameRouteLeaveDetailScroll() throws Exception {
        int before = scrollFirstRoute();
        openPicker();
        // The dismissal lands over the Couriers tab; it must not click through or reset the current route.
        click(ColonyControllerLayout.tabX(ContainerColonyController.COURIERS) + 12, ColonyControllerLayout.TAB_Y + 7);
        assertFirstRouteAt(before);
        openPicker();
        clickRow(OPTIONS.get(gui), 0);
        assertFirstRouteAt(before);
    }

    @Test public void refreshAndRemovedPopupChoiceLeaveDetailScroll() throws Exception {
        int before = scrollFirstRoute();
        openPicker();
        wheelToBottom(OPTIONS.get(gui));
        receive(routes.subList(0, 6)); // The mouse still sees the frozen seventh entry, whose UUID is gone.
        refreshWhileOpen(before);
        clickRow(OPTIONS.get(gui), 6);
        assertFirstRouteAt(before);
    }

    private void chooseLast(boolean reorder) throws Exception {
        int before = scrollFirstRoute();
        openPicker();
        Object popup = OPTIONS.get(gui);
        wheelToBottom(popup);
        if (reorder) {
            List<RouteView> reordered = new ArrayList<>(routes);
            Collections.swap(reordered, 1, 6); // The still-open popup's last row must select UUID 7, not UUID 2.
            receive(reordered);
            refreshWhileOpen(before);
        }
        clickRow(popup, 6);
        assertNull("route choice must close the popup", PICKER.get(gui));
        assertEquals(routes.get(6).id, SELECTED.get(gui));
        assertEquals(ContainerColonyController.ROUTES, menu.tab());
        Object details = DETAILS.get(gui);
        List<String> labels = new ArrayList<>();
        for (Object row : rows(details).subList(0, TARGET_ROWS.size())) {
            labels.add((String) field(row.getClass(), "label").get(row));
        }
        assertEquals("new selection must show its actual route values", TARGET_ROWS, labels);
        int scroll = SCROLL.getInt(details);
        assertEquals(width + "x" + height + " reordered=" + reorder + " old=" + before
                + " UUID=" + SELECTED.get(gui) + " new detail scroll", 0, scroll);
        for (Object row : rows(details).subList(0, TARGET_ROWS.size())) {
            int y = panelField(details, "y"), top = rowY(details, row);
            assertTrue("metadata must be fully inside the draw viewport: " + labels,
                    top >= y && top + field(row.getClass(), "height").getInt(row) <= y + panelField(details, "height"));
        }
        System.out.printf("ROUTE_SCROLL %dx%d reordered=%b %d->%d header/status/priority/endpoints=visible%n",
                width, height, reorder, before, scroll);
    }

    private int scrollFirstRoute() throws Exception {
        Object panel = DETAILS.get(gui);
        assertEquals(routes.get(0).id, SELECTED.get(gui));
        assertEquals(0, SCROLL.getInt(panel));
        wheelToBottom(panel);
        int scroll = SCROLL.getInt(panel);
        assertTrue("first route details must overflow in both sizes", scroll > 0);
        assertEquals(panelField(panel, "contentHeight") - panelField(panel, "height"), scroll);
        return scroll;
    }

    private void openPicker() throws Exception {
        clickRow(MAIN.get(gui), 1);
        assertNotNull(PICKER.get(gui));
        assertEquals(7, rows(OPTIONS.get(gui)).size());
    }

    private void refreshWhileOpen(int before) throws Exception {
        assertFalse(gui.scrollAt(0, 0, -120)); // Refresh through input, outside both panels; the popup remains modal.
        assertNotNull(PICKER.get(gui));
        assertEquals(7, rows(OPTIONS.get(gui)).size());
        assertEquals(before, SCROLL.getInt(DETAILS.get(gui)));
    }

    private void assertFirstRouteAt(int before) throws Exception {
        assertNull(PICKER.get(gui));
        assertEquals(routes.get(0).id, SELECTED.get(gui));
        assertEquals(ContainerColonyController.ROUTES, menu.tab());
        assertEquals(before, SCROLL.getInt(DETAILS.get(gui)));
    }

    private void wheelToBottom(Object panel) throws Exception {
        int x = gui.getGuiLeft() + panelField(panel, "x") + 12;
        int y = gui.getGuiTop() + panelField(panel, "y") + 6;
        for (int i = 0; i < 12; i++) assertTrue("overflowing panel must consume wheel", gui.scrollAt(x, y, -120));
    }

    private void clickRow(Object panel, int index) throws Exception {
        Object row = rows(panel).get(index);
        int y = rowY(panel, row) + field(row.getClass(), "height").getInt(row) / 2;
        int top = panelField(panel, "y");
        assertTrue("click must hit a row inside the panel", y >= top && y < top + panelField(panel, "height"));
        click(panelField(panel, "x") + 12, y);
    }

    private void click(int x, int y) throws Exception {
        gui.mouseClicked(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
        gui.mouseReleased(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
    }

    private void receive(List<RouteView> snapshot) {
        menu.receiveView(new View(16, 8, 2, 0, 0, new ArrayList<>(snapshot), Collections.emptyList()));
    }

    private static RouteView route(int i) throws Exception {
        Constructor<RouteView> constructor = RouteView.class.getDeclaredConstructor(UUID.class, Resource.class,
                Endpoint.class, Endpoint.class, boolean.class, boolean.class, boolean.class, boolean.class, int.class);
        constructor.setAccessible(true);
        boolean target = i == 7;
        return constructor.newInstance(new UUID(0, i), target ? Resource.FLUID : Resource.ITEM,
                new Endpoint(target ? new BlockPos(81, 64, -42) : new BlockPos(i, 4, 0), EnumFacing.UP),
                new Endpoint(target ? new BlockPos(84, 63, -39) : new BlockPos(i, 4, 2), EnumFacing.UP),
                !target, false, true, false, target ? 72 : 5);
    }

    private static List<?> rows(Object panel) throws Exception { return (List<?>) ROWS.get(panel); }
    private static int panelField(Object panel, String name) throws Exception { return field(PANEL, name).getInt(panel); }
    private static int rowY(Object panel, Object row) throws Exception {
        Method method = PANEL.getDeclaredMethod("rowY", row.getClass());
        method.setAccessible(true);
        return (int) method.invoke(panel, row);
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static final class SilentSoundHandler extends SoundHandler {
        private SilentSoundHandler() { super(null, null); } // Allocated without calling the constructor.
        @Override public void playSound(ISound sound) { }
    }
}
