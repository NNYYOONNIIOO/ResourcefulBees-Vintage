package net.minecraft.client.gui;

import java.util.ArrayList;
import java.util.List;

/** Link target for the unchanged SRG FFD SignTextRendering.draw. Never loads Game/GL. */
public final class FontRenderer {
    final List<int[]> calls = new ArrayList<>();

    public int func_78276_b(String text, int x, int y, int argb) {
        if (!text.equals("SIDE")) throw new AssertionError("Unexpected text: " + text);
        calls.add(new int[]{x, y, argb});
        return 0;
    }
}
