package com.hippo.ehviewer.client.exception;

import static org.junit.Assert.*;
import org.junit.Test;

public class RateLimitedExceptionTest {
    private static final String BAN = "Your IP address has been temporarily banned for excessive pageloads which indicates "
            + "that you are using automated mirroring/harvesting software. The ban expires in ";

    private static RateLimitedException of(int code, String retryAfter, String body) {
        return RateLimitedException.of(code, retryAfter, body, () -> "limited");
    }

    @Test public void banNoticeKeepsTheSiteTextAndItsEnd() {
        RateLimitedException ban = of(200, null, BAN + "1 hour, 2 minutes and 3 seconds");
        assertEquals((3600 + 120 + 3) * 1000L, ban.retryAfterMillis);
        assertTrue(ban.getMessage().startsWith("Your IP address"));
        assertEquals(26 * 3600 * 1000L, of(200, null, BAN + "1 day and 2 hours").retryAfterMillis);
        // Without a readable end, wait for a while instead of retrying immediately.
        assertEquals(600_000L, of(200, null, "You are temporarily banned").retryAfterMillis);
    }

    @Test public void tooManyRequestsHonoursRetryAfter() {
        assertEquals(120_000L, of(429, "120", "<html></html>").retryAfterMillis);
        assertEquals("limited", of(429, null, "<html></html>").getMessage());
        assertEquals(600_000L, of(429, "Wed, 21 Oct 2026 07:28:00 GMT", null).retryAfterMillis);
        assertNotNull(of(509, null, null));
        assertNotNull(of(200, null, "Please wait a bit longer between each search."));
    }

    @Test public void otherFailuresAreNotLimits() {
        assertNull(of(503, "120", "<html>unavailable</html>"));
        assertNull(of(200, null, "<html>Just a moment...</html>"));
        assertNull(of(-1, null, null));
        // Page text further down may quote the notice.
        assertNull(of(200, null, "<html>" + "x".repeat(2000) + BAN));
    }

    @Test public void implausibleEndsAreBounded() {
        assertEquals(3 * 24 * 3600 * 1000L, of(429, "999999999", null).retryAfterMillis);
    }
}
