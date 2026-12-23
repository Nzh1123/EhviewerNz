package com.hippo.ehviewer.client.exception;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The site refuses more page loads from this address. Requests sent meanwhile only prolong that. */
public class RateLimitedException extends EhException {
    private static final long DEFAULT_WAIT_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long MAX_WAIT_MS = TimeUnit.DAYS.toMillis(3);
    private static final Pattern BAN_TIME = Pattern.compile("(\\d{1,4}) (day|hour|minute|second)");

    public final long retryAfterMillis;

    public RateLimitedException(String message, long retryAfterMillis) {
        super(message);
        this.retryAfterMillis = Math.max(0L, Math.min(MAX_WAIT_MS, retryAfterMillis));
    }

    /** Only call this for a failed response: a normal page may quote any of these phrases. */
    @Nullable
    public static RateLimitedException of(int code, @Nullable String retryAfter, @Nullable String body,
            @NonNull Supplier<String> defaultMessage) {
        String start = body == null ? "" : body.substring(0, Math.min(body.length(), 1000));
        String lower = start.toLowerCase(Locale.ROOT);
        boolean banned = lower.contains("temporarily banned") || lower.contains("excessive pageload");
        if (!banned && code != 429 && code != 509 && !lower.contains("wait a bit longer")) return null;
        long wait = seconds(retryAfter);
        if (wait <= 0) wait = banned ? banTime(lower) : 0;
        // The plain ban notice already says when it ends.
        boolean plain = banned && !start.contains("<");
        return new RateLimitedException(plain ? start.trim() : defaultMessage.get(), wait > 0 ? wait : DEFAULT_WAIT_MS);
    }

    private static long seconds(@Nullable String retryAfter) {
        // The other permitted form is an HTTP date, which the default wait covers well enough.
        return retryAfter != null && retryAfter.trim().matches("\\d{1,9}")
                ? TimeUnit.SECONDS.toMillis(Long.parseLong(retryAfter.trim())) : 0;
    }

    private static long banTime(String notice) {
        int expires = notice.indexOf("expires in");
        if (expires < 0) return 0;
        long wait = 0;
        Matcher matcher = BAN_TIME.matcher(notice);
        matcher.region(expires, notice.length());
        while (matcher.find()) {
            long amount = Long.parseLong(matcher.group(1));
            wait += switch (matcher.group(2)) {
                case "day" -> TimeUnit.DAYS.toMillis(amount);
                case "hour" -> TimeUnit.HOURS.toMillis(amount);
                case "minute" -> TimeUnit.MINUTES.toMillis(amount);
                default -> TimeUnit.SECONDS.toMillis(amount);
            };
        }
        return wait;
    }
}
