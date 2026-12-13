package local.rb112.r90focus;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.settings.KeyModifier;
import org.lwjgl.input.Mouse;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageOutputStream;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;

import static local.rb112.r90focus.R90FocusProbe.need;
import static org.lwjgl.input.Keyboard.*;

/** Read-only GUI observation. All initial/next focus is acquired through stock GuiScreen.handleInput. */
final class FocusJourney {
    private static final int NO_FOCUS = -1, BEE_ROW = 100, PREVIEW = 2, OVERVIEW = 30;
    private static final int COURIERS = ContainerColonyController.COURIERS, SELECTOR = 13, MODE = 11, PREFERRED = 14;
    private static final Step[] BOOK = {
            step("b-select", 0, BEE_ROW),
            frame("b-clipped", -960, BEE_ROW),
            frame("b-right", KEY_RIGHT, PREVIEW),
            step("b-enter", KEY_RETURN, PREVIEW), step("b-numpad", KEY_NUMPADENTER, PREVIEW),
            step("b-space", KEY_SPACE, PREVIEW), step("b-upper-boundary", KEY_UP, PREVIEW),
            frame("b-down", KEY_DOWN, OVERVIEW), step("b-up", KEY_UP, PREVIEW),
            step("b-tab", KEY_TAB, OVERVIEW), step("b-back-preview", -KEY_TAB, PREVIEW),
            step("b-back-result", -KEY_TAB, BEE_ROW), step("b-tab-preview", KEY_TAB, PREVIEW),
            step("b-escape", KEY_ESCAPE, PREVIEW)
    };
    private static final Step[] COLONY = {
            step("c-tab-overview", KEY_TAB, 0), step("c-tab-routes", KEY_TAB, 1),
            step("c-tab-couriers", KEY_TAB, COURIERS), frame("c-open-page", KEY_RETURN, COURIERS),
            step("c-tab-up", KEY_UP, COURIERS), frame("c-selector", KEY_DOWN, SELECTOR),
            step("c-selector-up", KEY_UP, 0), step("c-overview-up", KEY_UP, 0),
            step("c-overview-down", KEY_DOWN, SELECTOR), step("c-mode", KEY_DOWN, MODE),
            frame("c-preferred", KEY_DOWN, PREFERRED), step("c-bottom", KEY_DOWN, PREFERRED),
            step("c-preferred-up", KEY_UP, MODE), step("c-mode-up", KEY_UP, SELECTOR),
            step("c-mode-again", KEY_DOWN, MODE), step("c-switch-auto", KEY_RETURN, MODE),
            frame("c-auto-bottom", KEY_DOWN, MODE), step("c-auto-up", KEY_UP, SELECTOR),
            step("c-auto-mode", KEY_DOWN, MODE), step("c-switch-manual", KEY_RETURN, MODE),
            frame("c-rebind-ready", KEY_UP, SELECTOR), step("c-rebound-down", KEY_DOWN, MODE)
    };

    private final Minecraft mc;
    private final JsonObject trace;
    private final int frameWidth, frameHeight;
    private final JsonArray bookRows = new JsonArray(), colonyRows = new JsonArray();
    private GuiScreen screen;
    private ContainerColonyController menu;
    private R90FocusProbe.CloseTap tap;
    private IntegratedServer server;
    private UUID courier;
    private int index, renders, usedRender, window;
    private JsonObject pending;
    private boolean inBook;
    private Future<Integer> serverSample;

    FocusJourney(Minecraft mc, JsonObject trace) {
        this.mc = mc;
        this.trace = trace;
        frameWidth = mc.displayWidth;
        frameHeight = mc.displayHeight;
        need((frameWidth == 854 && frameHeight == 480) || (frameWidth == 1024 && frameHeight == 768),
                "use an archived stock host size");
        JsonArray display = new JsonArray();
        display.add(frameWidth); display.add(frameHeight);
        trace.add("display", display);
        trace.add("book", bookRows);
        trace.add("colony", colonyRows);
    }

