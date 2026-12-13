package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.registries.IForgeRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class BeepediaBeeRowInputTest {
    private static final int LEFT = 0, RIGHT = 1, MIDDLE = 2;
    private static final int FIRST_ROW = 100, SORT = 1, SORT_TIME = 22;
    private static final int BEES = 10, HONEY = 11, TRAITS = 12;
    private static final int PREVIEW = 2, JEI = 3, OVERVIEW = 30;
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees", "rainbow");
    private static final ResourceLocation HUNGER = new ResourceLocation("resourcefulbees", "zombie");
    private static final Field CLIENT = field(Minecraft.class, "instance", "field_71432_P");
    private static final Field LOCALE = field(I18n.class, "i18nLocale", "field_135054_a");
    private static final Field MODS = field(Loader.class, "namedMods");
    private static final Field DEFAULTS = field(ResourcefulBees.class, "bundledDefaults");
    private static final Field CLIENT_TRAITS = field(BeeTraitRuntime.class, "clientData");
    private static final Field SPECIES = field(BeeContent.class, "SPECIES");
    private static final Field WIDGETS = field(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Field PAGE = field(GuiBeepedia.class, "page");
    private static final Field VIEW = field(GuiBeepedia.class, "resultList");
    private static final Field SORT_OPEN = field(GuiBeepedia.class, "sortOpen");
    private static final Field SIDEBAR_FOCUS = field(GuiBeepedia.class, "sidebarFocus");
    private static final Method KEY = input("keyTyped", "func_73869_a", char.class, int.class);
    private static final Method PRESS = input("mouseClicked", "func_73864_a");
    private static final Method RELEASE = input("mouseReleased", "func_146286_b");
    private static final Unsafe UNSAFE = unsafe();
    private static final Map<ResourceLocation, BeeDefinition> FIXTURE = new LinkedHashMap<>();

    private static BundledDefaults defaults;

    private Object previousClient, previousLocale, previousDefaults, previousMods, previousTraits;
    private Map<ResourceLocation, BeeDefinition> previousSpecies;
    private Minecraft client;
    private GuiBeepedia book;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        defaults = BundledDefaults.load();
        List<ResourceLocation> ids = new ArrayList<>(defaults.ids(BundledDefaults.Kind.BEE));
        ids.sort(Comparator.comparing(ResourceLocation::toString));
        assertTrue("need enough bundled bees for an overflowing sidebar", ids.size() >= 13);
        for (ResourceLocation id : ids.subList(0, 13)) FIXTURE.put(id, BeeDefinition.load(defaults, id));
    }

    @Before public void setup() throws Exception {
        previousClient = CLIENT.get(null);
        previousLocale = LOCALE.get(null);
        previousDefaults = DEFAULTS.get(null);
        previousMods = MODS.get(Loader.instance());
        previousTraits = CLIENT_TRAITS.get(null);
        BeeTraitRuntime.clearClient();
        LOCALE.set(null, new Locale());
        DEFAULTS.set(null, defaults);
        MODS.set(Loader.instance(), Collections.emptyMap()); // Run the sidebar without optional JEI.
        Map<ResourceLocation, BeeDefinition> species = species();
        previousSpecies = new LinkedHashMap<>(species);
        species.clear();
        species.putAll(FIXTURE);
        // No loader run, display, audio device, preview world, connection or Minecraft constructor.
        client = allocate(Minecraft.class);
        CLIENT.set(null, client); // GuiTextField.setFocused consults the client singleton.
        client.fontRenderer = allocate(WidthOnlyFont.class);
        client.fontRenderer.FONT_HEIGHT = 9;
        field(Minecraft.class, "mcSoundHandler", "field_147127_av").set(client, allocate(SilentSound.class));
        EntityPlayerSP player = allocate(EntityPlayerSP.class);
        WorldClient world = allocate(WorldClient.class);
        field(World.class, "isRemote", "field_72995_K").setBoolean(world, true);
        player.world = world; // Only the discovery snapshot's remote-side guard uses it.
        client.player = player;
    }

    @After public void restore() throws Exception {
        if (book != null) book.onGuiClosed();
        if (previousSpecies != null) {
            Map<ResourceLocation, BeeDefinition> species = species();
            species.clear();
            species.putAll(previousSpecies);
        }
        MODS.set(Loader.instance(), previousMods);
        CLIENT_TRAITS.set(null, previousTraits);
        DEFAULTS.set(null, previousDefaults);
        LOCALE.set(null, previousLocale);
        CLIENT.set(null, previousClient);
    }

    @Test public void rightAndMiddleClickSelectDiscoveredRowsInAnOrdinaryBook() throws Exception {
        open(12);
        ResourceLocation first = focusFirstRow();
        GuiButton b = row(1);
        BeepediaCatalog.Entry expected = entry(1);
        click(b, RIGHT);
        assertEquals("fully visible right click", expected.id, selected());
        assertEquals("focus follows selection", b.id, SIDEBAR_FOCUS.getInt(book));
        click(row(0), MIDDLE);
        assertEquals("the same stock row has a default middle-click callback", first, selected());
    }

    @Test public void typedBeeQueriesDoNotRevealLockedBeesAndCanOpenNewlyDiscoveredMatches() throws Exception {
        loadCatalogLabels("zh_cn");
        open(0);
        assertFalse("unfiltered book lists anonymous bees", row(0).enabled);
        search("  ReSoUrCeFuLbEeS:COAL_BEE  ");
        assertTrue("search cannot disclose a locked ID", results().isEmpty());

        NBTTagCompound found = new NBTTagCompound();
        found.setLong(COAL.toString(), 1_700_000_001L);
        BeepediaDiscovery.applySnapshot(client.player, found);
        book.updateScreen();
        assertOnlyResult(COAL);
        click(row(0), MIDDLE);
        assertEquals(COAL, selected());
        search("煤炭蜜蜂");
        assertOnlyResult(COAL);
        assertEquals("filtering never resets the selected entry", COAL, selected());
    }

    @Test public void localizedHoneyAndTraitQueryResultsOpenWithDefaultMouseCallbacks() throws Exception {
        loadCatalogLabels("zh_cn");
        List<HoneyContent.Variant> variants = honeyVariants();
        List<HoneyContent.Variant> saved = new ArrayList<>(variants);
        try {
            loadStockHoneyBottles();
            open(12);
            ResourceLocation originalBee = focusFirstRow();
            click(widget(HONEY), LEFT);
            search("  彩虹  ");
            assertOnlyResult(RAINBOW);
            click(row(0), RIGHT);
            assertEquals("right-click opens the matching stock honey page", RAINBOW, selected());
            assertNotNull(field(GuiBeepedia.class, "honeyOverview").get(book));

            click(widget(TRAITS), LEFT);
            book.updateScreen();
            assertEquals("category changes keep the typed query", "  彩虹  ", searchField().getText());
            assertTrue(results().isEmpty());
            assertEquals("category changes keep the current detail", RAINBOW, selected());
            search("  饥饿  ");
            assertOnlyResult(HUNGER);
            click(row(0), MIDDLE);
            assertEquals("middle-click opens the matching stock trait page", HUNGER, selected());
            assertNotNull(field(GuiBeepedia.class, "traitOverview").get(book));

            click(widget(BEES), LEFT);
            book.updateScreen();
            assertTrue(results().isEmpty());
            assertEquals(HUNGER, selected());
            search(originalBee.toString());
            assertOnlyResult(originalBee);
            click(row(0), LEFT);
            assertEquals(originalBee, selected());
        } finally {
            variants.clear();
            variants.addAll(saved);
        }
    }

    @Test public void beeHeaderQueriesTheCurrentSpeciesOnEachMouseButton() throws Exception {
        List<ResourceLocation> queries = new ArrayList<>();
        open(2, 384, queries::add);
        ResourceLocation first = focusFirstRow();
        book.updateScreen();
        clickHeader(LEFT);
        clickHeader(RIGHT);
        clickHeader(MIDDLE);
        assertEquals(Arrays.asList(first, first, first), queries);

        ResourceLocation second = entry(1).id;
        click(row(1), LEFT);
        book.updateScreen();
        clickHeader(MIDDLE);
        assertEquals(Arrays.asList(first, first, first, second), queries);
    }

    @Test public void keyboardCanQueryTheBeeFromTheHeaderWithoutSelectingAnotherTab() throws Exception {
        List<ResourceLocation> queries = new ArrayList<>();
        open(1, 384, queries::add);
        ResourceLocation selected = focusFirstRow();
        pressKey('\0', Keyboard.KEY_TAB);
        assertEquals(PREVIEW, SIDEBAR_FOCUS.getInt(book));
        pressKey('\0', Keyboard.KEY_RETURN);
        assertTrue("the preview is not the JEI action", queries.isEmpty());
        pressKey('\0', Keyboard.KEY_TAB);
        assertEquals(JEI, SIDEBAR_FOCUS.getInt(book));
        pressKey('\0', Keyboard.KEY_RETURN);
        pressKey(' ', Keyboard.KEY_SPACE);
        pressKey('\0', Keyboard.KEY_NUMPADENTER);
        assertEquals(Arrays.asList(selected, selected, selected), queries);
        pressKey('\0', Keyboard.KEY_TAB);
        assertEquals(OVERVIEW, SIDEBAR_FOCUS.getInt(book));
        assertEquals(BeepediaCatalog.Section.OVERVIEW, field(GuiBeepedia.class, "section").get(book));

        pressKey('\0', Keyboard.KEY_UP);
        assertEquals(PREVIEW, SIDEBAR_FOCUS.getInt(book));
        pressKey('\0', Keyboard.KEY_RIGHT);
        assertEquals(JEI, SIDEBAR_FOCUS.getInt(book));
        pressKey('\0', Keyboard.KEY_LEFT);
        assertEquals(PREVIEW, SIDEBAR_FOCUS.getInt(book));
    }

    @Test public void clippedAndLockedBeeHeadersCannotReceiveMouseOrStaleKeyActions() throws Exception {
        List<ResourceLocation> queries = new ArrayList<>();
        open(1, 170, queries::add);
        focusFirstRow();
        book.updateScreen();
        BeepediaScrollViewport detail = (BeepediaScrollViewport) field(GuiBeepedia.class, "detailViewport").get(book);
        Method scroll = input("scrollAt", "scrollAt", int.class, int.class, double.class);
        scroll.invoke(book, detail.left + 3, detail.top + 5, -4D);
        GuiButton clipped = widget(JEI);
        assertTrue("the header has scrolled outside the viewport", clipped.y + clipped.height <= detail.top);
        for (int button : new int[]{LEFT, RIGHT, MIDDLE}) click(clipped.x + 6, clipped.y + 6, button);
        assertTrue(queries.isEmpty());

        pressKey('\0', Keyboard.KEY_TAB);
        pressKey('\0', Keyboard.KEY_TAB);
        assertEquals(JEI, SIDEBAR_FOCUS.getInt(book));
        assertTrue("keyboard traversal reveals the header", widget(JEI).y >= detail.top);
        BeepediaDiscovery.applySnapshot(client.player, new NBTTagCompound());
        pressKey('\0', Keyboard.KEY_RETURN);
        assertTrue("revoking discovery removes the pending JEI action", queries.isEmpty());
        assertTrue(widgets().stream().noneMatch(button -> button.id == JEI));
    }

    @Test public void anonymousRowDoesNotOpenOnAnyMouseButton() throws Exception {
        open(2);
        ResourceLocation a = focusFirstRow();
        GuiButton hidden = row(2);
        assertFalse(hidden.enabled);
        assertTrue(view().contains(cx(hidden), cy(hidden)));
        assertNotEquals(a, entry(2).id);
        click(hidden, RIGHT);
        assertEquals("right click disclosed a bee", a, selected());
        click(hidden, LEFT);
        assertEquals("left click disclosed a bee", a, selected());
        click(hidden, MIDDLE);
        assertEquals("middle click disclosed a bee", a, selected());
    }

    @Test public void rightClickDoesNotExtendTheHitboxBeyondTheViewport() throws Exception {
        open(12);
        ResourceLocation a = focusFirstRow();
        BeepediaSidebarLayout list = view();
        GuiButton half = row(list.height / BeepediaSidebarLayout.ROW_HEIGHT);
        int edge = list.bottom(), x = cx(half);
        ResourceLocation b = entry(half.id - FIRST_ROW).id;
        assertTrue(half.enabled && half.y < edge && edge + 1 < half.y + BeepediaSidebarLayout.ROW_HEIGHT);
        assertFalse(list.contains(x, edge + 1));
        assertTrue(list.contains(x, edge - 1));
        click(x, edge + 1, RIGHT);
        assertEquals("clipped right click", a, selected());
        click(x, edge + 1, LEFT);
        assertEquals("clipped left click", a, selected());
        click(x, edge + 1, MIDDLE);
        assertEquals("clipped middle click", a, selected());
        click(x, edge - 1, RIGHT);
        assertEquals("partially visible row's visible strip", b, selected());
        assertTrue("focus reveals the rest of the row", list.offset() > 0);
    }

    @Test public void sortPopupConsumesTheClickBeforeTheUnderlyingBeeRow() throws Exception {
        open(12);
        ResourceLocation a = focusFirstRow();
        GuiButton below = row(7);
        ResourceLocation target = entry(7).id;
        int x = cx(below), y = cy(below);
        click(widget(SORT), LEFT);
        assertTrue(SORT_OPEN.getBoolean(book));
        ((GuiScreen) book).updateScreen(); // Materialize the option widgets before checking their bounds.
        for (int id = 20; id < 23; id++) {
            assertTrue("dismiss point is past the actual menu option rows", y >= widget(id).y + 20);
        }
        click(x, y, LEFT);
        assertFalse("outside left click must dismiss", SORT_OPEN.getBoolean(book));
        assertEquals("left dismissal is still modal", a, selected());
        click(widget(SORT), LEFT);
        assertTrue(SORT_OPEN.getBoolean(book));
        click(x, y, RIGHT);
        assertFalse("outside right click must dismiss", SORT_OPEN.getBoolean(book));
        assertEquals("dismissal must not fall through", a, selected());
        click(widget(SORT), LEFT);
        click(x, y, MIDDLE);
        assertFalse("outside middle click must dismiss", SORT_OPEN.getBoolean(book));
        assertEquals("outside middle click must not select the underlying row", a, selected());
        click(x, y, RIGHT);
        assertEquals("unobstructed right click at the same coordinate", target, selected());
    }

    @Test public void rightClickOpensTheSortMenu() throws Exception {
        assertSortOpener(RIGHT);
    }

    @Test public void middleClickOpensTheSortMenu() throws Exception {
        assertSortOpener(MIDDLE);
    }

    @Test public void leftClickSortOptionStillAppliesAndCloses() throws Exception {
        assertSortOption(LEFT);
    }

    @Test public void rightClickSortOptionAppliesAndCloses() throws Exception {
        assertSortOption(RIGHT);
    }

    @Test public void middleClickSortOptionAppliesAndCloses() throws Exception {
        assertSortOption(MIDDLE);
    }

    @Test public void keyboardSortConfirmationAppliesWithoutDismissingTheMenu() throws Exception {
        open(12);
        ResourceLocation selected = focusFirstRow();
        ResourceLocation newest = entry(11).id;
        click(widget(SORT), LEFT);
        Method key = input("keyTyped", "func_73869_a", char.class, int.class);
        for (int i = 0; i < 3; ++i) key.invoke(book, '\0', Keyboard.KEY_DOWN);
        key.invoke(book, '\r', Keyboard.KEY_RETURN);
        book.updateScreen();
        assertTrue("keyboard confirmation must not dismiss the popup", SORT_OPEN.getBoolean(book));
        assertEquals(newest, entry(0).id);
        key.invoke(book, '\0', Keyboard.KEY_ESCAPE);
        assertFalse(SORT_OPEN.getBoolean(book));
        assertEquals(selected, selected());
    }

    private void assertSortOpener(int button) throws Exception {
        open(12);
        ResourceLocation selected = focusFirstRow();
        click(widget(SORT), button);
        assertTrue("mouse button " + button + " must open the sort popup", SORT_OPEN.getBoolean(book));
        book.updateScreen();
        assertTrue(widget(SORT_TIME).enabled);
        assertEquals("opening the popup must not apply a sort", selected, entry(0).id);
        assertEquals(selected, selected());
    }

    private void assertSortOption(int button) throws Exception {
        open(12);
        ResourceLocation selected = focusFirstRow();
        ResourceLocation newest = entry(11).id;
        click(widget(SORT), LEFT); // Exercise the option independently of support on the opener.
        assertTrue(SORT_OPEN.getBoolean(book));
        book.updateScreen();
        GuiButton time = widget(SORT_TIME);
        assertTrue("fixture places the option over the result viewport", view().contains(cx(time), cy(time)));
        click(time, button);
        book.updateScreen();
        assertFalse("mouse activation must close the popup", SORT_OPEN.getBoolean(book));
        assertEquals("the popup must not activate the underlying bee row", selected, selected());
        assertEquals("mouse button " + button + " must apply Discovery Time before closing", newest, entry(0).id);
    }

    @Test public void unrelatedDiscoveryDoesNotCancelTheOpenOverviewScrollbarDrag() throws Exception {
        open(2, 180);
        ResourceLocation selected = focusFirstRow();
        BeepediaScrollViewport details = (BeepediaScrollViewport) field(GuiBeepedia.class, "detailViewport").get(book);
        Field overview = field(GuiBeepedia.class, "beeOverview");
        Object originalOverview = overview.get(book);
        assertNotNull(originalOverview);
        assertTrue(details.hasScrollbar());
        int x = details.trackLeft() + 1, y = details.trackTop() + 3;
        PRESS.invoke(book, x, y, LEFT);
        Method drag = input("mouseClickMove", "func_146273_a", int.class, int.class, int.class, long.class);
        drag.invoke(book, x, y + 3, LEFT, 1L);
        int offset = details.offset();
        assertTrue(offset > 0);

        NBTTagCompound updated = BeepediaDiscovery.get(client.player).write();
        ResourceLocation unrelated = FIXTURE.keySet().stream().skip(2).findFirst().get();
        updated.setLong(unrelated.toString(), 1_700_000_010L);
        BeepediaDiscovery.applySnapshot(client.player, updated);
        book.updateScreen();
        assertEquals(selected, selected());
        assertSame("an unrelated discovered bee must not replace the right pane", originalOverview, overview.get(book));
        assertEquals(offset, details.offset());
        drag.invoke(book, x, y + 6, LEFT, 2L);
        assertTrue("the same held drag must still scroll", details.offset() > offset);
        RELEASE.invoke(book, x, y + 6, LEFT);
    }

    @Test public void selectedDiscoveryChangesStillRefreshAndLockTheOverview() throws Exception {
        open(2);
        ResourceLocation selected = focusFirstRow();
        Field overview = field(GuiBeepedia.class, "beeOverview");
        Object originalOverview = overview.get(book);
        NBTTagCompound updated = BeepediaDiscovery.get(client.player).write();
        updated.setLong(selected.toString(), updated.getLong(selected.toString()) + 86400L);
        BeepediaDiscovery.applySnapshot(client.player, updated);
        book.updateScreen();
        Object updatedOverview = overview.get(book);
        assertNotNull(updatedOverview);
        assertNotSame(originalOverview, updatedOverview);
        assertEquals(selected, selected());

        updated.removeTag(selected.toString());
        BeepediaDiscovery.applySnapshot(client.player, updated);
        book.updateScreen();
        assertNull(overview.get(book));
        assertEquals(selected, selected());
        assertTrue(widgets().stream().noneMatch(widget -> widget.id >= 30 && widget.id < 34));

        updated.setLong(selected.toString(), 1_700_000_100L);
        BeepediaDiscovery.applySnapshot(client.player, updated);
        book.updateScreen();
        assertNotNull(overview.get(book));
        assertEquals(selected, selected());
        assertTrue(widget(30).enabled);
    }

    private void open(int found) { open(found, 384); }

    private void open(int found, int height) { open(found, height, null); }

    private void open(int found, int height, @Nullable Consumer<ResourceLocation> beeUsage) {
        NBTTagCompound discovery = new NBTTagCompound();
        int index = 0;
        for (ResourceLocation id : FIXTURE.keySet()) if (index++ < found) discovery.setLong(id.toString(), 1_700_000_000L + index);
        BeepediaDiscovery.applySnapshot(client.player, discovery);
        book = beeUsage == null ? new GuiBeepedia(false) : new GuiBeepedia(false, beeUsage);
        client.currentScreen = book;
        ((GuiScreen) book).setWorldAndResolution(client, 512, height);
    }

    private ResourceLocation focusFirstRow() throws Exception {
        ResourceLocation expected = entry(0).id;
        assertTrue(row(0).enabled);
        click(row(0), LEFT);
        assertEquals("stock left-click control", expected, selected());
        return expected;
    }

    @Nullable private ResourceLocation selected() throws Exception {
        BeepediaCatalog.Entry selected = (BeepediaCatalog.Entry) PAGE.get(book);
        return selected == null ? null : selected.id;
    }
    private BeepediaSidebarLayout view() throws Exception { return (BeepediaSidebarLayout) VIEW.get(book); }
    private BeepediaCatalog.Entry entry(int index) throws Exception { return results().get(index); }
    @SuppressWarnings("unchecked") private List<BeepediaCatalog.Entry> results() throws Exception {
        return (List<BeepediaCatalog.Entry>) field(GuiBeepedia.class, "results").get(book);
    }
    private void assertOnlyResult(ResourceLocation expected) throws Exception {
        assertEquals("only one matching entry", 1, results().size());
        assertEquals(expected, entry(0).id);
        assertTrue(row(0).enabled);
    }
    private GuiTextField searchField() throws Exception {
        return (GuiTextField) field(GuiBeepedia.class, "search").get(book);
    }
    private void search(String text) throws Exception {
        GuiTextField input = searchField();
        click(input.x + 1, input.y + 1, LEFT);
        assertTrue(input.isFocused());
        pressKey('\0', Keyboard.KEY_END);
        for (int remaining = input.getText().length(); remaining > 0; remaining--) pressKey('\0', Keyboard.KEY_BACK);
        for (char ch : text.toCharArray()) pressKey(ch, Keyboard.KEY_NONE);
        assertEquals(text, input.getText());
    }
    private void pressKey(char ch, int key) throws Exception {
        // GuiTextField reads LWJGL modifier state even with no modifier pressed.
        Field created = field(Keyboard.class, "created");
        boolean oldCreated = created.getBoolean(null);
        try {
            created.setBoolean(null, true);
            KEY.invoke(book, ch, key);
        } catch (InvocationTargetException e) {
            throw new AssertionError("production key path threw", e.getCause());
        } finally {
            created.setBoolean(null, oldCreated);
        }
    }
    @SuppressWarnings("unchecked") private static void loadCatalogLabels(String lang) throws Exception {
        Properties properties = new Properties();
        try (InputStream stream = BeepediaBeeRowInputTest.class.getResourceAsStream("/assets/resourcefulbees/lang/" + lang + ".lang")) {
            assertNotNull("packaged catalog names", stream);
            properties.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        Map<String, String> translations = (Map<String, String>) field(Locale.class, "properties", "field_135032_a").get(LOCALE.get(null));
        for (String key : properties.stringPropertyNames()) {
            if (key.startsWith("bee_type.") || key.startsWith("honey_type.") || key.startsWith("trait_type.")) {
                translations.put(key, properties.getProperty(key));
            }
        }
    }
    @SuppressWarnings("unchecked") private static List<HoneyContent.Variant> honeyVariants() throws Exception {
        return (List<HoneyContent.Variant>) field(HoneyContent.class, "VARIANTS").get(null);
    }
    @SuppressWarnings("unchecked") private static void loadStockHoneyBottles() {
        HoneyContent.load(defaults);
        IForgeRegistry<Item> registry = (IForgeRegistry<Item>) Proxy.newProxyInstance(IForgeRegistry.class.getClassLoader(),
                new Class<?>[]{IForgeRegistry.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getRegistrySuperType": return Item.class;
                        case "containsKey": return false;
                        case "register": return null;
                        default: throw new AssertionError(method);
                    }
                });
        // Build the real default bottle (and leave the shared Forge registry untouched).
        HoneyContent.registerItems(new RegistryEvent.Register<>(new ResourceLocation("minecraft", "items"), registry));
    }
    @SuppressWarnings("unchecked") private List<GuiButton> widgets() throws Exception { return (List<GuiButton>) WIDGETS.get(book); }
    @SuppressWarnings("unchecked") private static Map<ResourceLocation, BeeDefinition> species() throws Exception {
        return (Map<ResourceLocation, BeeDefinition>) SPECIES.get(null);
    }
    private GuiButton row(int index) throws Exception { return widget(FIRST_ROW + index); }
    private GuiButton widget(int id) throws Exception {
        for (GuiButton widget : widgets()) if (widget.id == id) return widget;
        throw new AssertionError("Missing real widget " + id);
    }
    private static int cx(GuiButton widget) { return widget.x + 24; }
    private static int cy(GuiButton widget) { return widget.y + 9; }
    private void click(GuiButton widget, int button) throws Exception { click(cx(widget), cy(widget), button); }
    private void clickHeader(int button) throws Exception {
        GuiButton header = widget(JEI);
        click(header.x + 6, header.y + 6, button);
    }
    private void click(int x, int y, int button) throws Exception {
        try {
            PRESS.invoke(book, x, y, button);
            RELEASE.invoke(book, x, y, button);
        } catch (InvocationTargetException e) {
            throw new AssertionError("production mouse path threw", e.getCause());
        }
    }

    // The exact same test is run against the archived SRG jar and the mapped JUnit build.
    private static Method input(String mapped, String srg) {
        return input(mapped, srg, int.class, int.class, int.class);
    }

    private static Method input(String mapped, String srg, Class<?>... params) {
        for (String name : new String[]{mapped, srg}) try {
            Method method = GuiBeepedia.class.getDeclaredMethod(name, params);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException ignored) { }
        throw new AssertionError(mapped);
    }
    private static Field field(Class<?> owner, String... names) {
        for (String name : names) try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ignored) { }
        throw new AssertionError(owner + ": " + String.join("/", names));
    }
    private static <T> T allocate(Class<T> type) throws InstantiationException { return type.cast(UNSAFE.allocateInstance(type)); }
    private static Unsafe unsafe() {
        try { return (Unsafe) field(Unsafe.class, "theUnsafe").get(null); }
        catch (IllegalAccessException e) { throw new AssertionError(e); }
    }
    private static final class WidthOnlyFont extends FontRenderer {
        private WidthOnlyFont() { super(null, null, null, false); }
        @Override public int getStringWidth(String text) { return text == null ? 0 : text.length() * 6; }
        @Override public int getCharWidth(char ch) { return 6; }
    }
    private static final class SilentSound extends SoundHandler {
        private SilentSound() { super(null, null); }
        @Override public void playSound(ISound sound) { }
    }
}
