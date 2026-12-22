package com.hippo.ehviewer.translation.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderTest {
    private fun region(name: String, x: Float, y: Float, width: Float, height: Float, direction: String = "v") =
        TextRegion(listOf(TextLine(listOf(Pt(x, y), Pt(x + width, y), Pt(x + width, y + height), Pt(x, y + height)), 1f)
            .apply { text = name }), direction)

    private fun order(regions: List<TextRegion>, rightToLeft: Boolean = false): String {
        val sorted = ReadingOrder.sort(regions, rightToLeft)
        // The result cannot depend on the order in which detection found the bubbles.
        assertEquals(sorted, ReadingOrder.sort(regions.reversed(), rightToLeft))
        return sorted.joinToString("") { it.sourceText }
    }

    @Test fun verticalPageReadsEachRowFromTheRightEvenWhenTheLeftBubbleStartsHigher() {
        assertEquals("ABCD", order(listOf(region("B", 100f, 40f, 40f, 120f), region("A", 600f, 60f, 40f, 120f),
            region("D", 90f, 400f, 40f, 100f), region("C", 500f, 430f, 60f, 120f))))
    }

    @Test fun staggeredColumnsStayInRowsInsteadOfReadingAWholeSideFirst() {
        // Consecutive bubbles overlap a little, so no blank band separates the rows.
        assertEquals("ABCDE", order(listOf(region("A", 500f, 0f, 60f, 200f), region("B", 100f, 150f, 60f, 150f),
            region("C", 500f, 250f, 60f, 200f), region("D", 100f, 400f, 60f, 150f), region("E", 500f, 500f, 60f, 200f))))
    }

    @Test fun tallBubbleOnTheLeftFollowsTheStackedBubblesBesideIt() {
        assertEquals("ABCD", order(listOf(region("D", 50f, 20f, 60f, 600f), region("A", 400f, 40f, 60f, 100f),
            region("B", 460f, 200f, 60f, 100f), region("C", 380f, 350f, 60f, 100f))))
    }

    @Test fun horizontalPageFollowsTheGalleryDirection() {
        val row = listOf(region("L", 20f, 50f, 150f, 40f, "h"), region("R", 400f, 40f, 150f, 40f, "h"),
            region("N", 200f, 300f, 150f, 40f, "h"))
        assertEquals("LRN", order(row))
        assertEquals("RLN", order(row, rightToLeft = true))
    }

    @Test fun horizontalSoundEffectDoesNotReverseAVerticalPage() {
        assertEquals("ABS", order(listOf(region("S", 80f, 600f, 200f, 60f, "h"), region("B", 100f, 40f, 40f, 120f),
            region("A", 600f, 60f, 40f, 120f))))
    }
}
