package com.hippo.ehviewer.translation.engine

import android.graphics.Bitmap
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

interface PageOcr : AutoCloseable {
    suspend fun recognize(page: Bitmap, lines: List<TextLine>)
    fun warmUp() {}
}

/** Each worker takes the next line as soon as it is free, so short lines never wait for a long one.
 * [beforeLine] may throw to abandon a page; at most one line per worker is then left to finish. */
suspend fun <T> recognizeLines(lines: List<T>, workers: Int, beforeLine: suspend () -> Unit,
                               recognize: suspend (T) -> Unit) = coroutineScope {
    val next = AtomicInteger()
    repeat(minOf(lines.size, workers.coerceAtLeast(1))) {
        launch {
            while (true) {
                ensureActive()
                beforeLine()
                recognize(lines.getOrNull(next.getAndIncrement()) ?: break)
            }
        }
    }
}
