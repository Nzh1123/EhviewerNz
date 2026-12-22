package com.hippo.ehviewer.translation

import org.junit.Assert.*
import org.junit.Test

class NativeMemoryPolicyTest {
    private val gib = 1024L * 1024 * 1024

    @Test fun smallerPhonesReleaseModelsBetweenStagesEvenInForeground() {
        assertFalse(NativeMemoryPolicy.canRetain(false, false, 4 * gib, 2 * gib, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetain(true, false, 8 * gib, 4 * gib, gib / 8))
        assertTrue(NativeMemoryPolicy.canRetain(false, false, 6 * gib, 2 * gib, gib / 8))
    }

    @Test fun imageModelsAloneNeedNoLargePhoneButStillFreeMemory() {
        assertTrue(NativeMemoryPolicy.canRetainImages(false, false, 2 * gib, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetainImages(true, false, 2 * gib, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetainImages(false, true, 2 * gib, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetainImages(false, false, gib / 4, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetainImages(false, false, gib, gib * 3 / 4))
    }

    @Test fun pageLimitFollowsTheScarcerMemoryButNeverReducesOrdinaryPages() {
        val mib = 1024L * 1024
        val roomy = NativeMemoryPolicy.pagePixelLimit(450 * mib, 3 * gib)
        assertTrue("A long strip of 1000 x 20000 fits", roomy > 20_000_000)
        assertTrue(NativeMemoryPolicy.pagePixelLimit(200 * mib, 3 * gib) < roomy)
        assertTrue(NativeMemoryPolicy.pagePixelLimit(450 * mib, 400 * mib) < roomy)
        for ((heap, system) in listOf(0L to 3 * gib, 450 * mib to 0L, -mib to -gib))
            assertEquals(4 * mib, NativeMemoryPolicy.pagePixelLimit(heap, system))
    }

    @Test fun largePhonesAlsoStopRetentionWhenSystemMemoryIsUnderPressure() {
        assertFalse(NativeMemoryPolicy.canRetain(false, true, 12 * gib, 4 * gib, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetain(false, false, 12 * gib, gib / 4, gib / 8))
        assertFalse(NativeMemoryPolicy.canRetain(false, false, 12 * gib, gib, gib * 3 / 4))
        assertFalse(NativeMemoryPolicy.canRetain(false, false, 0, 0, 0))
        assertTrue(NativeMemoryPolicy.canRetain(false, false, 12 * gib, 2 * gib, gib / 2))
    }
}
