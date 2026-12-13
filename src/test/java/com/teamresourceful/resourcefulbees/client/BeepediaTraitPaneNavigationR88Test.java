package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Category;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Entry;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Section;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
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
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Loader;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Real GuiBeepedia input paths over a detached client. No writes to UI focus, selection or scroll state. */
public class BeepediaTraitPaneNavigationR88Test {
    private static final int BEES = 10, SORT = 1, PREVIEW = 2, OVERVIEW = 30, TRAITS = 33, FIRST_ROW = 100, FIRST_CARD = -4;
    private static final int CARDS = 7, KNOWN = 18;
    private static final ResourceLocation BEE = id("r88_a_traits_bee"), EMPTY = id("r88_b_empty_bee");
    private static final Field CLIENT = field(Minecraft.class, "instance", "field_71432_P");
    private static final Field LANGUAGE = field(I18n.class, "i18nLocale", "field_135054_a");
    private static final Field DEFAULTS = field(ResourcefulBees.class, "bundledDefaults");
    private static final Field MODS = field(Loader.class, "namedMods");
    private static final Field CLIENT_TRAITS = field(BeeTraitRuntime.class, "clientData");
    private static final Field SPECIES = field(BeeContent.class, "SPECIES");
    private static final Field BUTTONS = field(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Unsafe UNSAFE = unsafe();
    private static final Map<ResourceLocation, BeeDefinition> FIXTURE = new LinkedHashMap<>();
    private static BundledDefaults defaults;
    private Object oldClient, oldLanguage, oldDefaults, oldMods, oldTraits;
    private Map<ResourceLocation, BeeDefinition> oldSpecies;
    private Minecraft client;
    private GuiBeepedia book;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        Map<Kind, Map<ResourceLocation, JsonObject>> definitions = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) definitions.put(kind, new LinkedHashMap<>());
        JsonArray ids = new JsonArray();
        for (int n = 1; n <= CARDS; n++) {
            ResourceLocation id = traitId(n);
            definitions.get(Kind.TRAIT).put(id, new JsonObject());
            ids.add(id.toString());
        }
        JsonObject bee = new JsonObject(), trait = new JsonObject();
        trait.add("traits", ids);
        bee.add("resourcefulbees:trait/v1", trait);
        Map<ResourceLocation, JsonObject> bees = definitions.get(Kind.BEE);
        bees.put(BEE, bee);
        bees.put(EMPTY, new JsonObject());
        for (int n = 0; n < 20; n++) bees.put(id("r88_z_other_" + n), new JsonObject());
        Constructor<BundledDefaults> constructor = BundledDefaults.class.getDeclaredConstructor(Map.class, Map.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        defaults = constructor.newInstance(definitions, Collections.emptyMap(), false, false);
        for (Map.Entry<ResourceLocation, JsonObject> entry : bees.entrySet()) {
            FIXTURE.put(entry.getKey(), BeeDefinition.decode(defaults, entry.getKey(), entry.getValue()));
        }
    }

    @Before public void setUp() throws Exception {
        oldClient = CLIENT.get(null);
        oldLanguage = LANGUAGE.get(null);
        oldDefaults = DEFAULTS.get(null);
        oldMods = MODS.get(Loader.instance());
        oldTraits = CLIENT_TRAITS.get(null);
        oldSpecies = new LinkedHashMap<>(species());
        species().clear();
        species().putAll(FIXTURE);
        LANGUAGE.set(null, new Locale());
        DEFAULTS.set(null, defaults);
        MODS.set(Loader.instance(), Collections.emptyMap());
        BeeTraitRuntime.clearClient();
        client = allocate(Minecraft.class);
        CLIENT.set(null, client);
        client.fontRenderer = allocate(WidthOnlyFont.class);
        client.fontRenderer.FONT_HEIGHT = 9;
        field(Minecraft.class, "mcSoundHandler", "field_147127_av").set(client, allocate(SilentSound.class));
        client.player = allocate(EntityPlayerSP.class);
        WorldClient remote = allocate(WorldClient.class);
        field(World.class, "isRemote", "field_72995_K").setBoolean(remote, true);
        client.player.world = remote; // For applying the snapshot; the client still has no world or window.
    }

