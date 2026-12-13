package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;

public class ColonyControllerTabFocusTest {
    private static final Field FOCUS = field(GuiColonyController.class, "focus");
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private Locale previousLocale;
    private HeadlessPlayer player;
    private Minecraft client;

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before public void setUp() throws Exception {
        previousLocale = (Locale) LOCALE.get(null);
        LOCALE.set(null, new Locale());
        // No Minecraft constructor, display, key registration, player connection or world.
        Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        player = (HeadlessPlayer) unsafe.allocateInstance(HeadlessPlayer.class);
        player.inventory = new InventoryPlayer(player);
        client.player = player;
        client.gameSettings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        KeyBinding inventory = (KeyBinding) unsafe.allocateInstance(KeyBinding.class);
        inventory.setKeyConflictContext(KeyConflictContext.UNIVERSAL);
        field(KeyBinding.class, "keyModifier").set(inventory, KeyModifier.NONE);
        inventory.setKeyCode(Keyboard.KEY_E);
        client.gameSettings.keyBindInventory = inventory;
    }

    @After public void restoreLocale() throws Exception { LOCALE.set(null, previousLocale); }

    @Test public void horizontalArrowsMoveFocusAcrossTheFourTabsWithoutSelecting() throws Exception {
        for (int page = 0; page < 4; ++page) {
            GuiColonyController gui = open(page);
            // Start from the focus the previous Tab or mouse input would have left.
            FOCUS.setInt(gui, 0);
            int[] keys = {Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT, Keyboard.KEY_RIGHT, Keyboard.KEY_RIGHT,
                    Keyboard.KEY_RIGHT, Keyboard.KEY_LEFT, Keyboard.KEY_LEFT, Keyboard.KEY_LEFT};
            int[] expected = {0, 1, 2, 3, 3, 2, 1, 0};
            for (int i = 0; i < keys.length; ++i) {
                gui.keyTyped('\0', keys[i]);
                assertEquals("page=" + page + " step=" + i, expected[i], FOCUS.getInt(gui));
                assertEquals("arrows only move focus", page, menu().tab());
            }
        }
    }

    @Test public void horizontalArrowsLeaveUnfocusedScreenUnchanged() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.OVERVIEW);
        gui.keyTyped('\0', Keyboard.KEY_RIGHT);
        gui.keyTyped('\0', Keyboard.KEY_LEFT);
        assertEquals(-1, FOCUS.getInt(gui));
        assertEquals(ContainerColonyController.OVERVIEW, menu().tab());
    }

    @Test public void horizontalArrowDoesNotConsumeARemappedInventoryClose() throws Exception {
        GuiColonyController gui = open(ContainerColonyController.ROUTES);
        FOCUS.setInt(gui, ContainerColonyController.ROUTES);
        client.gameSettings.keyBindInventory.setKeyCode(Keyboard.KEY_RIGHT);
        gui.keyTyped('\0', Keyboard.KEY_RIGHT);
        assertEquals(1, player.closeRequests);
        assertEquals(ContainerColonyController.ROUTES, menu().tab());
    }

    private GuiColonyController open(int page) {
        ContainerColonyController menu = new ContainerColonyController(player.inventory, new TileColonyController());
        menu.selectTab(page);
        GuiColonyController gui = new GuiColonyController(menu);
        gui.mc = client;
        gui.width = 512;
        gui.height = 384;
        gui.initGui();
        return gui;
    }

    private ContainerColonyController menu() { return (ContainerColonyController) player.openContainer; }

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
        int closeRequests;

        private HeadlessPlayer() { super(null, null, null, null, null); } // The fixture allocates, never constructs.
        @Override public boolean isSpectator() { return false; }
        @Override public void closeScreen() { ++closeRequests; }
    }
}
