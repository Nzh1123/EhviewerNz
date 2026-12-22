package com.hippo.ehviewer.translation

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import android.os.SystemClock
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.ehviewer.gallery.GalleryResultIndex

/** Main-thread registry shared by readers and the foreground service. */
internal object TranslationTasks {
    private val sessions = linkedMapOf<String, GalleryTranslationSession>()
    private val notificationIds = mutableMapOf<String, Int>()
    private var nextNotificationId = 0x7301
    val scheduler = TranslationScheduler()
    var listener: (() -> Unit)? = null
    var completionListener: ((Completion) -> Unit)? = null
    private val pendingCompletions = mutableListOf<Completion>()
    private var queuesWereActive = false
    private var queuesIdleSince = SystemClock.elapsedRealtime()
    /** The end of a full-gallery run. [pausedBy] names the reason when it stopped before the last page. */
    data class Completion(val session: GalleryTranslationSession, val total: Int, val failed: Int, val partial: Int,
                          val processed: Int = total, val pausedBy: TranslationFailureDetail? = null)

    fun acquire(context: Context, readerProvider: GalleryProvider2, info: GalleryInfo?): GalleryTranslationSession {
        val identity = GalleryResultIndex.taskIdentity(readerProvider, info)
        return sessions.getOrPut(identity) {
            val source = readerProvider.createTranslationProvider(context.applicationContext)
            GalleryTranslationSession(context.applicationContext, source ?: readerProvider,
                source != null, identity, info, readerProvider.size(), GalleryResultIndex.identity(readerProvider, info))
        }
    }

    fun active() = sessions.values.filter { it.enabled && it.working }
    fun fullGalleryTasks() = active().filter { it.fullGallery }
    fun notificationId(session: GalleryTranslationSession) = notificationId(session.identity)
    fun notificationId(identity: String) =
        notificationIds.getOrPut(identity) { nextNotificationId++ }

    fun wake(context: Context, session: GalleryTranslationSession) {
        if (sessions[session.identity] !== session || !session.enabled) return
        // A fresh start also covers the interval between stopSelf() and onDestroy().
        ContextCompat.startForegroundService(context, Intent(context, TranslationService::class.java))
    }

    fun stop(identity: String) {
        sessions[identity]?.let {
            it.disable()
            if (it.reader == null) release(it)
        }
    }

    fun stopAll() = sessions.keys.toList().forEach(::stop)
    suspend fun stopForResultDeletion(galleryIds: Set<Long>, sourceIdentities: Set<String> = emptySet()) {
        sessions.values.toList().filter { it.galleryInfo?.gid in galleryIds || it.identity in sourceIdentities }
            .forEach { it.stopForResultDeletion() }
    }
    fun stopActive() = active().map { it.identity }.forEach(::stop)
    fun releaseIdleModels() = sessions.values.forEach { it.releaseIdleModels() }
    internal fun takeIdleModels(except: GalleryTranslationSession?) = sessions.values
        .filter { it !== except }.mapNotNull { it.takeIdleModels() }
    fun readerTaskRemoved() = sessions.values.toList().forEach { session ->
        session.leaveReader()
        if (!session.enabled) release(session)
    }
    fun changed() {
        val queued = sessions.values.any { it.enabled && it.working }
        if (queued || queuesWereActive) queuesIdleSince = SystemClock.elapsedRealtime()
        queuesWereActive = queued
        listener?.invoke()
    }

    // Main owns all task admission. Any gallery queue postpones model expiry.
    fun modelIdleRemainingMillis(idleMillis: Long): Long = if (sessions.values.any { it.enabled && it.working }) idleMillis
        else (idleMillis - (SystemClock.elapsedRealtime() - queuesIdleSince)).coerceAtLeast(0)

    fun completed(session: GalleryTranslationSession, total: Int, failed: Int) =
        complete(Completion(session, total, failed, session.states.partial))

    fun paused(session: GalleryTranslationSession, reason: TranslationFailureDetail) =
        complete(Completion(session, session.size.coerceAtLeast(0), session.states.failed, session.states.partial,
            session.states.completed - session.states.failed, reason))

    private fun complete(completion: Completion) {
        completionListener?.invoke(completion) ?: pendingCompletions.add(completion)
    }

    fun deliverCompletions() {
        val notify = completionListener ?: return
        val pending = pendingCompletions.toList()
        pendingCompletions.clear()
        pending.forEach(notify)
    }

    fun release(session: GalleryTranslationSession) {
        if (sessions[session.identity] === session) sessions.remove(session.identity)
        session.close()
    }
}
