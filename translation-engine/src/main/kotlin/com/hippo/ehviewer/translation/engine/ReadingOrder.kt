package com.hippo.ehviewer.translation.engine

import kotlin.math.max
import kotlin.math.min

/** Number bubbles the way a reader meets them. Detection returns them by their topmost pixel, so a
 * right-to-left page could otherwise present an answer to the language model before its question. */
internal object ReadingOrder {
    /** Vertical text always reads right to left; horizontal pages follow the gallery's convention. */
    fun sort(regions: List<TextRegion>, horizontalRightToLeft: Boolean): List<TextRegion> {
        if (regions.size < 2) return regions
        val rightToLeft = horizontalRightToLeft || regions.count { it.direction == "v" } * 2 > regions.size
        val remaining = regions.toMutableList()
        return List(regions.size) { next(remaining, rightToLeft).also(remaining::remove) }
    }

    /** Take the topmost bubble unless others in its row come first; those are ordered the same way. */
    private fun next(candidates: List<TextRegion>, rightToLeft: Boolean): TextRegion {
        var row = candidates
        while (true) {
            val top = row.minBy { it.y0 }
            row = row.filter { sameRow(it, top) && if (rightToLeft) center(it) > center(top) else center(it) < center(top) }
            if (row.isEmpty()) return top
        }
    }

    private fun center(region: TextRegion) = (region.x0 + region.x1) / 2

    private fun sameRow(a: TextRegion, b: TextRegion): Boolean =
        (min(a.y1, b.y1) - max(a.y0, b.y0)) * 2 >= min(a.y1 - a.y0, b.y1 - b.y0)
}
