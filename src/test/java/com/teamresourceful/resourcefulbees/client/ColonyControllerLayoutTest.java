package com.teamresourceful.resourcefulbees.client;

import org.junit.Test;

import static com.teamresourceful.resourcefulbees.client.ColonyControllerLayout.*;
import static org.junit.Assert.*;

public class ColonyControllerLayoutTest {
    @Test public void fixedCanvasAndLegacyCompactViewport() {
        assertEquals(256, WIDTH);
        assertEquals(300, canvasHeight(384));
        assertEquals(220, contentHeight(300, 50, CONTENT_HEIGHT));
        assertEquals(42, contentHeight(300, 50, SELECTOR_HEIGHT));
        assertEquals(96, DETAILS_Y);
        assertEquals(174, contentHeight(300, DETAILS_Y, DETAILS_HEIGHT));
        assertEquals(236, canvasHeight(240));
        assertEquals(182, contentHeight(236, 50, CONTENT_HEIGHT));
        assertEquals(42, contentHeight(236, 50, SELECTOR_HEIGHT));
        assertEquals(136, contentHeight(236, DETAILS_Y, DETAILS_HEIGHT));
    }

    @Test public void fourRadioButtonsLeaveTwoPixelsBetweenTabs() {
        for (int i = 0; i < 4; ++i) {
            int x = 16 + 56 * i;
            assertEquals(x, tabX(i));
            assertEquals(i, tabAt(x, 25));
            assertEquals(i, tabAt(x + 53, 44));
            assertEquals(-1, tabAt(x + 54, 35));
            assertEquals(-1, tabAt(x + 55, 35));
            assertEquals(-1, tabAt(x, 24));
            assertEquals(-1, tabAt(x, 45));
        }
    }

    @Test public void fiveEntriesAlreadyNeedClippingAndAScrollbar() {
        assertEquals(23, popupOuterHeight(20));
        assertEquals(20, popupListHeight(20));
        assertEquals(83, popupOuterHeight(80));
        assertEquals(80, popupListHeight(80));
        assertEquals(100, popupOuterHeight(100));
        assertEquals(97, popupListHeight(100));
        assertEquals(96, popupListHeight(140));
        assertEquals(224, viewWidth(224, false));
        assertEquals(214, viewWidth(224, true));
        assertEquals(202, viewWidth(212, true));
        assertTrue(hit(219, 170, 18, 84, viewWidth(212, true), 96));
        assertFalse(hit(220, 170, 18, 84, viewWidth(212, true), 96));
        assertFalse(hit(219, 180, 18, 84, viewWidth(212, true), 96));
    }

    @Test public void selectorsAndPreferredAlignToTheirOwnButtons() {
        assertEquals(82, popupTop(62, 100, -42, 342));
        assertEquals(223, popupTop(203, 100, -42, 342));
        assertEquals(103, popupTop(203, 100, -2, 238));
        assertEquals(222, chevronX(16, 224));
        assertEquals(212, chevronX(16, 214));
    }

    @Test public void detailsAndContextListUseDistinctScrollbarBoundsAndThumbs() {
        assertEquals(232, barX(16, 224));
        assertFalse(overBar(232, 97, 16, 96, 224, 174, false));
        assertTrue(overBar(238, 98, 16, 96, 224, 174, false));
        assertTrue(overBar(232, 268, 16, 96, 224, 174, false));
        assertFalse(overBar(232, 269, 16, 96, 224, 174, false));
        assertEquals(170, trackHeight(174));
        assertEquals(146, thumbHeight(174, 203, false));
        assertEquals(24, thumbOffset(174, 203, 29, false));
        assertEquals(222, barX(18, 212));
        assertFalse(overBar(221, 100, 18, 84, 212, 96, true));
        assertTrue(overBar(222, 84, 18, 84, 212, 96, true));
        assertTrue(overBar(228, 179, 18, 84, 212, 96, true));
        assertFalse(overBar(228, 180, 18, 84, 212, 96, true));
        assertEquals(65, thumbHeight(96, 140, true));
        assertEquals(29, thumbOffset(96, 140, 44, true));
    }

    @Test public void wheelUsesTenPixelsAndDragUsesRelativeOrAbsolutePosition() {
        assertEquals(10, wheelOffset(0, -120));
        assertEquals(0, wheelOffset(10, 120));
        assertEquals(18, detailDrag(10, 1, 174, 203));
        assertEquals(2, detailDrag(10, -1, 174, 203));
        assertEquals(14, detailDrag(10, 1, 136, 203));
        assertEquals(10, detailDrag(10, 12, 136, 136));
        assertEquals(0, popupDrag(86, 84, 96, 140));
        assertEquals(22, popupDrag(132, 84, 96, 140));
        assertEquals(44, popupDrag(178, 84, 96, 140));
    }
}
