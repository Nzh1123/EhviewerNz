package com.hippo.ehviewer.translation

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.delay

/** Ride out rate limits and short outages. One policy serves all pages of a translator: a limit
 * applies to the account, so every request waits rather than only the one which was refused. */
internal class ApiRetryPolicy(
    private val attempts: Int = 3,
    private val firstDelayMillis: Long = 1_000,
    private val longestDelayMillis: Long = 60_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val resumeAt = AtomicLong(Long.MIN_VALUE)

    suspend fun <T> run(block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            while (true) {
                val until = resumeAt.get()
                val remaining = if (until == Long.MIN_VALUE) 0L else until - now()
                if (remaining <= 0) break
                wait(remaining)
            }
            try {
                return block()
            } catch (error: ApiServiceFailure) {
                val backoff = firstDelayMillis shl (attempt - 1)
                val pause = maxOf(error.retryAfterMillis ?: 0L, backoff + Random.nextLong(backoff / 2 + 1))
                // A service asking for more patience than this is a reason to stop, not to block the queue.
                if (!error.retryable || attempt++ >= attempts || pause > longestDelayMillis) throw error
                val until = now() + pause
                resumeAt.updateAndGet { maxOf(it, until) }
            }
        }
    }

    companion object {
        /** Seconds or an HTTP date. Anything else falls back to the ordinary backoff. */
        fun retryAfterMillis(header: String?, wallClock: Long = System.currentTimeMillis()): Long? {
            val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            value.toDoubleOrNull()?.let { seconds ->
                return if (seconds.isFinite() && seconds >= 0) (seconds * 1000).toLong() else null
            }
            return try {
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(value)
                    ?.let { (it.time - wallClock).coerceAtLeast(0) }
            } catch (_: ParseException) { null }
        }
    }
}
