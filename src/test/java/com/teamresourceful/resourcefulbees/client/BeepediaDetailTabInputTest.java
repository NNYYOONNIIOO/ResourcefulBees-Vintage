package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Entry;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Section;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Drives the real screen handlers with a local discovery snapshot; no window, sound or world rendering. */
public class BeepediaDetailTabInputTest {
    private static final int OVERVIEW = 30, PRODUCTION = 31, BREEDING = 32, TRAITS = 33, FIRST_ROW = 100;
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final Field CLIENT = field(Minecraft.class, "instance", "field_71432_P");
    private static final Field LANGUAGE = field(I18n.class, "i18nLocale", "field_135054_a");
    private static final Field DEFAULTS = field(ResourcefulBees.class, "bundledDefaults");
    private static final Field MODS = field(Loader.class, "namedMods");
    private static final Field SPECIES = field(BeeContent.class, "SPECIES");
    private static final Field BUTTONS = field(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Unsafe UNSAFE = unsafe();
    private static BundledDefaults defaults;
    private static BeeDefinition species;

    private Object oldClient, oldLanguage, oldDefaults, oldMods;
    private Map<ResourceLocation, BeeDefinition> oldSpecies;
    private Minecraft client;
    private GuiBeepedia book;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        defaults = BundledDefaults.load();
        JsonObject raw = defaults.definition(BundledDefaults.Kind.BEE, BEE).get();
        raw.getAsJsonObject("resourcefulbees:core/v1").remove("honeycombVariation"); // Production is deliberately short.
        species = BeeDefinition.decode(defaults, BEE, raw);
    }

    @Before public void setup() throws Exception {
        oldClient = CLIENT.get(null);
        oldLanguage = LANGUAGE.get(null);
        oldDefaults = DEFAULTS.get(null);
        oldMods = MODS.get(Loader.instance());
        Map<ResourceLocation, BeeDefinition> registered = speciesRegistry();
        oldSpecies = new LinkedHashMap<>(registered);
        registered.clear();
        registered.put(BEE, species);
        LANGUAGE.set(null, new Locale());
        DEFAULTS.set(null, defaults);
        MODS.set(Loader.instance(), Collections.emptyMap());
        client = allocate(Minecraft.class);
        CLIENT.set(null, client);
        client.fontRenderer = allocate(WidthOnlyFont.class);
        client.fontRenderer.FONT_HEIGHT = 9;
        field(Minecraft.class, "mcSoundHandler", "field_147127_av").set(client, allocate(SilentSound.class));
        client.player = allocate(EntityPlayerSP.class);
        WorldClient world = allocate(WorldClient.class);
        field(World.class, "isRemote", "field_72995_K").setBoolean(world, true);
        client.player.world = world; // Only the client snapshot guard needs this; mc.world remains null.
    }

    @After public void restore() throws Exception {
        if (book != null) book.onGuiClosed();
        if (oldSpecies != null) {
            Map<ResourceLocation, BeeDefinition> registered = speciesRegistry();
            registered.clear();
            registered.putAll(oldSpecies);
        }
        MODS.set(Loader.instance(), oldMods);
        DEFAULTS.set(null, oldDefaults);
        LANGUAGE.set(null, oldLanguage);
        CLIENT.set(null, oldClient);
    }

    @Test public void rightArrowMovesFocusWithoutSelectingUntilEnter() throws Exception {
        openAndFocusOverview(384);
        Object overview = state("beeOverview");
        press(Keyboard.KEY_RIGHT);
        assertEquals("Right moves focus to Production", PRODUCTION, focus());
        assertSame("moving focus does not replace the Overview", overview, state("beeOverview"));
        press(Keyboard.KEY_RIGHT);
        assertEquals(BREEDING, focus());
        press(Keyboard.KEY_LEFT);
        assertEquals(PRODUCTION, focus());
        assertSame(Section.OVERVIEW, state("section"));
        assertSame(overview, state("beeOverview"));
        assertEquals(0, viewport("detailViewport").offset());
        press(Keyboard.KEY_RETURN);
        assertProduction(0);
    }

