package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Observes the real font and tooltip calls of the existing stock-machine fixture. */
final class R58TankTextProbe {
    static final String SCHEMA = "rb-machine-tank-r58-locale/v1";
    private static final ResourceLocation ASCII_FONT = new ResourceLocation("textures/font/ascii.png");
    private final String expectedLocale;
    private final JsonArray rows = new JsonArray();
    private String activeLocale;
    private JsonArray draws;
    private PanelFont tap;

    R58TankTextProbe(String expectedLocale) { this.expectedLocale = expectedLocale; }

    void checkLocale(Minecraft mc) {
        activeLocale = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
        if (!(expectedLocale.equals("en_us") || expectedLocale.equals("zh_cn"))
                || !expectedLocale.equals(activeLocale) || !expectedLocale.equals(mc.gameSettings.language)) {
            throw new IllegalStateException("Expected cold locale " + expectedLocale + "; active=" + activeLocale
                    + ", options=" + mc.gameSettings.language);
        }
    }

    // 1.12.2 translated field name, also used by the stock Creative Tabs observer.
    private static final class Access {
        static final Field FONT = ObfuscationReflectionHelper.findField(GuiScreen.class, "field_146289_q");
    }

    // Only for cursor-outside frames: leave the stock tooltip and Minecraft's client font untouched.
    void drawPanel(Minecraft mc, GuiContainer gui, int x, int y, boolean pot) throws ReflectiveOperationException {
        FontRenderer original = (FontRenderer) Access.FONT.get(gui);
        if (tap == null || tap.original != original) tap = new PanelFont(mc, original);
        tap.pot = pot;
        draws = new JsonArray();
        Access.FONT.set(gui, tap);
        try { gui.drawScreen(x, y, mc.getRenderPartialTicks()); }
        finally { Access.FONT.set(gui, original); }
    }

    private final class PanelFont extends FontRenderer {
        private final FontRenderer original;
        private boolean pot;

        PanelFont(Minecraft mc, FontRenderer original) {
            super(mc.gameSettings, ASCII_FONT, mc.getTextureManager(), original.getUnicodeFlag());
            this.original = original;
        }

        @Override public int drawString(String value, float x, float y, int color, boolean shadow) {
            if ((x == 8 && y == 6) || (x == (pot ? 36 : 45) && (y == (pot ? 17 : 18) || y == 39))) {
                JsonObject draw = new JsonObject();
                draw.addProperty("text", value);
                draw.addProperty("x", (int) x);
                draw.addProperty("y", (int) y);
                draw.addProperty("font_width", original.getStringWidth(value));
                draws.add(draw);
            }
            return original.drawString(value, x, y, color, shadow);
        }

        @Override public int getStringWidth(String value) { return original.getStringWidth(value); }
        @Override public String trimStringToWidth(String value, int width, boolean reverse) {
            return original.trimStringToWidth(value, width, reverse);
        }
        @Override public List<String> listFormattedStringToWidth(String value, int width) {
            return original.listFormattedStringToWidth(value, width);
        }
    }

    private JsonObject row(String lane, GuiContainer gui, String screenshot) {
        JsonObject row = new JsonObject();
        row.addProperty("case", lane);
        row.addProperty("window_id", gui.inventorySlots.windowId);
        row.addProperty("screenshot", screenshot);
        rows.add(row);
        return row;
    }

    void panel(String lane, GuiContainer gui, int mb, String screenshot) {
        JsonObject row = row(lane, gui, screenshot);
        row.addProperty("painted_mb", mb);
        row.add("draws", draws);
    }

    void tankHover(String lane, GuiContainer gui, int clientMb, int serverMb, boolean shift,
                   List<String> text, String screenshot) {
        JsonObject row = row(lane, gui, screenshot);
        row.addProperty("painted_mb", clientMb);
        row.addProperty("server_mb", serverMb);
        row.addProperty("shift", shift);
        row.add("tooltip", strings(text));
    }

    void upgradeHover(int index, GuiContainer gui, List<String> text, String screenshot) {
        Slot slot = gui.inventorySlots.getSlot(index);
        JsonObject row = row("generator-slot-" + index, gui, screenshot);
        row.addProperty("slot", slot.slotNumber);
        row.addProperty("empty", !slot.getHasStack());
        row.add("tooltip", strings(text));
    }

    private static JsonArray strings(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    void write(Minecraft mc, String state, List<String> screenshots) throws Exception {
        JsonObject report = new JsonObject();
        report.addProperty("schema", SCHEMA);
        boolean pass = state.equals("PASS");
        report.addProperty("status", pass ? "PASS" : "FAIL");
        if (!pass) report.addProperty("error", state);
        report.addProperty("requested_locale", expectedLocale);
        report.addProperty("active_locale", activeLocale);
        report.addProperty("options_locale", mc.gameSettings.language);
        report.add("rows", rows);
        report.add("screenshots", strings(screenshots));
        Files.write(mc.mcDataDir.toPath().resolve("r58-machine-tank-text.json"),
                report.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }
}