    @After public void restore() throws Exception {
        if (book != null) book.onGuiClosed();
        species().clear();
        species().putAll(oldSpecies);
        CLIENT_TRAITS.set(null, oldTraits);
        MODS.set(Loader.instance(), oldMods);
        DEFAULTS.set(null, oldDefaults);
        LANGUAGE.set(null, oldLanguage);
        CLIENT.set(null, oldClient);
    }

    @Test public void emptyTraitsRightFocusesOverviewWithoutSelectingIt() throws Exception {
        openTraits(EMPTY, 512, 384);
        assertEquals(80, wheel("resultList", 8));
        enterResults(EMPTY);
        assertStillTraits(EMPTY, 0, 18);
        press(Keyboard.KEY_RIGHT);
        assertEquals("Empty Traits Right focuses Overview", OVERVIEW, focus());
        assertStillTraits(EMPTY, 0, 18);
        press(Keyboard.KEY_RETURN);
        assertSame(Section.OVERVIEW, state("section"));
        assertNotNull(state("beeOverview"));
        assertEquals(EMPTY, selected());
        assertEquals(18, view("resultList").offset());
    }

    @Test public void wideCardTargetTracksTheCurrentResultEvenWhenAnotherBeeIsSelected() throws Exception {
        openTraits(BEE, 512, 384);
        enterResults(BEE);
        moveResult(6);
        press(Keyboard.KEY_RIGHT);
        assertCard("Wide Right from result 6", 7, 0, 0);
        press(Keyboard.KEY_RETURN);
        press(Keyboard.KEY_SPACE);
        assertCard("Confirm keys do not activate cards", 7, 0, 0);
        press(Keyboard.KEY_LEFT);
        assertEquals(FIRST_ROW + 6, focus());
        moveResult(17);
        press(Keyboard.KEY_RIGHT);
        assertCard("Below the grid, Right chooses the nearest card", 7, 0, 136);
        press(Keyboard.KEY_LEFT);
        moveResult(1);
        press(Keyboard.KEY_RIGHT);
        assertCard("Right does not restore the previously focused card", 1, 0, 18);
    }

    @Test public void scrolledSingleColumnUsesLaidOutCoordinatesRatherThanTheFirstOrLastCard() throws Exception {
        openTraits(BEE, 222, 230);
        for (int i = 1; i <= CARDS; i++) press(Keyboard.KEY_DOWN);
        assertCard("Fixture reached the seventh card", 7, 122, 0);
        assertEquals(80, wheel("resultList", 8));
        press(Keyboard.KEY_LEFT);
        assertEquals(FIRST_ROW, focus());
        assertStillTraits(BEE, 122, 0);
        moveResult(1);
        press(Keyboard.KEY_RIGHT);
        assertCard("Scrolled narrow Right from result 1", 5, 122, 0);
        press(Keyboard.KEY_LEFT);
        moveResult(0);
        press(Keyboard.KEY_RIGHT);
        assertCard("Adjacent result lines up with a different card", 4, 122, 0);
    }

    @Test public void rightRevealsTheMatchedClippedTabWithoutMovingResults() throws Exception {
        clipBothPanes(80);
        GuiButton tab = button(OVERVIEW);
        assertTrue(tab.y + tab.height <= view("detailViewport").top);
        press(Keyboard.KEY_RIGHT);
        assertEquals("Clipped sidebar Right can enter the tab strip", OVERVIEW, focus());
        assertStillTraits(BEE, 45, 100);
    }

    @Test public void rightRevealsTheMatchedClippedCardWithoutMovingResults() throws Exception {
        clipBothPanes(120);
        assertNull(buttonOrNull(FIRST_CARD));
        press(Keyboard.KEY_RIGHT);
        assertCard("Clipped sidebar Right can enter a clipped card", 1, 84, 100);
    }

    @Test public void closedSortRightUsesTheSamePositionRule() throws Exception {
        openTraits(BEE, 222, 230);
        enterResults(BEE);
        press(Keyboard.KEY_UP);
        assertEquals(SORT, focus());
        press(Keyboard.KEY_RIGHT);
        assertEquals("Closed sort Right enters the aligned tab strip", OVERVIEW, focus());
        assertStillTraits(BEE, 0, 0);
        press(Keyboard.KEY_DOWN);
        press(Keyboard.KEY_LEFT);
        press(Keyboard.KEY_UP);
        assertEquals(SORT, focus());
        assertEquals(40, wheel("detailViewport", 4));
        press(Keyboard.KEY_RIGHT);
        assertCard("Closed sort Right can line up with a card after scrolling", 1, 40, 0);
    }

