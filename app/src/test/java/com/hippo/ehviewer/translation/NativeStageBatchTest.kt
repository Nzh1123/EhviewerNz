package com.hippo.ehviewer.translation

import android.app.Application
import android.graphics.Bitmap
import com.hippo.ehviewer.R
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.ehviewer.translation.NativePageModelPolicy.Stage
import com.hippo.ehviewer.translation.NativeStageBatch.Phase
import com.hippo.ehviewer.translation.NativeStageBatch.Step
import com.hippo.ehviewer.translation.engine.*
import com.hippo.unifile.UniFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], manifest = Config.NONE)
class NativeStageBatchTest {
    /** Drive a batch over pages; [skipped] ones have no text or a saved result and never join it. */
    private fun run(batch: NativeStageBatch, pages: List<Int>, size: Long = 1, skipped: Set<Int> = emptySet()): List<Step> {
        val settled = mutableSetOf<Int>()
        val steps = mutableListOf<Step>()
        while (true) {
            val step = batch.next { waiting -> pages.firstOrNull { it !in settled && it !in waiting } } ?: return steps
            steps.add(step)
            assertTrue("Endless batch: $steps", steps.size < 100)
            when (step.phase) {
                Phase.RECOGNIZE -> if (step.page in skipped) settled.add(step.page) else batch.recognized(step.page, "k${step.page}", size)
                Phase.TRANSLATE -> batch.translated(step.page)
                Phase.FINISH -> settled.add(step.page)
            }
        }
    }

    @Test fun pagesPassEachStageTogetherAndTheNextBatchContinuesInOrder() {
        fun steps(phase: Phase, vararg pages: Int) = pages.map { Step(it, phase) }
        val steps = run(NativeStageBatch(maxPages = 3), listOf(5, 6, 7, 0, 1), skipped = setOf(6))
        assertEquals(steps(Phase.RECOGNIZE, 5, 6, 7, 0) + steps(Phase.TRANSLATE, 5, 7, 0) + steps(Phase.FINISH, 5, 7, 0) +
            steps(Phase.RECOGNIZE, 1) + steps(Phase.TRANSLATE, 1) + steps(Phase.FINISH, 1), steps)
        assertTrue(run(NativeStageBatch(), listOf(1, 2), skipped = setOf(1, 2)).all { it.phase == Phase.RECOGNIZE })
        assertTrue(run(NativeStageBatch(), emptyList()).isEmpty())
    }

    @Test fun largePagesFormSmallerBatchesAndOneAlwaysProceeds() {
        fun longest(size: Long) = run(NativeStageBatch(maxPages = 4, maxBytes = 100), (0 until 8).toList(), size)
            .fold(0 to 0) { (best, run), step -> if (step.phase == Phase.RECOGNIZE) maxOf(best, run + 1) to run + 1 else best to 0 }.first
        assertEquals(4, longest(25))
        assertEquals(2, longest(50))
        assertEquals(1, longest(500))
    }

    @Test fun queueOffersOnlyUnfinishedPagesOutsideTheBatch() {
        val session = TranslationTasks.acquire(RuntimeEnvironment.getApplication(), Provider(), null)
        try {
            ReflectionHelpers.setField(session, "enabled", true)
            ReflectionHelpers.setField(session, "fullGallery", true)
            session.onPageChanged(2)
            session.states[3] = R.string.translation_done
            val batch = NativeStageBatch(maxPages = 2)
            fun next() = session.nextBatchRequest(batch)?.also {
                // Recognition alone leaves a page waiting, which is not finished.
                session.states[it.page] = R.string.translation_waiting
            }
            val first = next()!!
            assertEquals(2 to Phase.RECOGNIZE, first.page to first.phase)
            batch.recognized(2, "two", 1)
            assertEquals(4, next()!!.page)
            batch.recognized(4, "four", 1)
            assertEquals(2 to Phase.TRANSLATE, next()!!.let { it.page to it.phase })
            session.states[4] = R.string.translation_done // Finished elsewhere: its remaining steps are dropped.
            val finish = session.nextBatchRequest(batch)!!
            assertEquals(2 to Phase.FINISH, finish.page to finish.phase)
            session.states[2] = R.string.translation_done
            assertEquals(5 to Phase.RECOGNIZE, next()!!.let { it.page to it.phase })
        } finally { TranslationTasks.release(session) }
    }

