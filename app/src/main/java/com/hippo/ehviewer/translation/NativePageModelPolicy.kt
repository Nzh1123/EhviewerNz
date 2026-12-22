package com.hippo.ehviewer.translation

/** One page owns both native branches until they have joined. Visibility changes
 * affect residency at that boundary and scheduling on the following page.
 *
 * Without memory for all models only those of one stage stay loaded. They are replaced when another
 * stage begins, not when their own ends, so consecutive work of one stage loads them once. */
internal class NativePageModelPolicy(
    private val canRetain: () -> Boolean,
    private val releases: Map<Stage, () -> Unit>,
) {
    enum class Stage { RECOGNITION, LANGUAGE, REMOVAL }
    @Volatile private var parallel = false
    private var current: Stage? = null

    fun beginPage(): Boolean {
        parallel = canRetain()
        return parallel
    }

    /** Called on both sides of language inference as well: the reader can be hidden meanwhile. */
    @Synchronized fun enter(stage: Stage) {
        current = stage
        if (!parallel && !canRetain()) releaseOthers()
    }

    // Called only after translation and any started inpainting have returned.
    @Synchronized fun endPage() {
        parallel = false
        if (!canRetain()) releaseOthers()
    }

    private fun releaseOthers() {
        var failure: Throwable? = null
        for ((stage, release) in releases) if (stage != current)
            try { release() } catch (error: Throwable) { if (failure == null) failure = error }
        failure?.let { throw it }
    }
}
