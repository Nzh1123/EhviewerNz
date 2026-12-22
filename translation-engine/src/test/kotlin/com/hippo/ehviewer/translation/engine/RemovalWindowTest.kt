package com.hippo.ehviewer.translation.engine

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class RemovalWindowTest {
    private fun box(x: Int, y: Int, width: Int, height: Int) = intArrayOf(x, y, x + width, y + height)

    private fun assertCovers(windows: List<RemovalWindow>, boxes: List<IntArray>, width: Int, height: Int) {
        assertEquals(boxes.size, windows.sumOf { it.boxes.size })
        for (window in windows) {
            assertTrue(window.left >= 0 && window.top >= 0 && window.left + window.width <= width && window.top + window.height <= height)
            for (box in window.boxes) assertTrue(box[0] >= window.left && box[1] >= window.top &&
                box[2] <= window.left + window.width && box[3] <= window.top + window.height)
        }
    }

    @Test fun ordinaryPageUsesOnePassAroundItsTextAndNeverEnlargesSmallAreas() {
        val single = listOf(box(1000, 1500, 90, 200))
        val window = RemovalWindow.plan(single, 1280, 1800, 768).single()
        assertCovers(listOf(window), single, 1280, 1800)
        assertEquals("One small caption keeps its original resolution", 768 to 768, window.width to window.height)
        val spread = listOf(box(10, 20, 90, 200), box(1100, 1500, 90, 200))
        val whole = RemovalWindow.plan(spread, 1280, 1800, 768)
        assertCovers(whole, spread, 1280, 1800)
        assertEquals("Spread text must not multiply inference", 1, whole.size)
        assertTrue(RemovalWindow.plan(listOf(box(5, 5, 0, 9)), 1280, 1800, 768).isEmpty())
    }

    @Test fun longStripStaysAsSharpAsAnOrdinaryPageInEitherDirection() {
        val boxes = List(20) { box(100, 200 + it * 580, 300, 200) }
        val vertical = RemovalWindow.plan(boxes.reversed(), 800, 12000, 768)
        assertCovers(vertical, boxes, 800, 12000)
        assertTrue(vertical.all { max(it.width, it.height) <= 768 * 5 / 2 })
        assertTrue("Passes stay bounded by the strip length", vertical.size <= 8)
        val sideways = boxes.map { intArrayOf(it[1], it[0], it[3], it[2]) }
        assertEquals(vertical.map { it.top to it.height },
            RemovalWindow.plan(sideways, 12000, 800, 768).map { it.left to it.width })
        val far = listOf(box(100, 100, 300, 200), box(100, 11000, 300, 200))
        assertEquals(2, RemovalWindow.plan(far, 800, 12000, 768).size)
        val huge = listOf(box(0, 100, 800, 5000))
        assertCovers(RemovalWindow.plan(huge, 800, 12000, 768), huge, 800, 12000)
    }

    /** An ideal model returns the original artwork, so any difference comes from resampling. */
    private fun roundTrip(width: Int, height: Int, side: Int, art: (Int, Int) -> Int, hole: IntArray): Int {
        val original = IntArray(width * height) { art(it % width, it / width) }
        val holes = ByteArray(original.size)
        val pixels = original.copyOf()
        for (y in hole[1] until hole[3]) for (x in hole[0] until hole[2]) {
            holes[y * width + x] = 1
            pixels[y * width + x] = 0xff00ff00.toInt() // A removed glyph must never leak out.
        }
        val snapshot = pixels.copyOf()
        val window = RemovalWindow.plan(listOf(hole), width, height, side).single()
        val image = FloatArray(side * side * 3); val mask = FloatArray(side * side)
        window.sample(pixels, holes, width, side, image, mask)
        assertTrue(mask.any { it == 1f } && mask.any { it == 0f })
        for (i in mask.indices) if (mask[i] == 0f) assertEquals("Glyph color leaked into the surroundings",
            image[i], image[side * side + i], .02f) else assertEquals(0f, image[i], 0f)
        val restored = FloatArray(image.size)
        window.sample(original, ByteArray(holes.size), width, side, restored, FloatArray(mask.size))
        window.restore(pixels, holes, width, side, image, mask, restored)
        var error = 0
        for (i in pixels.indices) if (holes[i].toInt() == 0) assertEquals(snapshot[i], pixels[i])
            else for (shift in listOf(16, 8, 0))
                error = max(error, abs(((pixels[i] ushr shift) and 255) - ((original[i] ushr shift) and 255)))
        return error
    }

    private fun gray(value: Int) = (255 shl 24) or (value shl 16) or (value shl 8) or value

    @Test fun resamplingRestoresArtworkWithoutLeakingTheRemovedGlyph() {
        val gradient = { x: Int, y: Int -> gray((x + y) % 512 / 2) }
        assertEquals("Same size is exact", 0, roundTrip(64, 64, 64, { x, y -> gray((x * 7 + y * 13) and 255) }, box(20, 20, 9, 9)))
        assertTrue(roundTrip(150, 200, 64, gradient, box(60, 80, 20, 30)) <= 4)
        assertTrue(roundTrip(40, 50, 64, gradient, box(10, 15, 12, 12)) <= 3)
        assertEquals(0, roundTrip(90, 200, 32, { _, _ -> gray(180) }, box(0, 0, 20, 30)))
    }

    @Test fun stripeDetailSurvivesOnALongStrip() {
        // The former whole-page square shrank this strip 12.5 times vertically and lost the pattern.
        val stripes = { _: Int, y: Int -> gray(if (y / 12 % 2 == 0) 255 else 0) }
        val width = 100; val height = 1600; val side = 128
        val window = RemovalWindow.plan(listOf(box(20, 800, 30, 40)), width, height, side).single()
        assertTrue(window.height <= 168)
        val original = IntArray(width * height) { stripes(it % width, it / width) }
        val pixels = original.copyOf(); val holes = ByteArray(pixels.size)
        for (y in 800 until 840) for (x in 20 until 50) holes[y * width + x] = 1
        val restored = FloatArray(side * side * 3)
        window.sample(original, ByteArray(holes.size), width, side, restored, FloatArray(side * side))
        val image = restored.copyOf(); val mask = FloatArray(side * side) { 1f }
        window.restore(pixels, holes, width, side, image, mask, restored)
        // Stripe centers keep black and white apart.
        for (y in 810 until 840 step 12) assertEquals(original[y * width + 30] and 255, pixels[y * width + 30] and 255)
    }
}