    void book(GuiScreen gui) throws Exception {
        attach(gui);
        inBook = true;
        need(!((Boolean) read(gui, "creative")) && read(gui, "page") == null, "not a fresh survival Beepedia");
    }

    void colony(GuiColonyController gui, IntegratedServer server, UUID courier, R90FocusProbe.CloseTap tap) {
        attach(gui);
        inBook = false;
        menu = (ContainerColonyController) gui.inventorySlots;
        window = menu.windowId;
        need(window > 0 && window <= 100 && mc.player.openContainer == menu && tap.count() == 0, "not a native window");
        this.server = server;
        this.courier = courier;
        this.tap = tap;
        trace.addProperty("courier", courier.toString());
        trace.addProperty("window", window);
    }

    private void attach(GuiScreen gui) {
        screen = gui;
        index = 0;
        usedRender = renders;
        checkDimensions(gui);
        Mouse.setCursorPosition(1, mc.displayHeight - 1); // Park the physical pointer on the isolated desktop, away from focus targets.
    }

    boolean bookTick(int tick) throws Exception {
        need(mc.currentScreen == screen, "Beepedia closed before Escape");
        if (usedRender == renders) return false;
        Step step = BOOK[index];
        JsonObject before = bookState();
        int x = -1, y = -1;
        if (step.input == 0) {
            GuiButton b = rowButton();
            need(b != null && b.enabled && b.visible && R90FocusProbe.BEE.equals(read(read(b, "entry"), "id")),
                    "first native enabled row must be the discovered Wither Bee");
            x = b.x + 10;
            y = b.y + 8;
        } else if (step.input == -960) {
            Object viewport = read(screen, "resultList");
            x = integer(viewport, "left") + 8;
            y = integer(viewport, "top") + 12;
        }
        JsonObject row = dispatch(step, before, x, y, tick, bookRows);
        JsonObject after = row.getAsJsonObject("after");
        int sidebar = index >= 1 && index <= 10 ? 80 : 0;
        need(before.get("focus").getAsInt() == (index == 0 ? NO_FOCUS : BOOK[index - 1].focus)
                && R90FocusProbe.BEE.toString().equals(after.get("bee").getAsString())
                && after.get("category").getAsString().equals("BEES") && after.get("section").getAsString().equals("OVERVIEW")
                && after.get("sort").getAsString().equals("NAME") && after.get("query").getAsString().isEmpty()
                && !after.get("sort_open").getAsBoolean() && after.get("entity").getAsBoolean()
                && after.get("detail").getAsInt() == 0 && after.get("sidebar").getAsInt() == sidebar
                && after.get("row_visible").getAsBoolean() == (sidebar == 0), "wrong book state: " + row);
        ++index;
        return index == BOOK.length;
    }