    @Test public void rightFromLastCategoryUsesTheKeyboardOriginWhenNoDetailWasLeftByMouse() throws Exception {
        openTraits(BEE, 222, 230);
        enterResults(BEE);
        for (int i = 0; i < 3; i++) tab(true); // Sort, search, last category.
        assertEquals(BEES + 2, focus());
        assertEquals(120, wheel("detailViewport", 12));
        press(Keyboard.KEY_RIGHT);
        assertCard("Right at the last category chooses the aligned detail", 2, 116, 0);
    }

    @Test public void rightRestoresTheLiveCardAfterAPointerMoveIntoTheSidebar() throws Exception {
        openTraits(BEE, 222, 230);
        for (int i = 0; i < 3; i++) press(Keyboard.KEY_DOWN);
        assertCard("Fixture focused card three", 3, 0, 0);
        click(BEES);
        focusLastCategory();
        assertEquals(40, wheel("detailViewport", 4));
        press(Keyboard.KEY_RIGHT);
        assertCard("Right restores the still-current card after a sidebar click", 3, 40, 0);
    }

    @Test public void searchKeepsRightForEditingButThenResultRightReturnsToTheLiveTab() throws Exception {
        openTraits(BEE, 222, 230);
        GuiTextField search = (GuiTextField) state("search");
        clickAt(search.x + 4, search.y + 1);
        assertTrue(search.isFocused());
        assertEquals(80, wheel("detailViewport", 8));
        pressWithShift(Keyboard.KEY_RIGHT, false);
        assertTrue(search.isFocused());
        assertStillTraits(BEE, 80, 0);
        tab(false);
        assertEquals(SORT, focus());
        press(Keyboard.KEY_DOWN);
        assertEquals(FIRST_ROW, focus());
        press(Keyboard.KEY_RIGHT);
        assertEquals("Result Right restores the tab left by a search click", TRAITS, focus());
        assertStillTraits(BEE, 45, 0);
    }

    @Test public void rebuiltDetailCannotRestoreTheCardLeftByAPointerMove() throws Exception {
        openTraits(BEE, 222, 230);
        for (int i = 0; i < 3; i++) press(Keyboard.KEY_DOWN);
        assertCard("Fixture focused card three", 3, 0, 0);
        click(BEES);
        focusLastCategory();
        BeepediaDiscovery.applySnapshot(client.player, new NBTTagCompound());
        book.updateScreen();
        assertNull(buttonOrNull(TRAITS));
        BeepediaDiscovery.applySnapshot(client.player, discovery());
        press(Keyboard.KEY_RIGHT); // Restored detail is rebuilt before the real key handler.
        assertEquals("Rebuilt detail focuses its preview, not the previous card", PREVIEW, focus());
        assertStillTraits(BEE, 0, 0);
    }

    private void focusLastCategory() throws Exception {
        press(Keyboard.KEY_RIGHT);
        press(Keyboard.KEY_RIGHT);
        assertEquals(BEES + 2, focus());
    }

    @Test public void tabWalksBothColumnsInRowMajorOrderAndBack() throws Exception {
        openTraits(BEE, 512, 384);
        for (int n = 1; n <= CARDS; n++) {
            tab(false);
            assertCard("Tab advances through both columns", n, 0, 0);
        }
        tab(false);
        assertEquals(BEES, focus());
        for (int n = CARDS; n >= 1; n--) {
            tab(true);
            assertCard("Shift-Tab reverses the grid", n, 0, 0);
        }
        tab(true);
        assertEquals(TRAITS, focus());
        assertStillTraits(BEE, 0, 0);
    }

