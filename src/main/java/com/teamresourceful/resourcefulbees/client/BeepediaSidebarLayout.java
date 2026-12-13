package com.teamresourceful.resourcefulbees.client;

/** Layout of the 26.3 sidebar rows, independent of the selected detail. */
final class BeepediaSidebarLayout extends BeepediaScrollViewport {
    static final int CONTROL_GAP = 4, ROW_HEIGHT = 18;

    private int entries;

    BeepediaSidebarLayout(int left, int top, int width, int height) {
        super(left, top, width, height);
    }

    void setEntries(int entries) {
        this.entries = entries;
        setContentHeight(entries * ROW_HEIGHT);
    }

    boolean reveal(int index) {
        if (height <= 0 || index < 0 || index >= entries) return false;
        int row = index * ROW_HEIGHT;
        if (row < offset()) return setOffset(row);
        if (row + ROW_HEIGHT > offset() + height) return setOffset(row + ROW_HEIGHT - height);
        return false;
    }

    int rowWidth() { return viewWidth(); }
    int rowTop(int index) { return top + index * ROW_HEIGHT - offset(); }
    int firstRow() { return offset() / ROW_HEIGHT; }
    int endRow() { return height == 0 ? firstRow() : Math.min(entries, (offset() + height + ROW_HEIGHT - 1) / ROW_HEIGHT); }
}
