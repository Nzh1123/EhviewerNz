package com.hippo.ehviewer.translation

import com.hippo.ehviewer.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ApiRetryPolicyTest {
    private var now = 1_000L
    private val waits = mutableListOf<Long>()
    private fun policy() = ApiRetryPolicy(now = { now }, wait = { waits.add(it); now += it })
    private fun http(code: Int, retryAfter: String? = null) = ApiServiceFailure.http(code, retryAfter)

    private fun failing(vararg failures: ApiServiceFailure): Pair<Int, Any> = runBlocking {
        val policy = policy()
        var calls = 0
        val result = runCatching { policy.run { failures.getOrNull(calls++)?.let { throw it } ?: "done" } }
        calls to (result.exceptionOrNull() ?: result.getOrThrow())
    }

    @Test fun temporaryFailuresBackOffAndThenSucceed() {
        assertEquals(3 to "done", failing(http(503), http(429)))
        assertEquals(2, waits.size)
        assertTrue("$waits", waits[0] in 1_000L..1_500L && waits[1] in 2_000L..3_000L)
    }

    @Test fun requestedDelayReplacesAShorterBackoff() {
        assertEquals(2 to "done", failing(http(429, "20")))
        assertEquals(listOf(20_000L), waits)
    }

    @Test fun lastingFailuresAndExcessiveDelaysAreReportedAtOnce() {
        for (code in listOf(400, 401, 403, 404, 302)) assertEquals(1, failing(http(code)).first)
        val limited = failing(http(429, "3600"))
        assertEquals(1, limited.first)
        assertTrue(limited.second is ApiServiceFailure)
        assertTrue(waits.isEmpty())
    }

    @Test fun attemptsAreBoundedAndTheOriginalFailureSurvives() {
        val last = http(503)
        val (calls, result) = failing(http(500), http(502), last, http(504))
        assertEquals(3, calls)
        assertSame(last, result)
    }

    @Test fun oneLimitedPageHoldsTheRequestsOfTheOthers() = runBlocking {
        val policy = policy()
        var calls = 0
        policy.run { if (calls++ == 0) throw http(429, "7") }
        assertEquals(listOf(7_000L), waits)
        // Another page asks while the limit is still in force.
        now -= 3_000
        policy.run { }
        assertEquals(listOf(7_000L, 3_000L), waits)
    }

    @Test fun retryAfterAcceptsSecondsAndDatesOnly() {
        assertEquals(1_500L, ApiRetryPolicy.retryAfterMillis("1.5"))
        assertEquals(30_000L, ApiRetryPolicy.retryAfterMillis("Thu, 01 Jan 1970 00:01:00 GMT", 30_000))
        assertEquals(0L, ApiRetryPolicy.retryAfterMillis("Thu, 01 Jan 1970 00:01:00 GMT", 90_000))
        for (invalid in listOf(null, "", "soon", "-1", "NaN")) assertNull(ApiRetryPolicy.retryAfterMillis(invalid))
    }

    @Test fun onlyAccountAndAddressErrorsAreConfigurationProblems() {
        assertEquals(listOf(302, 401, 402, 403, 404),
            listOf(302, 400, 401, 402, 403, 404, 413, 422, 429, 500, 503).filter { http(it).configuration })
        assertEquals(R.string.translation_error_http, http(429).detail)
    }
}