    @Test public void leftArrowMovesFocusWithoutSelectingUntilSpace() throws Exception {
        openAndFocusOverview(384);
        focusTraits();
        press(Keyboard.KEY_LEFT);
        assertEquals("Left moves focus from Traits to Breeding", BREEDING, focus());
        assertSame(Section.TRAITS, state("section"));
        press(Keyboard.KEY_LEFT);
        assertEquals(PRODUCTION, focus());
        assertSame(Section.TRAITS, state("section"));
        press(Keyboard.KEY_SPACE);
        assertProduction(0);
    }

    @Test public void arrowsDoNotWrapTheTabStrip() throws Exception {
        openAndFocusOverview(384);
        press(Keyboard.KEY_LEFT);
        assertEquals(OVERVIEW, focus());
        focusTraits();
        press(Keyboard.KEY_RIGHT);
        assertEquals(TRAITS, focus());
        assertSame(Section.TRAITS, state("section"));
    }

    private void focusTraits() throws Exception {
        click(TRAITS);
        book.updateScreen();
        click(TRAITS); // Focus the active tab after the section rebuild.
        assertSame(Section.TRAITS, state("section"));
        assertEquals(TRAITS, focus());
    }

    @Test public void rightAndEnterReachClippedDetailTabsWithoutScrollingOnFocus() throws Exception {
        openAndFocusOverview(128);
        int sidebarOffset = viewport("resultList").offset();
        BeepediaScrollViewport detail = hideDetailTabs();
        Object overview = state("beeOverview");
        press(Keyboard.KEY_RIGHT);
        assertEquals("Right focuses the hidden Production tab", PRODUCTION, focus());
        assertSame(overview, state("beeOverview"));
        assertEquals(70, detail.offset());
        press(Keyboard.KEY_RETURN);
        assertProduction(sidebarOffset);
        assertEquals("the short Production body clamps the detail offset", 0, detail.offset());
    }

    @Test public void tabAndShiftTabReachClippedDetailTabsWithoutScrollingOnFocus() throws Exception {
        openAndFocusOverview(128);
        int sidebarOffset = viewport("resultList").offset();
        BeepediaScrollViewport detail = hideDetailTabs();
        pressTab(false);
        assertEquals("Tab focuses the hidden Production tab", PRODUCTION, focus());
        pressTab(true);
        assertEquals(OVERVIEW, focus());
        assertSame(Section.OVERVIEW, state("section"));
        assertEquals(70, detail.offset());
        pressTab(false);
        press(Keyboard.KEY_SPACE);
        assertProduction(sidebarOffset);
        assertEquals(0, detail.offset());
    }

    @Test public void aClippedTabDoesNotAcceptClicksAboveTheViewport() throws Exception {
        openAndFocusOverview(128);
        GuiButton production = button(PRODUCTION);
        BeepediaScrollViewport detail = hideDetailTabs();
        int mx = production.x + 5, my = production.y + production.height - 3 - detail.offset();
        assertTrue("fixture clicks the clipped tab within the screen", my >= 0 && my < detail.top);
        book.mouseClicked(mx, my, 0);
        book.mouseReleased(mx, my, 0);
        assertSame(Section.OVERVIEW, state("section"));
        assertEquals(OVERVIEW, focus());
        assertEquals(70, detail.offset());
    }

    private BeepediaScrollViewport hideDetailTabs() throws Exception {
        GuiButton overview = button(OVERVIEW);
        BeepediaScrollViewport detail = viewport("detailViewport");
        Method wheel = GuiBeepedia.class.getDeclaredMethod("scrollAt", int.class, int.class, double.class);
        wheel.setAccessible(true);
        wheel.invoke(book, detail.left + 8, detail.top + 8, -7D);
        assertEquals(70, detail.offset());
        assertTrue("fixture scrolls the entire tab strip above the viewport", overview.y + overview.height - detail.offset() <= detail.top);
        return detail;
    }

