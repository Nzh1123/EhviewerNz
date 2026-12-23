package com.hippo.ehviewer.client;

import java.io.IOException;
import com.hippo.network.StatusCodeException;

/** Retry transport failures locally, without restarting successful sources. */
public final class SubscriptionRetry {
    private static final long FAILED_CHECK_DELAY_MS = 3L * 60L * 1000L;

    private SubscriptionRetry() {}
    public static long delayMillis(Exception error, int retries) {
        boolean transientFailure = error instanceof IOException;
        if (error instanceof StatusCodeException status) {
            transientFailure = isTransientStatus(status.getResponseCode());
        }
        return transientFailure && retries >= 0 && retries < 2 ? (retries == 0 ? 2000 : 5000) : -1;
    }
    /** Whether the same request may well succeed a little later. */
    public static boolean isTransient(Exception error) { return delayMillis(error, 0) >= 0; }

    /** Later automatic checks space out while the failure lasts, up to the ordinary interval. */
    static long nextCheckDelayMillis(int failedChecks, long interval) {
        return Math.min(interval, FAILED_CHECK_DELAY_MS << Math.max(0, Math.min(failedChecks - 1, 10)));
    }

    static boolean isTransientStatus(int code) {
        return code == 408 || code == 500 || code == 502 || code == 503 || code == 504;
    }
}
