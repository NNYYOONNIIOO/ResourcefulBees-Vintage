package com.teamresourceful.resourcefulbees.client;

import org.junit.Test;

import static org.junit.Assert.*;

public class BeepediaScrollViewportTest {
    @Test public void theContentClipExcludesTheScrollbarAndFooter() {
        BeepediaScrollViewport pane = new BeepediaScrollViewport(81, 14, 125, 98);
        pane.setContentHeight(195);
        assertTrue(pane.hasScrollbar());
        assertEquals(115, pane.viewWidth());
        assertEquals(198, pane.trackLeft());
        assertTrue(pane.containsContent(195, 111));
        assertFalse(pane.containsContent(196, 111));
        assertFalse(pane.containsContent(195, 112));
        assertTrue(pane.overScrollbar(200, 50));
        assertFalse(pane.containsContent(200, 50));
        assertFalse(pane.overScrollbar(200, 112));
        assertTrue(pane.wheel(-1));
        assertEquals(10, pane.offset());
        assertTrue(pane.wheel(-100));
        assertEquals(97, pane.offset());
        assertFalse(pane.wheel(-1));
        assertTrue(pane.drag(-100));
        assertEquals(0, pane.offset());
    }

    @Test public void rebuildingContentClampsAnExistingOffsetWithoutRestoringItLater() {
        BeepediaScrollViewport pane = new BeepediaScrollViewport(81, 14, 125, 98);
        pane.setContentHeight(195);
        pane.wheel(-3);
        pane.setContentHeight(190);
        assertEquals(30, pane.offset());
        pane.setContentHeight(103);
        assertEquals(5, pane.offset());
        pane.setContentHeight(79);
        assertEquals(0, pane.offset());
        assertEquals(125, pane.viewWidth());
        assertFalse(pane.drag(10));
        pane.setContentHeight(195);
        assertEquals(0, pane.offset());
    }
}
