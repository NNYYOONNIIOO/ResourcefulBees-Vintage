package local.rb112.colonyverticalfocus;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.settings.KeyModifier;
import org.lwjgl.input.Keyboard;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.BooleanSupplier;

/** The same scenario drives the loaded stock screen and the offline SRG-screen check. */
final class RouteKeys {
    private final GuiColonyController screen;
    private final Method key;
    private final Field focus, picker;
    private final Field scroll, height, content, gap, rows;
    private final Object panel;
    private final Witness witness;
    private final Runnable guard;

    interface Witness { void row(Object... values); }

    RouteKeys(GuiColonyController screen, Witness witness, Runnable guard) throws ReflectiveOperationException {
        this.screen = screen;
        this.witness = witness;
        this.guard = guard;
        Class<?> gui = GuiColonyController.class;
        key = gui.getDeclaredMethod("func_73869_a", char.class, int.class);
        key.setAccessible(true);
        focus = field(gui, "focus");
        picker = field(gui, "openPicker");
        panel = field(gui, "routes").get(screen);
        Class<?> type = panel.getClass();
        scroll = field(type, "scroll");
        height = field(type, "height");
        content = field(type, "contentHeight");
        gap = field(type, "gap");
        rows = field(type, "rows");
    }

    int focus() throws IllegalAccessException { return focus.getInt(screen); }

    void press(int code) throws ReflectiveOperationException {
        key.invoke(screen, code == Keyboard.KEY_TAB ? '\t' : code == Keyboard.KEY_RETURN ? '\r' : '\0', code);
    }

    void exercise() throws ReflectiveOperationException {
        guard.run();
        int view = height.getInt(panel), total = content.getInt(panel);
        witness.row("panel", view, total, scroll.getInt(panel));
        require(focus() == 1 && picker.get(screen) == null && view == 136 && total == 203 && scroll.getInt(panel) == 0,
                "expected a fresh short Routes tab with a genuinely scrolling detail viewport");
        int start = 0, buttons = 0;
        for (Object row : (List<?>) rows.get(panel)) {
            int id = field(row.getClass(), "id").getInt(row), size = field(row.getClass(), "height").getInt(row);
            if (id >= 0) {
                require(id == 4 + buttons && field(row.getClass(), "pressed").get(row) != null,
                        "unexpected actionable row in the live detail panel: " + id);
                witness.row("row", id, start, size);
                ++buttons;
            }
            start += size + gap.getInt(panel);
        }
        require(buttons == 6 && start - gap.getInt(panel) == total, "incomplete route rows");

        step("first-tab", Keyboard.KEY_LEFT, 0, 0);
        for (int tab = 0; tab < 4; ++tab) {
            if (tab != 0) step("next-tab-" + tab, Keyboard.KEY_TAB, tab, 0);
            step("top-up-" + tab, Keyboard.KEY_UP, tab, 0);
        }
        step("enter-summary", Keyboard.KEY_DOWN, 12, 0);
        int[] offsets = {0, 0, 2, 23, 44, 67};
        for (int i = 0; i < offsets.length; ++i) step("detail-down-" + (i + 4), Keyboard.KEY_DOWN, i + 4, offsets[i]);
        step("bottom-down", Keyboard.KEY_DOWN, 9, 67);
        step("detail-up", Keyboard.KEY_UP, 8, 67);
        step("return-bottom", Keyboard.KEY_DOWN, 9, 67);
        step("wrap-tab", Keyboard.KEY_TAB, 0, 67);
        step("wrapped-top-up", Keyboard.KEY_UP, 0, 67);

        int[] order = {1, 2, 3, 12, 4, 5, 6, 7, 8, 9};
        for (int i = 0; i < 4; ++i) step("to-picker-" + order[i], Keyboard.KEY_TAB, order[i], 67);
        step("picker-open", Keyboard.KEY_RETURN, -1, 67, "ROUTE");
        step("picker-escape", Keyboard.KEY_ESCAPE, -1, 67);
        step("unfocused-up", Keyboard.KEY_UP, -1, 67);
        step("unfocused-down", Keyboard.KEY_DOWN, -1, 67);
        step("tab-reacquires", Keyboard.KEY_TAB, 0, 67);
        for (int id : order) step("to-final-" + id, Keyboard.KEY_TAB, id, 67);
    }

    private void step(String label, int code, int expectedFocus, int expectedScroll) throws ReflectiveOperationException {
        step(label, code, expectedFocus, expectedScroll, "-");
    }

    private void step(String label, int code, int expectedFocus, int expectedScroll, String expectedPicker)
            throws ReflectiveOperationException {
        int before = focus(), at = scroll.getInt(panel);
        press(code);
        int after = focus(), next = scroll.getInt(panel);
        Object popup = picker.get(screen);
        String actualPicker = popup == null ? "-" : ((Enum<?>) popup).name();
        witness.row("key", label, code, before, after, at, next, actualPicker);
        require(after == expectedFocus && next == expectedScroll && actualPicker.equals(expectedPicker),
                label + " wrong focus/scroll/picker: " + after + "/" + next + "/" + actualPicker);
        guard.run();
    }

    void reboundDown(KeyBinding binding, BooleanSupplier closed) throws ReflectiveOperationException {
        guard.run();
        int before = focus(), at = scroll.getInt(panel);
        require(before == 9 && at == 67 && binding.getKeyModifier() == KeyModifier.NONE
                && binding.isActiveAndMatches(Keyboard.KEY_E), "not at Delete Route with the original Inventory binding");
        binding.setKeyModifierAndCode(KeyModifier.NONE, Keyboard.KEY_DOWN);
        try {
            KeyBinding.resetKeyBindingArrayAndHash();
            require(binding.isActiveAndMatches(Keyboard.KEY_DOWN), "Inventory rebind is not active in the GUI");
            press(Keyboard.KEY_DOWN);
            int after = focus(), next = scroll.getInt(panel);
            boolean requested = closed.getAsBoolean();
            witness.row("rebind", binding.getKeyCode(), before, after, at, next, requested);
            require(after == before && next == at && requested, "rebound Down must retain focus/scroll and reach native close");
        } finally {
            binding.setKeyModifierAndCode(KeyModifier.NONE, Keyboard.KEY_E);
            KeyBinding.resetKeyBindingArrayAndHash();
        }
    }

    static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
