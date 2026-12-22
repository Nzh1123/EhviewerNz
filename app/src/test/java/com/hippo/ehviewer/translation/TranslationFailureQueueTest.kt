package com.hippo.ehviewer.translation

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.hippo.ehviewer.R
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.lib.image.Image
import com.hippo.unifile.UniFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class TranslationFailureQueueTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val jobs = CoroutineScope(Dispatchers.IO)

    @Test fun rejectedKeyPausesAtOnceAndKeepsTheReaderAndItsResults() = withSession { session ->
        session.states[1] = R.string.translation_done
        fail(session, 2, ApiServiceFailure.http(401, null))
        assertTrue("Existing results must stay visible", session.enabled)
        assertEquals(R.string.translation_done, session.states[1])
        assertEquals(TranslationFailureDetail(R.string.translation_error_http, listOf(401)), session.paused)
        assertNull("No further page may be detected and read", next(session))
        assertEquals(3, session.schedulingPriority())
        assertTrue(ShadowToast.getTextOfLatestToast().contains(context.getString(R.string.translation_error_http, 401)))
        ShadowToast.reset()
        fail(session, 3, ApiServiceFailure.http(401, null))
        assertEquals("Pages still in flight must not repeat the notice", 0, ShadowToast.shownToastCount())
        session.onPageChanged(4)
        assertNull(next(session))
        session.enqueue(4, true)
        assertNull("An explicit retry tries again", session.paused)
        assertEquals(4, next(session)?.page)
    }

    @Test fun outageStopsAFullGalleryAfterThreePagesInARowButNotTheReaderWindow() = withSession { session ->
        val failure = ApiServiceFailure.http(503, null)
        repeat(5) { fail(session, it, failure) }
        assertNull("Reading only ever tries the few visible pages", session.paused)
        assertTrue(session.enabled)
        assertTrue(session.translateFullGallery())
        assertTrue("Failed pages belong to a new full run", (0..4).none { it in session.states })
        repeat(2) { fail(session, it, failure) }
        assertTrue(session.fullGallery)
        fail(session, 2, failure)
        assertFalse(session.fullGallery)
        assertTrue(session.enabled)
        assertNull(session.paused)
        assertEquals(3, session.states.failed)
        assertTrue(session.translateFullGallery())
        assertEquals(0, session.states.failed)
    }

    @Test fun failuresOfThePageItselfNeverStopTheGallery() = withSession { session ->
        assertTrue(session.translateFullGallery())
        val failure = TranslationRequestFailure(R.string.translation_error_incomplete, "content filter")
        repeat(6) { fail(session, it, failure) }
        assertTrue(session.fullGallery)
        assertEquals(6, session.states.failed)
        assertEquals(TranslationFailureDetail(R.string.translation_error_incomplete), session.states.reason(0))
        session.states[0] = R.string.translation_working
        assertNull("A new state replaces the reason", session.states.reason(0))
    }

    @Test fun visiblePageTellsWhyItFailedAndLookaheadStaysSilent() = withSession { session ->
        val failure = ApiServiceFailure(R.string.translation_error_network, "offline")
        fail(session, 3, failure)
        assertEquals(0, ShadowToast.shownToastCount())
        fail(session, 2, failure)
        assertEquals(context.getString(R.string.translation_error_network), ShadowToast.getTextOfLatestToast())
        assertEquals(TranslationFailureDetail(R.string.translation_error_network), session.states.reason(3))
    }

    @Test fun backgroundGalleryStopsAndLeavesANotificationWithTheReason() = withSession { session ->
        assertTrue(session.translateFullGallery())
        session.states[0] = R.string.translation_done
        session.states[1] = R.string.translation_no_text
        session.detach(checkNotNull(session.reader))
        assertTrue(session.enabled)
        val controller = Robolectric.buildService(TranslationService::class.java).create()
        try {
            controller.get().onStartCommand(Intent(context, TranslationService::class.java), 0, 1)
            fail(session, 2, ApiServiceFailure.http(402, null))
            assertFalse(session.enabled)
            val notices = context.getSystemService(NotificationManager::class.java).activeNotifications
                .map { it.notification }.filter { it.flags and Notification.FLAG_ONGOING_EVENT == 0 }
            assertEquals(listOf(context.getString(R.string.translation_gallery_paused, 2, 8,
                context.getString(R.string.translation_error_http, 402))),
                notices.map { it.extras.getString(Notification.EXTRA_TEXT) })
        } finally { controller.destroy() }
    }

    private fun fail(session: GalleryTranslationSession, page: Int, failure: Exception) {
        val epoch = ReflectionHelpers.getField<Int>(session, "generation")
        val request = TranslationPageRequest(page, false).apply {
            this.failure = translationFailureDetail(failure)
            serviceFailure = failure as? ApiServiceFailure
        }
        val job = jobs.launch { session.failPage(epoch, request) }
        await { job.isCompleted }
        runBlocking { job.join() }
        assertFalse(job.isCancelled)
    }

    private fun next(session: GalleryTranslationSession): TranslationPageRequest? =
        ReflectionHelpers.callInstanceMethod(session, "nextRequest")

    private fun withSession(test: (GalleryTranslationSession) -> Unit) {
        val session = TranslationTasks.acquire(context, Provider(), null)
        session.activeOptions = TranslationOptions(backend = TranslationBackend.LLM_API, ahead = 1)
        session.attach(Reader())
        // The worker needs models; queue decisions are tested without starting it.
        ReflectionHelpers.setField(session, "enabled", true)
        session.onPageChanged(2)
        try { test(session) } finally { jobs.cancel(); TranslationTasks.release(session) }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Timed out", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }

    private class Reader : GalleryTranslationSession.Reader {
        override fun changed() = Unit
        override fun hasTranslatedPage(page: Int) = false
        override fun display(page: Int, image: Image) = image.recycle()
    }

    private class Provider : GalleryProvider2() {
        override fun getTranslationIdentity() = "failure-queue"
        override fun size() = 8
        override fun getError(): String? = null
        override fun onRequest(index: Int) = Unit
        override fun onForceRequest(index: Int) = Unit
        override fun onCancelRequest(index: Int) = Unit
        override fun getImageFilename(index: Int) = "$index.jpg"
        override fun save(index: Int, file: UniFile) = false
        override fun save(index: Int, dir: UniFile, filename: String): UniFile? = null
        override fun saveWithResult(index: Int, dir: UniFile, filename: String): SaveResult? = null
    }
}