    @Test public void tabRevealsCroppedCardsAndTheReenteredTabStripOnly() throws Exception {
        openTraits(BEE, 222, 230);
        assertEquals(120, wheel("detailViewport", 12));
        assertEquals(80, wheel("resultList", 8));
        assertNull(buttonOrNull(FIRST_CARD));
        int[] forward = {84, 84, 84, 84, 84, 90, 122};
        for (int n = 1; n <= CARDS; n++) {
            tab(false);
            assertCard("Tab reveals the next narrow card", n, forward[n - 1], 80);
        }
        press(Keyboard.KEY_RETURN);
        press(Keyboard.KEY_SPACE);
        assertCard("Confirm on a tab-focused card is inert", 7, 122, 80);
        int[] reverse = {84, 116, 122, 122, 122, 122};
        for (int n = CARDS - 1; n >= 1; n--) {
            tab(true);
            assertCard("Shift-Tab reveals the previous narrow card", n, reverse[n - 1], 80);
        }
        tab(true);
        assertEquals(TRAITS, focus());
        assertStillTraits(BEE, 45, 80);
    }

    @Test public void emptyTraitsTabOrderDoesNotGainADeadCardStop() throws Exception {
        openTraits(EMPTY, 512, 384);
        tab(false);
        assertEquals(BEES, focus());
        tab(true);
        assertEquals(TRAITS, focus());
        assertStillTraits(EMPTY, 0, 0);
    }

    @Test public void discoveryRebuildInvalidatesTheOldRowBeforeRightOrConfirm() throws Exception {
        openTraits(BEE, 512, 384);
        enterResults(BEE);
        moveResult(1); // The keyboard highlighted EMPTY, which is about to lose discovery.
        NBTTagCompound discovery = discovery();
        discovery.removeTag(EMPTY.toString());
        BeepediaDiscovery.applySnapshot(client.player, discovery);
        press(Keyboard.KEY_RIGHT); // No intervening tick. The former index is now another enabled button.
        assertTrue(button(FIRST_ROW + 1).enabled);
        List<?> results = (List<?>) state("results");
        assertNotEquals(EMPTY, ((Entry) results.get(1)).id);
        assertEquals(BEES, focus());
        press(Keyboard.KEY_RETURN);
        assertStillTraits(BEE, 0, 0);
    }

    @Test public void rightFocusesThePreviewWhenTheScrolledResultAlignsWithTheHeader() throws Exception {
        openTraits(EMPTY, 512, 384);
        enterResults(EMPTY);
        assertEquals(100, wheel("resultList", 10));
        assertNull(buttonOrNull(FIRST_ROW + 1));
        press(Keyboard.KEY_RIGHT);
        assertEquals(PREVIEW, focus());
        assertStillTraits(EMPTY, 0, 100);
    }

    private void openTraits(ResourceLocation bee, int width, int height) throws Exception {
        BeepediaDiscovery.applySnapshot(client.player, discovery());
        book = new GuiBeepedia(false);
        client.currentScreen = book;
        book.setWorldAndResolution(client, width, height);
        click(FIRST_ROW + (bee.equals(BEE) ? 0 : 1));
        book.updateScreen();
        assertEquals(bee, selected());
        click(TRAITS);
        book.updateScreen();
        assertEquals(TRAITS, focus());
        assertStillTraits(bee, 0, 0);
    }

    private static NBTTagCompound discovery() {
        NBTTagCompound found = new NBTTagCompound();
        FIXTURE.keySet().stream().limit(KNOWN).forEach(id -> found.setLong(id.toString(), 1_700_000_000L));
        return found;
    }

    private void enterResults(ResourceLocation bee) throws Exception {
        press(Keyboard.KEY_DOWN);
        if (bee.equals(BEE)) press(Keyboard.KEY_LEFT);
        assertEquals(FIRST_ROW + (bee.equals(BEE) ? 0 : 1), focus());
    }

    private void moveResult(int index) throws Exception {
        int current = focus() - FIRST_ROW;
        assertTrue("a result must be focused first", current >= 0);
        for (; current < index; current++) press(Keyboard.KEY_DOWN);
        for (; current > index; current--) press(Keyboard.KEY_UP);
        assertEquals(FIRST_ROW + index, focus());
    }

    private void clipBothPanes(int detail) throws Exception {
        openTraits(BEE, 222, 230);
        enterResults(BEE);
        assertEquals(detail, wheel("detailViewport", detail / 10));
        assertEquals(100, wheel("resultList", 10));
        assertNull(buttonOrNull(FIRST_ROW)); // Clipped, but still a live result in the list.
    }

