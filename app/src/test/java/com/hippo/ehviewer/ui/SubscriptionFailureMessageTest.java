package com.hippo.ehviewer.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.res.Resources;

import com.hippo.ehviewer.GetText;
import com.hippo.ehviewer.client.SubscriptionUpdateManager.SourceFailure;
import com.hippo.ehviewer.client.exception.EhException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28)
public class SubscriptionFailureMessageTest {
    private static String format(SourceFailure... failures) {
        GetText.initialize(RuntimeEnvironment.getApplication());
        Resources resources = RuntimeEnvironment.getApplication().getResources();
        return SubscriptionFailureMessage.format(resources, List.of(failures));
    }

    private static SourceFailure failure(String reason, String... bookmarks) {
        return new SourceFailure(List.of(bookmarks), new EhException(reason));
    }

    @Test @Config(qualifiers = "zh-rCN") public void namesTheFailedSubscriptionsAndTheReason() {
        assertEquals("检查失败：EH 订阅、汉化组（解析失败）", format(failure("解析失败\n详情"), failure("other", "汉化组")));
        assertEquals("检查失败：a、b、c 等 5 个订阅（解析失败）", format(failure("解析失败", "a", "b"),
                failure("other", "c", "d", "e")));
        assertEquals("订阅更新检查失败", format());
    }

    @Test @Config(qualifiers = "en") public void keepsLongNamesShort() {
        String message = format(failure("Parse error", "a very long bookmark name with every tag in it", "b"));
        assertEquals("Could not check: a very long bookmark\u2026, b (Parse error)", message);
    }
}
