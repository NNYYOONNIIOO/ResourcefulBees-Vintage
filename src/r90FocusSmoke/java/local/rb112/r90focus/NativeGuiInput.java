package local.rb112.r90focus;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

/** Queue seam from BeepediaSidebarChecks.BeeRowInput, extended to LWJGL 2 keyboard/wheel records. */
final class NativeGuiInput {
    private static final Field MOUSE = field(Mouse.class, "readBuffer");
    private static final Field KEYBOARD = field(Keyboard.class, "readBuffer");
    private static final Field HELD = field(Keyboard.class, "keyDownBuffer");

    static Field field(Class<?> type, String name) {
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            try {
                Field f = at.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new IllegalStateException(type.getName() + "." + name);
    }

    static void key(Minecraft mc, GuiScreen screen, int code, boolean shift) throws Exception {
        char ch = code == Keyboard.KEY_TAB ? '\t' : code == Keyboard.KEY_RETURN || code == Keyboard.KEY_NUMPADENTER
                ? '\r' : code == Keyboard.KEY_SPACE ? ' ' : '\0';
        ByteBuffer keys = ByteBuffer.allocate((shift ? 4 : 2) * Keyboard.EVENT_SIZE);
        long ns = System.nanoTime();
        if (shift) keyRecord(keys, Keyboard.KEY_LSHIFT, '\0', true, ns++);
        keyRecord(keys, code, ch, true, ns++);
        keyRecord(keys, code, '\0', false, ns++);
        if (shift) keyRecord(keys, Keyboard.KEY_LSHIFT, '\0', false, ns);
        keys.flip();
        dispatch(mc, screen, keys, ByteBuffer.allocate(0), shift);
    }

    static void pointer(Minecraft mc, GuiScreen screen, int x, int y, int wheel) throws Exception {
        R90FocusProbe.need(x >= 0 && x < screen.width && y >= 0 && y < screen.height, "pointer outside screen");
        long ns = System.nanoTime();
        ByteBuffer mouse = ByteBuffer.allocate((wheel == 0 ? 3 : 2) * Mouse.EVENT_SIZE);
        if (wheel == 0) {
            mouseRecord(mouse, screen, x, y, 0, true, 0, ns++);
            mouseRecord(mouse, screen, x, y, 0, false, 0, ns++);
        } else mouseRecord(mouse, screen, x, y, -1, false, wheel, ns++);
        // Leave the render pointer in the margin, not on the control whose keyboard focus is observed.
        mouseRecord(mouse, screen, 0, 0, -1, false, 0, ns);
        mouse.flip();
        dispatch(mc, screen, ByteBuffer.allocate(0), mouse, false);
    }

    private static void keyRecord(ByteBuffer out, int code, char ch, boolean down, long ns) {
        out.putInt(code).put((byte) (down ? 1 : 0)).putInt(ch).putLong(ns).put((byte) 0); // nonrepeat
    }

    private static void mouseRecord(ByteBuffer out, GuiScreen screen, int x, int y, int button, boolean down,
                                    int wheel, long ns) {
        out.put((byte) button).put((byte) (down ? 1 : 0)).putInt(2 * x + 1)
                .putInt(2 * (screen.height - 1 - y) + 1).putInt(wheel).putLong(ns);
    }

    private static void dispatch(Minecraft mc, GuiScreen screen, ByteBuffer keys, ByteBuffer mouse, boolean shift)
            throws Exception {
        R90FocusProbe.need(mc.currentScreen == screen && mc.isCallingFromMinecraftThread()
                && Mouse.isCreated() && !Mouse.isGrabbed() && Keyboard.isCreated(), "not a live ungrabbed GUI");
        R90FocusProbe.need(screen.width * 2 == mc.displayWidth && screen.height * 2 == mc.displayHeight,
                "unexpected pointer scale");
        ByteBuffer wasKeys = (ByteBuffer) KEYBOARD.get(null), wasMouse = (ByteBuffer) MOUSE.get(null);
        ByteBuffer held = (ByteBuffer) HELD.get(null);
        byte left = held.get(Keyboard.KEY_LSHIFT);
        R90FocusProbe.need(!wasKeys.hasRemaining() && !wasMouse.hasRemaining() && left == 0
                && !Keyboard.isKeyDown(Keyboard.KEY_RSHIFT) && !GuiScreen.isCtrlKeyDown() && !GuiScreen.isAltKeyDown(),
                "competing physical input; use the private desktop without typing");
        try {
            KEYBOARD.set(null, keys);
            MOUSE.set(null, mouse);
            // LWJGL gets physical held state in poll(), not in next(); scope the emulation to this batch.
            if (shift) held.put(Keyboard.KEY_LSHIFT, (byte) 1);
            screen.handleInput(); // The stock Forge Mouse.next()/Keyboard.next() and GUI event buses drain the queues.
            R90FocusProbe.need(!keys.hasRemaining() && !mouse.hasRemaining(), "undrained LWJGL input");
        } finally {
            held.put(Keyboard.KEY_LSHIFT, left);
            MOUSE.set(null, wasMouse);
            KEYBOARD.set(null, wasKeys);
        }
    }
}