    boolean colonyTick(int tick) throws Exception {
        if (index == COLONY.length) {
            need(closed(), "rebound key did not close the original client container");
            int tab = sampleTab(true);
            if (tab != -1 || tap.count() == 0) return false;
            need(tap.count() == 1 && tap.window() == window && inventory().isActiveAndMatches(KEY_E),
                    "not exactly one native CloseWindow or not restored to E");
            JsonObject close = new JsonObject();
            close.addProperty("packets", tap.count());
            close.addProperty("packet_window", tap.window());
            close.addProperty("server_tab", tab);
            close.addProperty("client_closed", closed());
            close.addProperty("restored", inventory().getKeyCode());
            trace.add("close", close);
            return true;
        }
        need(mc.currentScreen == screen && mc.player.openContainer == menu && tap.count() == 0
                && inventory().getKeyModifier() == KeyModifier.NONE && inventory().isActiveAndMatches(KEY_E),
                "controller changed unexpectedly with the default binding");
        if (usedRender == renders || menu.view().couriers.isEmpty()) return false;
        boolean manual = index < 16 || index >= 20;
        int tab = index < 4 ? ContainerColonyController.OVERVIEW : COURIERS;
        if (menu.view().couriers.get(0).manual != manual || read(screen, "shown") != menu.view()) return false;
        int observedTab = sampleTab(manual);
        if (observedTab != tab) return false;
        Step step = COLONY[index];
        JsonObject before = colonyState();
        boolean rebind = index == COLONY.length - 1;
        JsonObject row;
        try {
            if (rebind) {
                bind(KEY_DOWN);
                need(inventory().isActiveAndMatches(KEY_DOWN), "native Inventory binding is not active on Down");
            }
            row = dispatch(step, before, -1, -1, tick, colonyRows);
            row.addProperty("binding", inventory().getKeyCode());
            row.addProperty("server_tab", observedTab);
        } finally {
            if (rebind) bind(KEY_E);
        }
        need(before.get("focus").getAsInt() == (index == 0 ? NO_FOCUS : COLONY[index - 1].focus)
                && before.get("tab").getAsInt() == tab && before.get("manual").getAsBoolean() == manual
                && row.getAsJsonObject("after").get("tab").getAsInt() == (index < 3 ? 0 : COURIERS)
                && row.getAsJsonObject("after").get("manual").getAsBoolean() == manual
                && (rebind ? closed() : mc.currentScreen == screen && tap.count() == 0), "wrong controller path: " + row);
        ++index;
        return false;
    }

    private int sampleTab(boolean manual) throws Exception {
        if (serverSample == null) serverSample = server.callFromMainThread(() -> R90FocusProbe.serverTab(window, manual));
        if (!serverSample.isDone()) return -3;
        int value = serverSample.get();
        serverSample = null;
        return value;
    }

    private KeyBinding inventory() { return mc.gameSettings.keyBindInventory; }
    private void bind(int key) {
        inventory().setKeyModifierAndCode(KeyModifier.NONE, key);
        KeyBinding.resetKeyBindingArrayAndHash();
    }
    private boolean closed() { return mc.currentScreen == null && mc.player.openContainer == mc.player.inventoryContainer; }

    private JsonObject dispatch(Step step, JsonObject before, int x, int y, int tick, JsonArray rows) throws Exception {
        JsonObject row = new JsonObject();
        row.addProperty("action", step.name);
        row.addProperty("render_before", renders);
        row.addProperty("tick", tick);
        row.addProperty("world_tick", mc.world.getTotalWorldTime());
        row.add("before", before);
        rows.add(row); // Preserve the attempted action even if stock dispatch throws.
        JsonArray event = new JsonArray();
        row.add("event", event);
        if (x >= 0) {
            event.add("mouse"); event.add(x); event.add(y); event.add(step.input);
            NativeGuiInput.pointer(mc, screen, x, y, step.input);
        } else {
            event.add("key"); event.add(Math.abs(step.input)); event.add(step.input < 0);
            NativeGuiInput.key(mc, screen, Math.abs(step.input), step.input < 0);
        }
        JsonObject after = state();
        row.add("after", after);
        need(after.get("focus").getAsInt() == step.focus, "wrong native focus: " + row);
        usedRender = renders;
        if (step.frame) pending = row;
        return row;
    }

    void draw(GuiScreen gui, int mouseX, int mouseY, Path evidence) throws Exception {
        if (gui != screen || mc.currentScreen != screen) return;
        checkDimensions(gui);
        ++renders;
        if (pending == null) return;
        need(mouseX >= 0 && mouseX < 4 && mouseY >= 0 && mouseY < 4, "pointer not parked for the focus frame");
        need(pending.getAsJsonObject("after").equals(state()), "state changed before its real DrawScreenEvent.Post");
        BufferedImage image = ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        need(image.getWidth() == frameWidth && image.getHeight() == frameHeight, "wrong frame dimensions");
        String filename = pending.get("action").getAsString() + ".png";
        Path png = Files.createFile(evidence.resolve(filename));
        try (FileImageOutputStream output = new FileImageOutputStream(png.toFile())) {
            need(ImageIO.write(image, "PNG", output), "missing PNG writer");
        }
        JsonObject frame = new JsonObject();
        frame.addProperty("file", filename);
        frame.addProperty("sha256", R90FocusProbe.digest(png));
        frame.addProperty("render", renders);
        JsonArray cursor = new JsonArray();
        cursor.add(mouseX); cursor.add(mouseY);
        frame.add("cursor", cursor);
        pending.add("frame", frame);
        pending = null;
    }

