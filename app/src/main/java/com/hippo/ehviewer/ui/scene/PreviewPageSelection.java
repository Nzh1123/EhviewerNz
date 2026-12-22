package com.hippo.ehviewer.ui.scene;

import com.hippo.ehviewer.download.GalleryPageRange;
import java.util.BitSet;

/** Zero-based gallery pages picked among the previews. */
final class PreviewPageSelection {
    private final BitSet pages = new BitSet();
    /** The page picked last, from which a long press extends the selection, or -1. */
    private int anchor = -1;

    void toggle(int page) {
        pages.flip(page);
        anchor = pages.get(page) ? page : -1;
    }

    /** Selects every page from the one picked last to this one, in either direction. */
    void selectThrough(int page) {
        int from = anchor >= 0 ? anchor : page;
        pages.set(Math.min(from, page), Math.max(from, page) + 1);
        anchor = page;
    }

    boolean contains(int page) { return pages.get(page); }

    int size() { return pages.cardinality(); }

    /** The selection as range input, such as "1-5,8". */
    String toInput() { return pages.isEmpty() ? "" : GalleryPageRange.of(pages, pages.length()).toString(); }
}
