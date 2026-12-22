package com.hippo.ehviewer.ui.scene;

import org.junit.Test;
import static org.junit.Assert.*;

public class PreviewPageSelectionTest {
    private final PreviewPageSelection selection = new PreviewPageSelection();

    @Test public void tappingTogglesSinglePages() {
        assertEquals("", selection.toInput());
        selection.toggle(0); selection.toggle(4); selection.toggle(2); selection.toggle(4);
        assertEquals("1,3", selection.toInput());
        assertEquals(2, selection.size());
        assertTrue(selection.contains(2)); assertFalse(selection.contains(4));
    }

    @Test public void longPressExtendsFromTheLastPickedPageInEitherDirection() {
        selection.toggle(9);
        selection.selectThrough(19);
        assertEquals("10-20", selection.toInput());
        selection.toggle(39);
        selection.selectThrough(34);
        assertEquals("10-20,35-40", selection.toInput());
    }

    @Test public void longPressWithoutAnAnchorSelectsOnlyThatPage() {
        selection.selectThrough(5);
        assertEquals("6", selection.toInput());
        selection.toggle(5); // Removing the page must not leave it as the anchor.
        selection.selectThrough(8);
        assertEquals("9", selection.toInput());
    }
}