    private void pressTab(boolean shift) throws Exception {
        // Supply LWJGL's queried key state for this event without creating an input device.
        Field created = field(Keyboard.class, "created"), keyDown = field(Keyboard.class, "keyDownBuffer");
        boolean oldCreated = created.getBoolean(null);
        ByteBuffer buffer = (ByteBuffer) keyDown.get(null);
        byte oldLeft = buffer.get(Keyboard.KEY_LSHIFT), oldRight = buffer.get(Keyboard.KEY_RSHIFT);
        try {
            created.setBoolean(null, true);
            buffer.put(Keyboard.KEY_LSHIFT, (byte) (shift ? 1 : 0));
            buffer.put(Keyboard.KEY_RSHIFT, (byte) 0);
            press(Keyboard.KEY_TAB);
        } finally {
            buffer.put(Keyboard.KEY_LSHIFT, oldLeft);
            buffer.put(Keyboard.KEY_RSHIFT, oldRight);
            created.setBoolean(null, oldCreated);
        }
    }

    @Test public void revokingDiscoveryRemovesTheTabsBeforeTheNextKey() throws Exception {
        openAndFocusOverview(128);
        hideDetailTabs();
        BeepediaDiscovery.applySnapshot(client.player, new NBTTagCompound());
        press(Keyboard.KEY_RIGHT); // Refresh in the production input path, not the fixture.
        assertNoTabs();
        assertEquals(OVERVIEW, focus());
        press(Keyboard.KEY_RETURN);
        assertSame(Section.OVERVIEW, state("section"));
        assertNull(state("beeOverview"));
        assertNull(state("beeProduction"));
    }

    private void openAndFocusOverview(int height) throws Exception {
        NBTTagCompound discovery = new NBTTagCompound();
        discovery.setLong(BEE.toString(), 1_700_000_000L);
        BeepediaDiscovery.applySnapshot(client.player, discovery);
        book = new GuiBeepedia(false);
        client.currentScreen = book;
        book.setWorldAndResolution(client, 512, height);
        click(FIRST_ROW);
        book.updateScreen(); // Process the deferred layout rebuild before the next click.
        assertEquals(BEE, ((Entry) state("page")).id);
        assertNotNull(state("beeOverview"));
        click(OVERVIEW);
        assertEquals(OVERVIEW, focus());
    }

    private void assertProduction(int sidebarOffset) throws Exception {
        assertSame(Section.PRODUCTION, state("section"));
        assertNotNull(state("beeProduction"));
        assertNull(state("beeOverview"));
        assertEquals(BEE, ((Entry) state("page")).id);
        assertSame(BeepediaCatalog.Category.BEES, state("category"));
        assertEquals("section activation preserves the selected bee sidebar", sidebarOffset, viewport("resultList").offset());
    }

    private void press(int key) throws Exception { book.keyTyped(key == Keyboard.KEY_SPACE ? ' ' : '\0', key); }
    private void click(int id) throws Exception {
        GuiButton button = button(id);
        assertTrue("click needs an enabled visible widget", button.enabled && button.visible);
        int x = button.x + 5, y = button.y + 3;
        book.mouseClicked(x, y, 0);
        book.mouseReleased(x, y, 0);
    }

    private GuiButton button(int id) throws Exception {
        return buttons().stream().filter(button -> button.id == id).findFirst()
                .orElseThrow(() -> new AssertionError("missing production button " + id));
    }

    private Object state(String name) throws Exception { return field(GuiBeepedia.class, name).get(book); }
    private int focus() throws Exception { return (int) state("sidebarFocus"); }
    private BeepediaScrollViewport viewport(String name) throws Exception { return (BeepediaScrollViewport) state(name); }
    private void assertNoTabs() throws Exception { assertFalse(buttons().stream().anyMatch(button -> button.id >= OVERVIEW && button.id <= TRAITS)); }
    @SuppressWarnings("unchecked") private List<GuiButton> buttons() throws Exception { return (List<GuiButton>) BUTTONS.get(book); }
    @SuppressWarnings("unchecked") private static Map<ResourceLocation, BeeDefinition> speciesRegistry() throws Exception {
        return (Map<ResourceLocation, BeeDefinition>) SPECIES.get(null);
    }

    // Field aliases allow the same tests against mapped classes and the SRG release.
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