    private void assertCard(String message, int number, int detail, int sidebar) throws Exception {
        assertEquals(message, FIRST_CARD - number + 1, focus());
        GuiButton card = button(focus());
        assertEquals(traitId(number), ((Entry) field(card.getClass(), "trait").get(card)).id);
        assertStillTraits(BEE, detail, sidebar);
    }

    private void assertStillTraits(ResourceLocation bee, int detail, int sidebar) throws Exception {
        assertEquals(bee, selected());
        assertSame(Section.TRAITS, state("section"));
        assertNull(state("selectedTrait"));
        assertEquals(bee.equals(BEE) ? CARDS : 0, ((List<?>) state("traitEntries")).size());
        assertSame(Category.BEES, state("category"));
        assertEquals("", ((GuiTextField) state("search")).getText());
        assertEquals("NAME", state("sort").toString());
        assertEquals("detail scroll", detail, view("detailViewport").offset());
        assertEquals("result scroll", sidebar, view("resultList").offset());
    }

    private int wheel(String name, int detents) throws Exception {
        BeepediaScrollViewport view = view(name);
        Method wheel = GuiBeepedia.class.getDeclaredMethod("scrollAt", int.class, int.class, double.class);
        wheel.setAccessible(true);
        wheel.invoke(book, view.left + 8, view.top + 12, -1D * detents);
        return view.offset();
    }

    private void tab(boolean reverse) throws Exception { pressWithShift(Keyboard.KEY_TAB, reverse); }

    private void pressWithShift(int key, boolean shift) throws Exception {
        // Send the same modifier state as LWJGL without creating its keyboard device.
        Field created = field(Keyboard.class, "created");
        ByteBuffer state = (ByteBuffer) field(Keyboard.class, "keyDownBuffer").get(null);
        boolean wasCreated = created.getBoolean(null);
        byte left = state.get(Keyboard.KEY_LSHIFT), right = state.get(Keyboard.KEY_RSHIFT);
        try {
            created.setBoolean(null, true);
            state.put(Keyboard.KEY_LSHIFT, (byte) (shift ? 1 : 0));
            state.put(Keyboard.KEY_RSHIFT, (byte) 0);
            press(key);
        } finally {
            state.put(Keyboard.KEY_LSHIFT, left);
            state.put(Keyboard.KEY_RSHIFT, right);
            created.setBoolean(null, wasCreated);
        }
    }

    private void press(int key) throws Exception { book.keyTyped(key == Keyboard.KEY_SPACE ? ' ' : '\0', key); }

    private void click(int id) throws Exception {
        GuiButton widget = button(id);
        assertTrue(widget.enabled && widget.visible);
        clickAt(widget.x + 5, widget.y + 3);
    }

    private void clickAt(int x, int y) throws Exception {
        book.mouseClicked(x, y, 0);
        book.mouseReleased(x, y, 0);
    }

    private GuiButton button(int id) throws Exception {
        GuiButton button = buttonOrNull(id);
        assertNotNull("expected laid-out button " + id, button);
        return button;
    }

    private GuiButton buttonOrNull(int id) throws Exception {
        for (Object item : (List<?>) BUTTONS.get(book)) {
            GuiButton button = (GuiButton) item;
            if (button.id == id) return button;
        }
        return null;
    }

    private Object state(String name) throws Exception { return field(GuiBeepedia.class, name).get(book); }
    private ResourceLocation selected() throws Exception { return ((Entry) state("page")).id; }
    private int focus() throws Exception { return (int) state("sidebarFocus"); }
    private BeepediaScrollViewport view(String name) throws Exception { return (BeepediaScrollViewport) state(name); }
    private static ResourceLocation id(String name) { return new ResourceLocation("resourcefulbees", name); }
    private static ResourceLocation traitId(int n) { return id("r88_trait_probe_" + n); }
    @SuppressWarnings("unchecked") private static Map<ResourceLocation, BeeDefinition> species() throws Exception {
        return (Map<ResourceLocation, BeeDefinition>) SPECIES.get(null);
    }

    private static Field field(Class<?> owner, String... names) {
        for (String name : names) try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ignored) { }
        throw new AssertionError(owner.getName() + ": " + String.join("/", names));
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