    private void checkDimensions(GuiScreen gui) {
        need(gui.width * 2 == frameWidth && gui.height * 2 == frameHeight && mc.displayWidth == frameWidth
                && mc.displayHeight == frameHeight, "wrong scale or resized window during witness");
    }

    private JsonObject state() throws Exception { return inBook ? bookState() : colonyState(); }

    private JsonObject bookState() throws Exception {
        JsonObject state = new JsonObject();
        GuiTextField search = (GuiTextField) read(screen, "search");
        Object page = read(screen, "page");
        GuiButton b = rowButton();
        state.addProperty("focus", search.isFocused() ? -2 : integer(screen, "sidebarFocus"));
        state.addProperty("bee", page == null ? "" : read(page, "id").toString());
        state.addProperty("category", name(read(screen, "category")));
        state.addProperty("section", name(read(screen, "section")));
        state.addProperty("sort", name(read(screen, "sort")));
        state.addProperty("query", search.getText());
        state.addProperty("sort_open", (Boolean) read(screen, "sortOpen"));
        state.addProperty("entity", read(screen, "preview") != null);
        state.addProperty("row_visible", b != null && b.visible && b.enabled);
        state.addProperty("sidebar", integer(read(screen, "resultList"), "offset"));
        state.addProperty("detail", integer(read(screen, "detailViewport"), "offset"));
        return state;
    }

    private JsonObject colonyState() throws Exception {
        List<CourierSnapshot> couriers = menu.view().couriers;
        need(couriers.size() == 1 && couriers.get(0).id.equals(courier) && couriers.get(0).route == null
                && couriers.get(0).preferred == null && couriers.get(0).location == CourierSnapshot.Location.STORED
                && courier.equals(read(screen, "selectedCourier")) && read(screen, "openPicker") == null,
                "client roster, selection, or popup changed");
        JsonObject state = new JsonObject();
        state.addProperty("focus", integer(screen, "focus"));
        state.addProperty("tab", menu.tab());
        state.addProperty("manual", couriers.get(0).manual);
        state.addProperty("courier", couriers.get(0).id.toString());
        state.addProperty("location", couriers.get(0).location.name());
        state.addProperty("picker", "none");
        state.addProperty("window", menu.windowId);
        state.addProperty("detail", integer(read(screen, "couriers"), "scroll"));
        return state;
    }

    private GuiButton rowButton() throws Exception {
        for (Object o : (List<?>) read(screen, "field_146292_n")) {
            GuiButton b = (GuiButton) o;
            if (b.id == BEE_ROW) return b;
        }
        return null;
    }
    private static String name(Object value) { return ((Enum<?>) value).name(); }
    private static Object read(Object object, String name) throws Exception {
        return NativeGuiInput.field(object.getClass(), name).get(object);
    }
    private static int integer(Object object, String name) throws Exception {
        return NativeGuiInput.field(object.getClass(), name).getInt(object);
    }
    private static Step step(String n, int in, int focus) { return new Step(n, in, focus, false); }
    private static Step frame(String n, int in, int focus) { return new Step(n, in, focus, true); }
    private static final class Step {
        final String name;
        final int input, focus; // negative key = Shift; -960 is eight outward wheel detents
        final boolean frame;
        Step(String name, int input, int focus, boolean frame) {
            this.name = name;
            this.input = input;
            this.focus = focus;
            this.frame = frame;
        }
    }
}
