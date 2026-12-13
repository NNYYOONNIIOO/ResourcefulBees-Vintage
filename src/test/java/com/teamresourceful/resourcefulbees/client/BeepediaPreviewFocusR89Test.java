package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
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
public class BeepediaPreviewFocusR89Test {
    private static final int FIRST_CARD = -4, SEARCH = -2, NO_FOCUS = -1, PREVIEW = 2;
    private static final int BEES = 10, OVERVIEW = 30, TRAITS = 33, FIRST_ROW = 100;
    private static final int CARDS = 7;
    private static final ResourceLocation BEE = id("r89_a_traits_bee"), EMPTY = id("r89_b_empty_bee");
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
    private SilentSound sounds;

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
        for (int n = 0; n < 20; n++) bees.put(id("r89_z_other_" + n), new JsonObject());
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
        sounds = allocate(SilentSound.class);
        field(Minecraft.class, "mcSoundHandler", "field_147127_av").set(client, sounds);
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

    @Test public void rightFromAClippedResultFocusesThePreviewWithoutActivation() throws Exception {
        openBee(EMPTY, Section.TRAITS, 512, 384);
        press(Keyboard.KEY_DOWN); // Empty Traits: return to the remembered result.
        assertEquals(FIRST_ROW + 1, focus());
        assertEquals(100, wheel("resultList", 10));
        assertNull(buttonOrNull(FIRST_ROW + 1));
        press(Keyboard.KEY_RIGHT);
        assertEquals("Right from cropped result focuses the preview", PREVIEW, focus());
        assertNull("Focus does not depend on having a render entity", state("preview"));
        int previousPresses = sounds.presses;
        for (int key : new int[]{Keyboard.KEY_RETURN, Keyboard.KEY_NUMPADENTER, Keyboard.KEY_SPACE,
                Keyboard.KEY_UP, Keyboard.KEY_RIGHT}) {
            press(key);
            assertState(EMPTY, Section.TRAITS, PREVIEW, 0, 100);
        }
        assertEquals("Preview focus does not play a button sound", previousPresses, sounds.presses);
        press(Keyboard.KEY_LEFT);
        assertEquals("Wide Left goes to the overlapping, nearer search control", SEARCH, focus());
        assertTrue(((GuiTextField) state("search")).isFocused());
        assertState(EMPTY, Section.TRAITS, SEARCH, 0, 100);
    }

