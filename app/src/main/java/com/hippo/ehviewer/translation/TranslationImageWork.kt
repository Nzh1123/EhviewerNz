package com.hippo.ehviewer.translation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** API calls retain their page through rendering and publication. Reserve before decoding,
 * including while the page is waiting for OCR. One oversized page may run alone. */
internal class TranslationImageBudget(private val available: () -> Long) {
    private val changed = MutableStateFlow(0L)
    private var reserved = 0L

    suspend fun reserve(width: Int, height: Int): Long {
        require(width > 0 && height > 0)
        // ARGB source, mask, cleaned and rendered images plus full-size scratch pixels.
        val cost = (width.toLong() * height).coerceAtMost(Long.MAX_VALUE / 20) * 20
        while (true) {
            ensureTranslationImageRelevant()
            val revision = changed.value
            val limit = available()
            synchronized(this) {
                if (reserved == 0L || cost <= limit - reserved) {
                    reserved += cost
                    return cost
                }
            }
            changed.first { it != revision }
        }
    }

    @Synchronized fun release(bytes: Long) {
        require(bytes in 1..reserved)
        reserved -= bytes
        changed.value++
    }
}

/** Native calls finish before releasing their images; obsolete waiters never enter JNI. */
internal class TranslationImageWork {
    private val lock = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = lock.withLock {
        ensureTranslationImageRelevant()
        block()
    }
}

/** Also bounds the OCR left after a page is superseded, which checks this before every line. */
internal suspend fun ensureTranslationImageRelevant() {
    currentCoroutineContext().ensureActive()
    currentCoroutineContext()[TranslationPageRequest]?.ensureRelevant()
}
