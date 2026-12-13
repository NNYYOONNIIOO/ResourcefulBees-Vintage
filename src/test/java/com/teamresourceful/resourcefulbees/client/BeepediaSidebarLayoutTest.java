package com.teamresourceful.resourcefulbees.client;

import org.junit.Test;

import static org.junit.Assert.*;

public class BeepediaSidebarLayoutTest {
    @Test public void fixedViewportFitsElevenRowsIncludingThePartialLastRow() {
        BeepediaSidebarLayout list = results(30);
        assertEquals(124, list.rowTop(0));
        assertEquals(312, list.bottom());
        assertEquals(11, list.endRow());
        assertEquals(130, list.rowWidth());
        assertTrue(list.contains(14, 124));
        assertFalse(list.contains(14, 123));
        assertFalse(list.contains(14, 312));
        assertFalse(list.contains(154, 125));
        assertTrue(list.overScrollbar(146, 126));
        assertTrue(list.overScrollbar(152, 310));
        assertFalse(list.overScrollbar(145, 126));
        assertFalse(list.overScrollbar(152, 311));
        assertEquals(126, list.thumbTop());
        assertEquals(66, list.thumbHeight());
    }

    @Test public void wheelAndRelativeDragUsePixelOffsetsRatherThanWholeRows() {
        BeepediaSidebarLayout list = results(30);
        assertTrue(list.wheel(-.4));
        assertEquals(120, list.rowTop(0));
        assertTrue(list.wheel(.2));
        assertEquals(122, list.rowTop(0));
        assertTrue(list.wheel(-1));
        assertEquals(112, list.rowTop(0));
        assertTrue(list.drag(20));
        assertEquals(24, list.rowTop(0));
        list.wheel(-999);
        assertEquals(19, list.firstRow());
        assertEquals(30, list.endRow());
        assertEquals(list.bottom(), list.rowTop(29) + 18);
        assertFalse(list.wheel(-1));
    }

    @Test public void resultRebuildPreservesThenClampsButClosingOverlayResets() {
        BeepediaSidebarLayout list = results(30);
        list.wheel(-6);
        list.setEntries(19);
        assertEquals(64, list.rowTop(0));
        list.setEntries(12);
        assertEquals(96, list.rowTop(0));
        list.setEntries(3);
        assertEquals(124, list.rowTop(0));
        assertEquals(140, list.rowWidth());
        assertFalse(list.hasScrollbar());
        list.setEntries(30);
        assertTrue(list.reveal(10));
        assertEquals(294, list.rowTop(10));
        assertTrue(list.reveal(0));
        assertEquals(124, list.rowTop(0));
        list.wheel(-10);
        list.reset();
        assertEquals(0, list.firstRow());
    }

    private static BeepediaSidebarLayout results(int rows) {
        BeepediaSidebarLayout list = new BeepediaSidebarLayout(14, 124, 140, 188);
        list.setEntries(rows);
        return list;
    }
}