    @Test public void rightRevealsThePreviewEvenWhenBothPanesAreCropped() throws Exception {
        openBee(BEE, Section.TRAITS, 222, 230);
        press(Keyboard.KEY_DOWN);
        press(Keyboard.KEY_LEFT);
        assertEquals(FIRST_ROW, focus());
        assertEquals(40, wheel("detailViewport", 4));
        assertEquals(140, wheel("resultList", 14));
        assertNull(buttonOrNull(FIRST_ROW));
        press(Keyboard.KEY_RIGHT);
        assertEquals("Right aligns the two scrolled panes at the preview", PREVIEW, focus());
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 140);
        assertEquals(120, wheel("detailViewport", 12));
        press(Keyboard.KEY_DOWN);
        assertState(BEE, Section.TRAITS, OVERVIEW, 45, 140);
        press(Keyboard.KEY_UP);
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 140);
        press(Keyboard.KEY_DOWN);
        assertState(BEE, Section.TRAITS, OVERVIEW, 0, 140);
        press(Keyboard.KEY_DOWN);
        assertState(BEE, Section.TRAITS, FIRST_CARD, 0, 140);
    }

    @Test public void tabWalksFromTheLastEnabledResultThroughThePreviewInBothDirections() throws Exception {
        openBee(BEE, Section.TRAITS, 222, 230);
        press(Keyboard.KEY_DOWN);
        press(Keyboard.KEY_LEFT);
        press(Keyboard.KEY_DOWN);
        assertEquals(FIRST_ROW + 1, focus());
        assertFalse("Unknown rows must not take focus", button(FIRST_ROW + 2).enabled);
        assertEquals(120, wheel("detailViewport", 12));
        assertEquals(80, wheel("resultList", 8));
        tab(false);
        assertEquals("Tab inserts the preview before Overview", PREVIEW, focus());
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 80);
        tab(false);
        assertState(BEE, Section.TRAITS, OVERVIEW, 0, 80);
        tab(true);
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 80);
        tab(true);
        assertState(BEE, Section.TRAITS, FIRST_ROW + 1, 0, 18);
        tab(false);
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 18);
        assertEquals(120, wheel("detailViewport", 12));
        tab(false);
        assertState(BEE, Section.TRAITS, OVERVIEW, 45, 18);
        tab(true);
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 18);
    }

    @Test public void categoryRightAndPreviewLeftUseTheHeaderAndSidebarGeometry() throws Exception {
        openBee(BEE, Section.TRAITS, 222, 230);
        press(Keyboard.KEY_DOWN);
        press(Keyboard.KEY_LEFT);
        for (int i = 0; i < 3; i++) tab(true); // Sort, search, last category.
        assertEquals(BEES + 2, focus());
        assertEquals(20, wheel("detailViewport", 2));
        press(Keyboard.KEY_RIGHT);
        assertEquals("Right from the last category focuses the preview", PREVIEW, focus());
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 0);
        press(Keyboard.KEY_LEFT);
        assertState(BEE, Section.TRAITS, BEES + 2, 0, 0);
    }

    @Test public void pointerReturnRemembersOnlyTheLivePreview() throws Exception {
        openBee(BEE, Section.TRAITS, 222, 230);
        press(Keyboard.KEY_UP);
        assertEquals("Up from a live tab focuses the preview", PREVIEW, focus());
        click(BEES);
        moveToLastCategory();
        assertEquals(40, wheel("detailViewport", 4));
        press(Keyboard.KEY_RIGHT);
        assertState(BEE, Section.TRAITS, PREVIEW, 0, 0);

        click(BEES);
        moveToLastCategory();
        discover(EMPTY); // Invalidate the remembered leaf by locking the selected detail.
        book.updateScreen();
        discover(BEE, EMPTY);
        book.updateScreen();
        assertEquals(40, wheel("detailViewport", 4));
        press(Keyboard.KEY_RIGHT);
        assertState(BEE, Section.TRAITS, OVERVIEW, 40, 0);
    }

    @Test public void theOverviewHeaderSharesThePreviewWithoutGainingAPointerButton() throws Exception {
        openBee(EMPTY, Section.OVERVIEW, 222, 230);
        BeepediaScrollViewport view = view("detailViewport");
        clickAt(view.left + 4, view.top + 4);
        assertState(EMPTY, Section.OVERVIEW, FIRST_ROW + 1, 0, 0);
        assertEquals(100, wheel("resultList", 10));
        press(Keyboard.KEY_RIGHT);
        assertEquals("A cropped result can reach the shared Overview preview", PREVIEW, focus());
        assertState(EMPTY, Section.OVERVIEW, PREVIEW, 0, 100);
        press(Keyboard.KEY_DOWN);
        assertState(EMPTY, Section.OVERVIEW, OVERVIEW, 0, 100);
        tab(true);
        assertState(EMPTY, Section.OVERVIEW, PREVIEW, 0, 100);
        tab(false);
        assertState(EMPTY, Section.OVERVIEW, OVERVIEW, 0, 100);
    }

    @Test public void discoveryRefreshKeepsTheLivePreviewButDropsItBeforeStaleConfirmation() throws Exception {
        openBee(EMPTY, Section.TRAITS, 512, 384);
        press(Keyboard.KEY_UP);
        assertEquals("Preview is focused before the discovery updates", PREVIEW, focus());
        int previousPresses = sounds.presses;
        discover(EMPTY); // Rebuild only results; the selected bee is still discovered.
        press(Keyboard.KEY_RETURN);
        assertState(EMPTY, Section.TRAITS, PREVIEW, 0, 0);
        discover(BEE); // Index zero now points to another enabled bee.
        press(Keyboard.KEY_RETURN);
        assertState(EMPTY, Section.TRAITS, NO_FOCUS, 0, 0);
        assertNull(buttonOrNull(OVERVIEW));
        assertTrue(button(FIRST_ROW).enabled);
        assertEquals(previousPresses, sounds.presses);
        press(Keyboard.KEY_RIGHT);
        assertState(EMPTY, Section.TRAITS, BEES, 0, 0);
    }

    @Test public void lockedBeeDoesNotLeaveAPreviewInTheTabOrder() throws Exception {
        openBee(EMPTY, Section.TRAITS, 512, 384);
        discover(BEE);
        click(BEES); // The stale click triggers refresh, then is consumed before retargeting.
        assertNull(buttonOrNull(OVERVIEW));
        tab(false);
        assertState(EMPTY, Section.TRAITS, BEES, 0, 0);
        tab(true);
        assertState(EMPTY, Section.TRAITS, FIRST_ROW, 0, 0);
        tab(false);
        assertState(EMPTY, Section.TRAITS, BEES, 0, 0);
    }

    private void openBee(ResourceLocation bee, Section section, int width, int height) throws Exception {
        discover(BEE, EMPTY);
        book = new GuiBeepedia(false);
        client.currentScreen = book;
        book.setWorldAndResolution(client, width, height);
        int row = FIRST_ROW + (bee.equals(BEE) ? 0 : 1);
        click(row);
        book.updateScreen();
        assertState(bee, Section.OVERVIEW, row, 0, 0);
        if (section == Section.TRAITS) {
            click(TRAITS);
            book.updateScreen();
            assertState(bee, section, TRAITS, 0, 0);
        }
    }

    private void discover(ResourceLocation... bees) {
        NBTTagCompound found = new NBTTagCompound();
        for (ResourceLocation id : bees) found.setLong(id.toString(), 1_700_000_000L);
        BeepediaDiscovery.applySnapshot(client.player, found);
    }

    private void moveToLastCategory() throws Exception {
        press(Keyboard.KEY_RIGHT);
        press(Keyboard.KEY_RIGHT);
        assertEquals(BEES + 2, focus());
    }

    private void assertState(ResourceLocation bee, Section section, int expectedFocus, int detail, int sidebar) throws Exception {
        assertEquals(bee, selected());
        assertSame(section, state("section"));
        assertEquals("keyboard focus", expectedFocus, focus());
        assertEquals("detail scroll", detail, view("detailViewport").offset());
        assertEquals("sidebar scroll", sidebar, view("resultList").offset());
    }

    private int wheel(String viewport, int detents) throws Exception {
        BeepediaScrollViewport view = view(viewport);
        Method scroll = GuiBeepedia.class.getDeclaredMethod("scrollAt", int.class, int.class, int.class);
        scroll.setAccessible(true);
        scroll.invoke(book, view.left + 8, view.top + 12, -detents);
        return view.offset();
    }

    private void tab(boolean shift) throws Exception {
        // Drive the real key handler; only supply the modifier state normally provided by LWJGL.
        Field created = field(Keyboard.class, "created");
        ByteBuffer state = (ByteBuffer) field(Keyboard.class, "keyDownBuffer").get(null);
        boolean wasCreated = created.getBoolean(null);
        byte left = state.get(Keyboard.KEY_LSHIFT), right = state.get(Keyboard.KEY_RSHIFT);
        try {
            created.setBoolean(null, true);
            state.put(Keyboard.KEY_LSHIFT, (byte) (shift ? 1 : 0));
            state.put(Keyboard.KEY_RSHIFT, (byte) 0);
            press(Keyboard.KEY_TAB);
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
    private static ResourceLocation traitId(int n) { return id("r89_trait_probe_" + n); }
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
        private int presses;
        @Override public void playSound(ISound sound) { presses++; }
    }
}
