package com.teamresourceful.resourcefulbees.client;

/** Pixel-scrolled Olympus-style viewport used by the sidebar and full-page details. */
class BeepediaScrollViewport {
    static final int SCROLL_WIDTH = 6;
    private static final int WHEEL_STEP = 10, SCROLL_MARGIN = 2;

    final int left, top, width, height;
    private int contentHeight, offset;

    BeepediaScrollViewport(int left, int top, int width, int height) {
        this.left = left;
        this.top = top;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
    }

    final void setContentHeight(int pixels) {
        contentHeight = Math.max(0, pixels);
        setOffset(offset);
    }

    final void reset() { offset = 0; }
    final int offset() { return offset; }

    final boolean setOffset(int pixels) {
        int next = Math.max(0, Math.min(pixels, contentHeight - height));
        if (next == offset) return false;
        offset = next;
        return true;
    }

    final boolean wheel(double detents) { return setOffset(offset - (int) (detents * WHEEL_STEP)); }

    final boolean drag(int deltaY) {
        if (!hasScrollbar()) return false;
        double travel = height - (double) height / contentHeight * height;
        return setOffset(offset + (int) (deltaY / travel * contentHeight));
    }

    final int bottom() { return top + height; }
    final boolean hasScrollbar() { return height > 0 && contentHeight > height; }
    final int viewWidth() { return Math.max(0, width - (hasScrollbar() ? SCROLL_WIDTH + 2 * SCROLL_MARGIN : 0)); }

    final int trackLeft() { return left + viewWidth() + SCROLL_MARGIN; }
    final int trackTop() { return top + SCROLL_MARGIN; }
    final int trackHeight() { return Math.max(0, height - 2 * SCROLL_MARGIN); }
    final int thumbTop() { return trackTop() + (int) ((float) offset / contentHeight * trackHeight()); }
    final int thumbHeight() { return Math.max(1, (int) (trackHeight() * ((float) trackHeight() / contentHeight)) + height - trackHeight()); }

    final boolean contains(int x, int y) { return x >= left && x < left + width && y >= top && y < bottom(); }
    final boolean containsContent(int x, int y) { return contains(x, y) && x < left + viewWidth(); }

    final boolean overScrollbar(int x, int y) {
        return hasScrollbar() && contains(x, y) && x >= trackLeft() && x <= left + width - SCROLL_MARGIN
                && y >= trackTop() && y <= trackTop() + trackHeight();
    }
}
