package com.hippo.ehviewer.download;

import org.junit.Test;
import static org.junit.Assert.*;

public class GalleryPageRangeTest {
    @Test public void printStyleInputIsFrozenSortedMergedAndDeduplicated() {
        GalleryPageRange range = GalleryPageRange.parse(" 25-，2,1,6-10,8, -2 ", 30);
        assertEquals("1-2,6-10,25-30", range.toString());
        assertEquals(13, range.size());
        assertEquals(30, range.totalPages);
        assertTrue(range.contains(0)); assertFalse(range.contains(2)); assertTrue(range.contains(29));
        assertArrayEquals(range.pages(), GalleryPageRange.parse(range.toString(), 30).pages());
    }
    @Test public void malformedAndOutOfBoundsRangesAreRejected() {
        for (String value : new String[]{"", " ", "0", "-", "5-2", "31", ",", "1-31", "1--3", "1-,-", "25--2",
                "31-", "1.5", "1-2-3", "a", "999999999999999999", "+1"}) {
            assertThrows(value, IllegalArgumentException.class, () -> GalleryPageRange.parse(value, 30));
        }
        assertThrows(IllegalArgumentException.class, () -> GalleryPageRange.parse("1", 0));
    }
    @Test public void usualSeparatorsDashesAndFullWidthInputAreAccepted() {
        for (String value : new String[]{"1,3,6-10", "1，3，6－10，", "1、3、6～10", "１ ３ ６—１０", "1;3；6~10",
                "1 3 6 - 10", "1,,3,6-10,", "\u30001\n3\n6–10"}) {
            assertEquals(value, "1,3,6-10", GalleryPageRange.parse(value, 30).toString());
        }
        assertEquals("1-5,25-30", GalleryPageRange.parse("-5 25-", 30).toString());
    }
    @Test public void listLabelDescribesTheRange() {
        assertEquals("1-3,10", GalleryPageRange.parse("1-3,10", 30).toShortString());
        assertEquals("1-3,10,…", GalleryPageRange.parse("1-3,10,20-25,28", 30).toShortString());
    }
    @Test public void rangesCombineAndCountTheirDifferences() {
        GalleryPageRange first = GalleryPageRange.parse("1-20", 30), second = GalleryPageRange.parse("15-25", 30);
        assertEquals("1-25", first.union(second).toString());
        assertSame(first, first.union(null));
        assertEquals(14, first.countMissingFrom(second));
        assertEquals(5, second.countMissingFrom(first));
        assertEquals(20, first.countMissingFrom(null));
        assertFalse(first.isFull());
        assertTrue(first.union(GalleryPageRange.parse("21-", 30)).isFull());
        assertEquals("1-30", GalleryPageRange.all(30).toString());
    }
    @Test public void changesSplitBothRangesWhereTheyDiffer() {
        GalleryPageRange from = GalleryPageRange.parse("1-12,20-25", 30), to = GalleryPageRange.parse("1-10,20-30", 30);
        assertEquals("KEPT 1-10,REMOVED 11-12,KEPT 20-25,ADDED 26-30", changes(from, to));
        assertEquals("ADDED 1-10,ADDED 20-30", changes(null, to));
        assertEquals("REMOVED 1-12,REMOVED 20-25", changes(from, null));
        assertEquals("REMOVED 3,ADDED 4", changes(GalleryPageRange.parse("3", 30), GalleryPageRange.parse("4", 30)));
        assertEquals("", changes(null, null));
    }
    private static String changes(GalleryPageRange from, GalleryPageRange to) {
        return GalleryPageRange.changes(from, to).stream().map(part -> part.change() + " " + part)
                .collect(java.util.stream.Collectors.joining(","));
    }
    @Test public void sourceMappingUsesExactImmediateNextThenPreviousWithFirstPageFallback() {
        int[] pages = {9, 10, 19, 29};
        assertEquals(0, GalleryPageRange.positionForSourcePage(9, pages));
        assertEquals(1, GalleryPageRange.positionForSourcePage(10, pages));
        assertEquals(2, GalleryPageRange.positionForSourcePage(18, pages));
        assertEquals(1, GalleryPageRange.positionForSourcePage(17, pages));
        assertEquals(3, GalleryPageRange.positionForSourcePage(30, pages));
        assertEquals(0, GalleryPageRange.positionForSourcePage(4, pages));
        assertEquals(-1, GalleryPageRange.positionForSourcePage(0, new int[0]));
    }
}
