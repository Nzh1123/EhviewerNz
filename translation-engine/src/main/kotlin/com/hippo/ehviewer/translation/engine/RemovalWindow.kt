package com.hippo.ehviewer.translation.engine

import kotlin.math.*

/** The part of a page restored by one inpainting pass, and the text boxes it writes back. The model
 * input is a fixed square, so a window no larger than necessary keeps the artwork sharp. */
internal class RemovalWindow(val left: Int, val top: Int, val width: Int, val height: Int, val boxes: List<IntArray>) {

    /** Shrink by area so screentones do not alias. A model pixel touching any hole is a hole: the
     * removed glyphs must not bleed into the surroundings the model continues. */
    fun sample(pixels: IntArray, holes: ByteArray, pageWidth: Int, side: Int, image: FloatArray, mask: FloatArray) {
        val columns = axis(width, side); val rows = axis(height, side)
        val cached = Array(2) { Row(side) }
        var latest = 0
        fun row(y: Int): Row = cached.firstOrNull { it.y == y } ?: run {
            latest = 1 - latest
            cached[latest].also { it.fill(pixels, holes, (top + y) * pageWidth + left, columns, y) }
        }
        val color = FloatArray(side * 3)
        val plane = side * side
        for (y in 0 until side) {
            color.fill(0f)
            val target = y * side
            for (x in 0 until side) mask[target + x] = 0f
            rows.each(y) { source, weight ->
                val row = row(source)
                for (i in color.indices) color[i] += weight * row.color[i]
                for (x in 0 until side) if (row.hole[x]) mask[target + x] = 1f
            }
            for (x in 0 until side) for (channel in 0..2) image[channel * plane + target + x] =
                if (mask[target + x] != 0f) 0f else color[channel * side + x] / 127.5f - 1f
        }
    }

    /** Replace only the masked pixels of this window's own boxes. */
    fun restore(pixels: IntArray, holes: ByteArray, pageWidth: Int, side: Int, image: FloatArray, mask: FloatArray,
                restored: FloatArray) {
        val plane = side * side
        // Known surroundings are exact in the input; the model only approximates them.
        for (i in 0 until plane) if (mask[i] == 0f)
            for (channel in 0..2) restored[channel * plane + i] = image[channel * plane + i]
        for (box in boxes) for (y in box[1] until box[3]) {
            val sy = ((y - top + .5f) * side / height - .5f).coerceIn(0f, side - 1f)
            val y0 = sy.toInt(); val y1 = min(side - 1, y0 + 1); val fy = sy - y0
            for (x in box[0] until box[2]) {
                val index = y * pageWidth + x
                if (holes[index].toInt() == 0) continue
                val sx = ((x - left + .5f) * side / width - .5f).coerceIn(0f, side - 1f)
                val x0 = sx.toInt(); val x1 = min(side - 1, x0 + 1); val fx = sx - x0
                var color = 255
                for (channel in 0..2) {
                    val base = channel * plane
                    val upper = restored[base + y0 * side + x0] * (1 - fx) + restored[base + y0 * side + x1] * fx
                    val lower = restored[base + y1 * side + x0] * (1 - fx) + restored[base + y1 * side + x1] * fx
                    color = (color shl 8) or
                        ((upper * (1 - fy) + lower * fy + 1) * 127.5f).roundToInt().coerceIn(0, 255)
                }
                pixels[index] = color
            }
        }
    }

    private class Row(side: Int) {
        var y = -1
        val color = FloatArray(side * 3)
        val hole = BooleanArray(side)
        fun fill(pixels: IntArray, holes: ByteArray, offset: Int, columns: Axis, y: Int) {
            this.y = y
            color.fill(0f); hole.fill(false)
            for (x in hole.indices) columns.each(x) { source, weight ->
                val pixel = pixels[offset + source]
                color[x] += weight * ((pixel ushr 16) and 255)
                color[hole.size + x] += weight * ((pixel ushr 8) and 255)
                color[2 * hole.size + x] += weight * (pixel and 255)
                if (holes[offset + source].toInt() != 0) hole[x] = true
            }
        }
    }

    /** Source pixels and weights of each model pixel along one axis. */
    private class Axis(val first: IntArray, val weights: Array<FloatArray>) {
        inline fun each(index: Int, block: (Int, Float) -> Unit) {
            val row = weights[index]
            for (tap in row.indices) block(first[index] + tap, row[tap])
        }
    }

    companion object {
        private const val CONTEXT = 64

        private fun axis(length: Int, side: Int): Axis {
            val scale = length.toDouble() / side
            val first = IntArray(side)
            return Axis(first, Array(side) { index ->
                if (scale > 1) {
                    val start = index * scale; val end = min(length.toDouble(), start + scale)
                    first[index] = start.toInt()
                    val last = min(length, ceil(end - 1e-6).toInt())
                    FloatArray(max(1, last - first[index])) { tap ->
                        val pixel = first[index] + tap
                        ((min(end, pixel + 1.0) - max(start, pixel.toDouble())) / scale).toFloat()
                    }
                } else {
                    val center = ((index + .5) * scale - .5).coerceIn(0.0, length - 1.0)
                    first[index] = center.toInt()
                    val fraction = (center - first[index]).toFloat()
                    if (fraction == 0f) floatArrayOf(1f) else floatArrayOf(1 - fraction, fraction)
                }
            })
        }

        /** Boxes are left, top, right, bottom and already include the brush. An ordinary page needs
         * one pass. A long strip gets several, each shrunk no more than an ordinary page. */
        fun plan(boxes: List<IntArray>, pageWidth: Int, pageHeight: Int, side: Int): List<RemovalWindow> {
            val used = boxes.filter { it[2] > it[0] && it[3] > it[1] }
            if (used.isEmpty()) return emptyList()
            val short = min(pageWidth, pageHeight); val long = max(pageWidth, pageHeight)
            if (long <= short * 2.5f) return listOf(around(used, pageWidth, pageHeight, side))
            val axis = if (pageHeight >= pageWidth) 1 else 0
            val length = max(side * 5 / 2, (short * 3L / 2).coerceAtMost(long.toLong()).toInt()) - 2 * CONTEXT
            val groups = ArrayList<MutableList<IntArray>>()
            for (box in used.sortedBy { it[axis] }) {
                val group = groups.lastOrNull()
                if (group != null && max(group.maxOf { it[axis + 2] }, box[axis + 2]) - group.first()[axis] <= length) group.add(box)
                else groups.add(mutableListOf(box))
            }
            return groups.map { around(it, pageWidth, pageHeight, side) }
        }

        private fun around(boxes: List<IntArray>, pageWidth: Int, pageHeight: Int, side: Int): RemovalWindow {
            val left = boxes.minOf { it[0] }; val top = boxes.minOf { it[1] }
            val right = boxes.maxOf { it[2] }; val bottom = boxes.maxOf { it[3] }
            // Extra surroundings are free until they would shrink the artwork.
            val edge = max(side, max(right - left, bottom - top) + 2 * CONTEXT)
            val width = min(edge, pageWidth); val height = min(edge, pageHeight)
            return RemovalWindow(((left + right - width) / 2).coerceIn(0, pageWidth - width),
                ((top + bottom - height) / 2).coerceIn(0, pageHeight - height), width, height, boxes)
        }
    }
}
