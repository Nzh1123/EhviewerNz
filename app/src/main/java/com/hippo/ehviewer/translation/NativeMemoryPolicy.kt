package com.hippo.ehviewer.translation

import android.app.ActivityManager
import android.content.Context

/** Keeping models between pages is an optional speed optimization, with or without a GGUF beside them. */
internal class NativeMemoryPolicy(context: Context) {
    private val manager = context.getSystemService(ActivityManager::class.java)

    fun apiImageBudget(): Long {
        val manager = manager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        if (manager.isLowRamDevice || info.lowMemory) return 0L
        val heap = Runtime.getRuntime()
        val headroom = heap.maxMemory() - (heap.totalMemory() - heap.freeMemory())
        return minOf(384 * MIB, (info.availMem - info.threshold).coerceAtLeast(0) / 5,
            headroom.coerceAtLeast(0) * 2)
    }

    /** The largest page to process at its own resolution. */
    fun pagePixelLimit(): Long {
        val manager = manager ?: return Long.MAX_VALUE
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val heap = Runtime.getRuntime()
        return pagePixelLimit(heap.maxMemory() - (heap.totalMemory() - heap.freeMemory()),
            if (info.lowMemory) 0L else info.availMem - info.threshold)
    }

    fun canRetain(): Boolean {
        val manager = manager ?: return false
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return canRetain(manager.isLowRamDevice, info.lowMemory, info.totalMem, info.availMem, info.threshold)
    }

    /** The API and ML Kit engines only keep the image models, a quarter of the size of a GGUF. */
    fun canRetainImages(): Boolean {
        val manager = manager ?: return false
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return canRetainImages(manager.isLowRamDevice, info.lowMemory, info.availMem, info.threshold)
    }

    companion object {
        private const val MIB = 1024L * 1024L

        // Ordinary pages always keep their resolution; a failed allocation is still handled.
        private const val ORDINARY_PAGE = 4L * 1024 * 1024

        /** Text removal holds an ARGB copy and up to five byte masks on the heap. Source, mask, cleaned
         * and rendered bitmaps and the encoder's copy are native. Leave half of that to the reader. */
        internal fun pagePixelLimit(heapHeadroom: Long, systemHeadroom: Long): Long =
            minOf((heapHeadroom - 32 * MIB) / 4 * 3 / 9, systemHeadroom / 2 / 24).coerceAtLeast(ORDINARY_PAGE)

        // A conservative retention heuristic, not a GGUF admission limit.
        // 5 GiB reported by Android admits typical 6 GB phones; smaller devices
        // use the existing sequential stage policy even while the reader is open.
        internal fun canRetain(lowRam: Boolean, lowMemory: Boolean, total: Long, available: Long,
                               threshold: Long): Boolean =
            total >= 5 * 1024 * MIB && canRetainImages(lowRam, lowMemory, available, threshold)

        internal fun canRetainImages(lowRam: Boolean, lowMemory: Boolean, available: Long, threshold: Long): Boolean =
            !lowRam && !lowMemory && available >= 512 * MIB && available / 2 >= threshold
    }
}