    @Test fun hiddenBatchLoadsEveryModelSetOnceWhileSinglePagesReloadThem() = runBlocking<Unit> {
        for (batched in listOf(true, false)) {
            val loads = mutableListOf<String>()
            var active = emptySet<Stage>()
            val policy = NativePageModelPolicy({ false }, Stage.entries.associateWith { stage -> { active = active - stage } })
            fun load(stage: Stage) {
                policy.enter(stage)
                assertTrue("Only one stage fits: $active then $stage", (active - stage).isEmpty())
                if (stage !in active) loads.add(stage.name)
                active = active + stage
            }
            val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            ResumablePipeline(
                detect = { load(Stage.RECOGNITION); Detection(listOf(line()), Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)) },
                recognize = { _, lines -> load(Stage.RECOGNITION); lines.forEach { it.text = "原文" } },
                inpaint = { _, _, _ -> load(Stage.REMOVAL); Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888) },
                translator = object : Translator {
                    override suspend fun translate(queries: List<String>): List<String> { load(Stage.LANGUAGE); return queries.map { "译文" } }
                }, cfg = EngineConfig(), release = {}, warm = {}, translationIdentity = "batch",
                selectInpaintingOverlap = policy::beginPage, afterPreparedPage = policy::endPage,
            ).use { engine ->
                val prepared = mutableMapOf<Int, PreparedPage>()
                suspend fun finish(page: Int, ready: Boolean) {
                    val result = engine.translatePrepared(bitmap, prepared.getValue(page), ready, textsReady = ready) as PageResult.Translated
                    result.page.recycle()
                    prepared.remove(page)!!.close()
                }
                if (batched) {
                    repeat(4) { prepared[it] = engine.prepare(bitmap) }
                    repeat(4) { engine.translateTexts(prepared.getValue(it)) }
                    repeat(4) { finish(it, true) }
                } else repeat(4) { prepared[it] = engine.prepare(bitmap); finish(it, false) }
            }
            bitmap.recycle()
            assertEquals(if (batched) 3 else 12, loads.size)
        }
    }

    @Test fun regionsMissingAfterTheBatchStayMissingWithoutAnotherInference() = runBlocking<Unit> {
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        var calls = 0
        val translator = object : DetailedTranslator {
            override suspend fun translateDetailed(queries: List<String>): LlmTranslator.TranslateResult {
                calls++
                return LlmTranslator.TranslateResult(listOf("译文") + queries.drop(1), error = "missing",
                    missingIndices = (1 until queries.size).toSet())
            }
        }
        ResumablePipeline(detect = { error("Prepared") }, recognize = { _, _ -> error("Prepared") },
            inpaint = { _, _, _ -> Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888) }, translator = translator,
            cfg = EngineConfig(), release = {}, warm = {}, translationIdentity = "batch").use { engine ->
            val regions = listOf(line("一"), line("二")).map { TextRegion(listOf(it), "h") }
            PreparedPage(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888), regions, 2, 0, 0).use { prepared ->
                engine.translateTexts(prepared)
                val result = engine.translatePrepared(bitmap, prepared, true, textsReady = true) as PageResult.Translated
                assertEquals(1, result.stats.kept)
                result.page.recycle()
                assertEquals(1, calls)
                assertEquals("The page stays partial and can be completed later", 1, prepared.translationResume("batch")!!.missingCount)
            }
        }
        bitmap.recycle()
    }

    @Test fun visibleReaderKeepsAllModelsUntilItIsHidden() {
        var visible = true
        val released = mutableListOf<Stage>()
        val policy = NativePageModelPolicy({ visible }, Stage.entries.associateWith { stage -> { released.add(stage); Unit } })
        policy.enter(Stage.RECOGNITION)
        assertTrue(policy.beginPage())
        policy.enter(Stage.LANGUAGE)
        visible = false
        policy.enter(Stage.REMOVAL)
        assertTrue("Both branches of this page still use their models", released.isEmpty())
        policy.endPage()
        assertEquals(listOf(Stage.RECOGNITION, Stage.LANGUAGE), released)
        assertFalse(policy.beginPage())
    }

    private fun line(text: String = "") = TextLine(listOf(Pt(20f, 20f), Pt(80f, 20f), Pt(80f, 40f), Pt(20f, 40f)), 1f)
        .apply { this.text = text }

    private class Provider : GalleryProvider2() {
        override fun getTranslationIdentity() = "native-batch"
        override fun size() = 6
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
