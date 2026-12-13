package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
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
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** R86: real keyboard and mouse handlers over a detached 1.12 client, no window or rendering. */
public class BeepediaTraitKeyboardInputTest {
    private static final int FIRST_CARD = -4, NO_FOCUS = -1;
    private static final int OVERVIEW = 30, BREEDING = 32, TRAITS = 33, FIRST_ROW = 100, CARDS = 7;
    private static final ResourceLocation BEE = id("r86_a_traits_bee"), EMPTY = id("r86_b_empty_bee");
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
        // In-memory startup catalog: only IDs, long lore and inert trait icons. Real decoders build the bee/cards.
        Map<Kind, Map<ResourceLocation, JsonObject>> definitions = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) definitions.put(kind, new LinkedHashMap<>());
        JsonObject bee = new JsonObject(), core = new JsonObject(), trait = new JsonObject();
        JsonArray lore = new JsonArray(), traits = new JsonArray();
        for (int i = 0; i < 28; ++i) lore.add(new JsonPrimitive("A line of lore."));
        for (int i = 1; i <= CARDS; ++i) {
            ResourceLocation name = traitId(i);
            definitions.get(Kind.TRAIT).put(name, new JsonObject());
            traits.add(new JsonPrimitive(name.toString()));
        }
        core.add("lore", lore);
        trait.add("traits", traits);
        bee.add("resourcefulbees:core/v1", core);
        bee.add("resourcefulbees:trait/v1", trait);
        definitions.get(Kind.BEE).put(BEE, bee);
        definitions.get(Kind.BEE).put(EMPTY, new JsonObject());
        for (int i = 0; i < 20; ++i) definitions.get(Kind.BEE).put(id("r86_z_locked_" + i), new JsonObject());
        Constructor<BundledDefaults> constructor = BundledDefaults.class.getDeclaredConstructor(
                Map.class, Map.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        defaults = constructor.newInstance(definitions, Collections.emptyMap(), false, false);
        for (Map.Entry<ResourceLocation, JsonObject> entry : definitions.get(Kind.BEE).entrySet()) {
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
        client.player.world = remote; // Snapshot side guard only; Minecraft.world is still null.
    }

    @After public void restore() throws Exception {
        if (book != null) book.onGuiClosed();
        if (oldSpecies != null) {
            species().clear();
            species().putAll(oldSpecies);
        }
        CLIENT_TRAITS.set(null, oldTraits);
        MODS.set(Loader.instance(), oldMods);
        DEFAULTS.set(null, oldDefaults);
        LANGUAGE.set(null, oldLanguage);
        CLIENT.set(null, oldClient);
    }

    @Test public void downAndUpFollowTheLeftColumnAndEnterConfirmsOnlyTheReturnedTab() throws Exception {
        openTraits(512, 384, BEE);
        int sidebar = wheel("resultList", 4);
        assertEquals(40, sidebar);
        for (int next : new int[]{1, 3, 5, 7, 7}) {
            press(Keyboard.KEY_DOWN);
            assertCard("Down follows the modern left column", next, 0, sidebar);
        }
        press(Keyboard.KEY_RETURN);
        assertCard("Enter on a card is not a click", 7, 0, sidebar);
        press(Keyboard.KEY_SPACE);
        assertCard("Space on a card is not a click", 7, 0, sidebar);
        for (int next : new int[]{5, 3, 1}) {
            press(Keyboard.KEY_UP);
            assertCard("Up follows the same column", next, 0, sidebar);
        }
        press(Keyboard.KEY_UP);
        assertOverviewFocus(0, sidebar);
        press(Keyboard.KEY_RETURN);
        assertOverview(0, sidebar);
        System.out.println("FORGE_R86 two columns: Down 1,3,5,7,7; Enter/Space inert; Up 5,3,1,Overview; Enter builds Overview; sidebar=" + sidebar);
    }

    @Test public void narrowDetailFocusRevealsOnlyCardsAndTabsOutsideTheViewport() throws Exception {
        openTraits(222, 230, BEE);
        int sidebar = wheel("resultList", 4);
        assertEquals(40, sidebar);
        int[] offsets = {0, 0, 0, 26, 58, 90, 122};
        for (int i = 1; i <= CARDS; ++i) {
            press(Keyboard.KEY_DOWN);
            assertCard("Down follows the narrow single column", i, offsets[i - 1], sidebar);
        }
        int[] reverse = {122, 122, 122, 122, 116, 84};
        for (int i = CARDS - 1; i >= 1; --i) {
            press(Keyboard.KEY_UP);
            assertCard("Up only scrolls to reveal a card above the pane", i, reverse[CARDS - 1 - i], sidebar);
        }
        press(Keyboard.KEY_UP);
        assertOverviewFocus(45, sidebar);
        System.out.println("FORGE_R86 one column: Down 1..7 at 0,0,0,26,58,90,122; Up 6..1 at 122,122,122,122,116,84; Overview at 45; sidebar=" + sidebar);
    }

    @Test public void clippedTabAndCardStillGiveTheVerticalRoundTripAndSpaceConfirms() throws Exception {
        openTraits(222, 230, BEE);
        press(Keyboard.KEY_LEFT); // Different tab focused, but the displayed body is still Traits.
        assertEquals(BREEDING, focus());
        GuiButton first = card(1), breeding = button(BREEDING);
        int offset = wheel("detailViewport", 12);
        assertEquals(120, offset);
        int top = viewport("detailViewport").top;
        assertTrue(first.y + first.height - offset <= top && breeding.y + breeding.height - offset <= top);
        assertNull("the fully clipped card is not built for the pointer", cardOrNull(1));
        press(Keyboard.KEY_DOWN);
        assertCard("Down focuses the clipped card", 1, 84, 0);
        assertEquals(top, card(1).y);
        press(Keyboard.KEY_UP);
        assertOverviewFocus(45, 0);
        assertEquals(top, button(OVERVIEW).y);
        press(Keyboard.KEY_SPACE);
        assertOverview(45, 0);
        System.out.println("FORGE_R86 both clipped at 120: Breeding focus -> Down card 1 at 84 -> Up Overview at 45 -> Space builds long Overview at 45");
    }

    @Test public void discoveryRevocationDropsCardFocusBeforeTheNextConfirmation() throws Exception {
        openTraits(222, 230, BEE);
        press(Keyboard.KEY_DOWN);
        assertCard("Down focuses a card before revocation", 1, 0, 0);
        BeepediaDiscovery.applySnapshot(client.player, new NBTTagCompound());
        press(Keyboard.KEY_RETURN); // No update tick between revocation and the real key handler.
        assertEquals("a removed card must not retain focus", NO_FOCUS, focus());
        assertTrue(buttons().stream().noneMatch(w -> w.id >= OVERVIEW && w.id <= TRAITS));
        assertTrue(((List<?>) state("traitEntries")).isEmpty());
        press(Keyboard.KEY_UP);
        press(Keyboard.KEY_SPACE);
        assertSame(Section.TRAITS, state("section"));
        assertEquals(BEE, ((Entry) state("page")).id);
        assertNull(state("selectedTrait"));
        assertNull(state("beeOverview"));
        assertNull(state("traitOverview"));
    }

    @Test public void downOnAnEmptyTraitsPageRevealsTheRememberedRowWithoutSelectingIt() throws Exception {
        openTraits(512, 384, EMPTY);
        assertEquals(120, wheel("resultList", 12));
        press(Keyboard.KEY_DOWN);
        assertEquals("Empty Traits returns focus to the clicked result", FIRST_ROW + 1, focus());
        assertEmptyTraits(18);
        press(Keyboard.KEY_RETURN);
        assertSame(Section.OVERVIEW, state("section"));
        assertEquals(EMPTY, ((Entry) state("page")).id);
    }

    @Test public void emptyTraitsDownIsNotHardcodedToTheSecondResult() throws Exception {
        openTraits(222, 230, EMPTY, false);
        press(Keyboard.KEY_LEFT); // This is still the empty Traits body, not Breeding.
        assertEquals(BREEDING, focus());
        assertEquals(80, wheel("resultList", 8));
        press(Keyboard.KEY_DOWN);
        assertEquals("A sole discovered result is the first row", FIRST_ROW, focus());
        assertEmptyTraits(0);
    }

    @Test public void downRestoresTheLastKeyboardFocusedRowRatherThanTheSelectedBee() throws Exception {
        openTraits(222, 230, EMPTY);
        click(button(10)); // Active Bees category; entering the list does not select a different bee.
        press(Keyboard.KEY_DOWN); // Search
        press(Keyboard.KEY_DOWN); // Sort
        press(Keyboard.KEY_DOWN); // First result
        assertEquals(FIRST_ROW, focus());
        click(button(TRAITS));
        assertEquals(40, wheel("resultList", 4));
        press(Keyboard.KEY_DOWN);
        assertEquals("Empty Traits returns to the remembered keyboard row, not the selected bee", FIRST_ROW, focus());
        assertEmptyTraits(0);
    }

    @Test public void rebuildingResultsDoesNotReactivateAnOldOrHiddenEntry() throws Exception {
        openTraits(512, 384, EMPTY);
        GuiTextField search = (GuiTextField) state("search");
        click(search.x + 4, search.y + 1);
        book.keyTyped('z', Keyboard.KEY_Z); // No discovered result matches; placeholders are not searchable.
        assertEquals("z", search.getText());
        assertTrue(((List<?>) state("results")).isEmpty());
        click(button(TRAITS));
        press(Keyboard.KEY_DOWN);
        assertEquals("Since no current result remembers focus, stay on the tab", TRAITS, focus());
        press(Keyboard.KEY_RETURN);
        assertEmptyTraits(0);
    }

    @Test public void leftFromAScrolledCardReturnsToTheSideWithoutScrollingTheDetail() throws Exception {
        openTraits(222, 230, BEE);
        for (int i = 1; i <= CARDS; i++) press(Keyboard.KEY_DOWN);
        assertCard("The last narrow card is focused", 7, 122, 0);
        assertEquals(80, wheel("resultList", 8));
        press(Keyboard.KEY_RIGHT);
        assertCard("Right on a card keeps its focus", 7, 122, 80);
        press(Keyboard.KEY_LEFT);
        assertEquals("Left from the card restores the remembered result", FIRST_ROW, focus());
        assertStillTraits(122, 0);
    }

    private void assertEmptyTraits(int sidebar) throws Exception {
        assertSame(Section.TRAITS, state("section"));
        assertEquals(EMPTY, ((Entry) state("page")).id);
        assertTrue(((List<?>) state("traitEntries")).isEmpty());
        assertEquals(sidebar, viewport("resultList").offset());
    }

    @Test public void pointerStillMissesTheClippedCardButOpensItWhenVisible() throws Exception {
        openTraits(222, 230, BEE);
        GuiButton first = card(1);
        int offset = wheel("detailViewport", 12);
        int clippedY = first.y + first.height - 3 - offset;
        assertTrue(clippedY >= 0 && clippedY < viewport("detailViewport").top);
        click(first.x + 5, clippedY);
        assertStillTraits(offset, 0);
        assertEquals(TRAITS, focus());
        assertEquals(0, wheel("detailViewport", -12));
        click(card(1));
        book.updateScreen();
        assertEquals(traitId(1), state("selectedTrait"));
        assertNotNull(state("traitOverview"));
    }

    private void openTraits(int width, int height, ResourceLocation bee) throws Exception {
        openTraits(width, height, bee, true);
    }

    private void openTraits(int width, int height, ResourceLocation bee, boolean discoverBoth) throws Exception {
        NBTTagCompound discovery = new NBTTagCompound();
        if (discoverBoth) discovery.setLong(BEE.toString(), 1_700_000_000L);
        discovery.setLong(EMPTY.toString(), 1_700_000_000L);
        BeepediaDiscovery.applySnapshot(client.player, discovery);
        book = new GuiBeepedia(false);
        client.currentScreen = book;
        book.setWorldAndResolution(client, width, height);
        click(button(FIRST_ROW + (discoverBoth && bee.equals(EMPTY) ? 1 : 0)));
        book.updateScreen();
        assertEquals(bee, ((Entry) state("page")).id);
        click(button(TRAITS));
        book.updateScreen();
        click(button(TRAITS));
        assertEquals(TRAITS, focus());
        assertSame(Section.TRAITS, state("section"));
    }

    private void assertCard(String message, int number, int detail, int sidebar) throws Exception {
        assertEquals(message + " (card " + number + ")", FIRST_CARD - number + 1, focus());
        assertEquals("focus belongs to the real laid-out card", card(number).id, focus());
        assertStillTraits(detail, sidebar);
    }

    private void assertStillTraits(int detail, int sidebar) throws Exception {
        assertSame("moving focus does not activate a tab", Section.TRAITS, state("section"));
        assertEquals(CARDS, ((List<?>) state("traitEntries")).size());
        assertNull("moving focus does not open a trait page", state("selectedTrait"));
        assertNull(state("traitOverview"));
        assertNull(state("beeOverview"));
        assertEquals(detail, viewport("detailViewport").offset());
        assertSidebar(sidebar);
    }

    private void assertOverviewFocus(int detail, int sidebar) throws Exception {
        assertEquals("Up from the first card focuses Overview", OVERVIEW, focus());
        assertStillTraits(detail, sidebar);
    }

    private void assertOverview(int detail, int sidebar) throws Exception {
        assertSame(Section.OVERVIEW, state("section"));
        Object overview = state("beeOverview");
        assertNotNull(overview);
        assertEquals(28, ((List<?>) field(overview.getClass(), "lore").get(overview)).size());
        assertTrue(((List<?>) state("traitEntries")).isEmpty());
        assertEquals(detail, viewport("detailViewport").offset());
        assertSidebar(sidebar);
    }

    private void assertSidebar(int sidebar) throws Exception {
        assertEquals(BEE, ((Entry) state("page")).id);
        assertSame(Category.BEES, state("category"));
        assertEquals("NAME", state("sort").toString());
        assertEquals("", ((GuiTextField) state("search")).getText());
        assertEquals(sidebar, viewport("resultList").offset());
    }

    private int wheel(String name, int detents) throws Exception {
        BeepediaScrollViewport view = viewport(name);
        Method handler = GuiBeepedia.class.getDeclaredMethod("scrollAt", int.class, int.class, double.class);
        handler.setAccessible(true);
        handler.invoke(book, view.left + 8, view.top + 12, -1D * detents);
        return view.offset();
    }

    private void press(int key) throws Exception { book.keyTyped(key == Keyboard.KEY_SPACE ? ' ' : '\0', key); }
    private void click(GuiButton w) throws Exception { click(w.x + 5, w.y + 3); }
    private void click(int x, int y) throws Exception {
        book.mouseClicked(x, y, 0);
        book.mouseReleased(x, y, 0);
    }

    private GuiButton button(int id) throws Exception {
        return buttons().stream().filter(w -> w.id == id).findFirst().orElseThrow(() -> new AssertionError("missing button " + id));
    }

    private GuiButton card(int number) throws Exception {
        GuiButton card = cardOrNull(number);
        assertNotNull("fixture needs a visible trait card " + number, card);
        return card;
    }

    private GuiButton cardOrNull(int number) throws Exception {
        for (GuiButton widget : buttons()) {
            if (widget.getClass().getSimpleName().equals("BeeTraitRow")
                    && ((Entry) field(widget.getClass(), "trait").get(widget)).id.equals(traitId(number))) return widget;
        }
        return null;
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static ResourceLocation traitId(int number) { return id("r86_trait_probe_" + number); }
    private Object state(String name) throws Exception { return field(GuiBeepedia.class, name).get(book); }
    private int focus() throws Exception { return (int) state("sidebarFocus"); }
    private BeepediaScrollViewport viewport(String name) throws Exception { return (BeepediaScrollViewport) state(name); }
    @SuppressWarnings("unchecked") private List<GuiButton> buttons() throws Exception { return (List<GuiButton>) BUTTONS.get(book); }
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
