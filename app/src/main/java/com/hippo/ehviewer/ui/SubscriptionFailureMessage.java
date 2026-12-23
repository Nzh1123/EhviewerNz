package com.hippo.ehviewer.ui;

import android.content.res.Resources;

import com.hippo.ehviewer.R;
import com.hippo.ehviewer.client.SubscriptionUpdateManager.SourceFailure;
import com.hippo.util.ExceptionUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Names the subscriptions a check could not load, with the reason of the first one. */
final class SubscriptionFailureMessage {
    private static final int MAX_NAMES = 3;
    private static final int MAX_NAME_LENGTH = 20;

    private SubscriptionFailureMessage() { }

    static String format(Resources resources, List<SourceFailure> failures) {
        if (failures.isEmpty()) return resources.getString(R.string.subscription_updates_failed);
        Set<String> names = new LinkedHashSet<>();
        for (SourceFailure failure : failures) {
            if (failure.bookmarks().isEmpty()) names.add(resources.getString(R.string.settings_subscription_sidebar_eh));
            for (String name : failure.bookmarks()) names.add(shorten(name));
        }
        String listed = String.join(resources.getString(R.string.subscription_updates_failed_separator),
                names.stream().limit(MAX_NAMES).toList());
        if (names.size() > MAX_NAMES) {
            listed = resources.getString(R.string.subscription_updates_failed_more, listed, names.size());
        }
        String reason = ExceptionUtils.getReadableString(failures.get(0).error()).split("\n", 2)[0];
        return resources.getString(R.string.subscription_updates_failed_sources, listed, reason);
    }

    private static String shorten(String name) {
        if (name.codePointCount(0, name.length()) <= MAX_NAME_LENGTH) return name;
        return name.substring(0, name.offsetByCodePoints(0, MAX_NAME_LENGTH)) + "\u2026";
    }
}
