package com.teamresourceful.resourcefulbees.client;

/** Logical screen geometry for the fixed 26.3 controller, independent of the legacy renderer. */
final class ColonyControllerLayout {
    static final int WIDTH = 256, HEIGHT = 300;
    static final int PANEL_X = 16, PANEL_Y = 50, PANEL_WIDTH = 224, CONTENT_HEIGHT = 220;
    static final int SELECTOR_HEIGHT = 42, DETAILS_Y = PANEL_Y + SELECTOR_HEIGHT + 4, DETAILS_HEIGHT = 174;
    static final int BUTTON_HEIGHT = 20, TEXT_HEIGHT = 9, GAP = 3;
    static final int TAB_COUNT = 4, TAB_Y = 25, TAB_WIDTH = (PANEL_WIDTH - 2 * (TAB_COUNT - 1)) / TAB_COUNT;
    static final int POPUP_WIDTH = 216, POPUP_MAX_HEIGHT = 100, POPUP_INSET = 2;
    static final int BAR_WIDTH = 6, BAR_MARGIN = 2;

    private ColonyControllerLayout() {}

    static int canvasHeight(int screenHeight) { return Math.min(HEIGHT, screenHeight - 4); }
    static int contentHeight(int canvasHeight, int y, int max) { return Math.max(0, Math.min(max, canvasHeight - y - 4)); }
    static int tabX(int tab) { return PANEL_X + tab * (TAB_WIDTH + 2); }

    static int tabAt(int x, int y) {
        for (int i = 0; i < TAB_COUNT; ++i) if (hit(x, y, tabX(i), TAB_Y, TAB_WIDTH, BUTTON_HEIGHT)) return i;
        return -1;
    }

    static boolean hit(int x, int y, int left, int top, int width, int height) {
        return x >= left && y >= top && x < left + width && y < top + height;
    }

    static int popupOuterHeight(int rowsHeight) { return Math.min(POPUP_MAX_HEIGHT, rowsHeight + 3); }

    static int popupListHeight(int rowsHeight) {
        return popupOuterHeight(rowsHeight) - 3 - (rowsHeight > POPUP_MAX_HEIGHT ? 1 : 0);
    }

    static int popupTop(int anchorY, int popupHeight, int screenTop, int screenBottom) {
        int below = anchorY + BUTTON_HEIGHT;
        // Olympus aligns below. Keep the whole list reachable when the legacy screen is too short.
        return below + popupHeight <= screenBottom ? below : Math.max(screenTop, anchorY - popupHeight);
    }

    static int viewWidth(int width, boolean overflowing) { return width - (overflowing ? BAR_WIDTH + 2 * BAR_MARGIN : 0); }

    static int barX(int x, int width) { return x + width - BAR_MARGIN - BAR_WIDTH; }
    static int trackHeight(int viewHeight) { return Math.max(0, viewHeight - 2 * BAR_MARGIN); }

    static boolean overBar(int mx, int my, int x, int y, int width, int height, boolean popup) {
        int left = barX(x, width);
        if (mx < left || mx > left + BAR_WIDTH) return false;
        // The layout's scrollbar is inset vertically; the context list captures the entire height.
        return popup ? my >= y && my < y + height : my >= y + BAR_MARGIN && my <= y + height - BAR_MARGIN;
    }

    static int thumbHeight(int height, int rowsHeight, boolean popup) {
        int track = trackHeight(height);
        return popup ? (int) (height / (double) rowsHeight * height) : (int) (track * (track / (float) rowsHeight)) + 2 * BAR_MARGIN;
    }

    static int thumbOffset(int height, int rowsHeight, int scroll, boolean popup) {
        float offset = scroll / (float) rowsHeight * trackHeight(height);
        return popup ? Math.round(offset) : (int) offset;
    }

    static int wheelOffset(int scroll, int wheel) {
        return scroll - wheel / 12; // LWJGL 2 uses 120 units per wheel notch; Olympus uses 10 logical px.
    }

    static int detailDrag(int scroll, int dy, int height, int rowsHeight) {
        if (height <= 0 || rowsHeight <= height) return scroll;
        double bar = height / (double) rowsHeight * height;
        return scroll + (int) (dy / (height - bar) * rowsHeight);
    }

    static int popupDrag(int pointerY, int top, int height, int rowsHeight) {
        double fraction = (pointerY - top - BAR_MARGIN) / (double) Math.max(1, trackHeight(height));
        return (int) (fraction * Math.max(0, rowsHeight - height));
    }

    static int chevronX(int buttonX, int buttonWidth) { return buttonX + buttonWidth - 18; }
}
