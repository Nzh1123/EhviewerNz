package com.hippo.ehviewer.translation

import android.content.Context
import com.hippo.ehviewer.translation.NativePageModelPolicy.Stage
import com.hippo.ehviewer.translation.engine.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Shared image stages with backend-specific request and model-memory policies. */
object TranslationEngineFactory {
    // Every local AI model receives the same numbered page request and system instruction.
    internal fun translationBatchSize(options: TranslationOptions): Int =
        if (options.backend == TranslationBackend.ML_KIT) 1 else Int.MAX_VALUE

    fun create(context: Context, models: ModelSet, options: TranslationOptions,
               translator: Translator, beforeImageStage: () -> Unit = {},
               retainNativeModels: () -> Boolean = { false },
               onRecognized: suspend (List<TextLine>) -> Unit = {},
               resolvedOptions: () -> TranslationOptions = { options },
               rightToLeftGallery: Boolean = false,
               ppModels: PpOcrModels = PpOcrModels(context)): ResumablePipeline {
        val configured = options.engineConfig()
        // API pages may overlap network requests, but OCR must leave CPU for the reader.
        val config = configured.copy(ocr = configured.ocr.copy(concurrency = configured.ocr.concurrency.coerceIn(1, 4)))
        val alphabet by lazy { context.assets.open("models/alphabet-all-v5.txt").bufferedReader().use { it.readLines() } }
        val batchSize = translationBatchSize(options)
        val sourceSeparator = TranslationLanguages.lineSeparator(options.source)
        val rightToLeft = { rightToLeftGallery || resolvedOptions().source == "ja" }
        suspend fun pageRelevanceCheck(): () -> Unit {
            val coroutine = currentCoroutineContext()
            return {
                coroutine.ensureActive()
                coroutine[TranslationPageRequest]?.ensureRelevant()
            }
        }
        fun recognizer(): PageOcr = LanguageOcr({ resolvedOptions().source }, onRecognized, ppModels::ready) { key ->
            if (key == "ja") Ocr(models.ocr, alphabet, config.ocr, models.imageFiles(models.ocr),
                ::ensureTranslationImageRelevant) else {
                ppModels.runtime.prepare()
                val dictionary = org.json.JSONArray(context.assets.open("ppocr-$key.json").bufferedReader().use { it.readText() })
                PpOcr(ppModels.source(key), (0 until dictionary.length()).map { dictionary.getString(it) }, config.ocr,
                    ::ensureTranslationImageRelevant)
            }
        }
        if (options.backend == TranslationBackend.NATIVE_LLM) {
            val detector = TranslationStageModel { Detector(models.detectorNcnn, config.detector, models.imageFiles(models.detectorNcnn)) }
            val ocr = TranslationStageModel(::recognizer)
            val inpainter = TranslationStageModel { Inpainter(models.aotInpainterNcnn, config.inpainter, models.imageFiles(models.aotInpainterNcnn)) }
            fun releaseImages() {
                try { detector.close() } finally { try { ocr.close() } finally { inpainter.close() } }
            }
            val policy = NativePageModelPolicy(retainNativeModels, mapOf(
                Stage.RECOGNITION to { try { detector.close() } finally { ocr.close() } },
                Stage.LANGUAGE to beforeImageStage,
                Stage.REMOVAL to inpainter::close))
            val guarded = object : DetailedTranslator {
                override suspend fun translateDetailed(queries: List<String>): LlmTranslator.TranslateResult {
                    return translateDetailed(queries) { }
                }
                override suspend fun translateDetailed(queries: List<String>, onCompleted: suspend (Map<Int, String>) -> Unit): LlmTranslator.TranslateResult {
                    policy.enter(Stage.LANGUAGE)
                    return try {
                        if (translator is DetailedTranslator) translator.translateDetailed(queries, onCompleted)
                        else LlmTranslator.TranslateResult(translator.translate(queries))
                    } finally { policy.enter(Stage.LANGUAGE) }
                }
            }
            return ResumablePipeline(
                detect = { page ->
                    policy.enter(Stage.RECOGNITION)
                    detector.get().detect(page, pageRelevanceCheck())
                },
                recognize = { page, lines ->
                    policy.enter(Stage.RECOGNITION)
                    ocr.get().recognize(page, lines)
                },
                inpaint = { page, regions, mask ->
                    policy.enter(Stage.REMOVAL)
                    inpainter.get().inpaint(page, regions, mask, pageRelevanceCheck())
                },
                translator = guarded, cfg = config, release = ::releaseImages, warm = {},
                translationIdentity = options.cacheIdentity(),
                translationBatchSize = batchSize,
                selectInpaintingOverlap = policy::beginPage, afterPreparedPage = policy::endPage,
                sourceSeparator = sourceSeparator,
                sourceSeparatorProvider = { TranslationLanguages.lineSeparator(resolvedOptions().source) },
                translationIdentityProvider = { resolvedOptions().cacheIdentity() },
                rightToLeft = rightToLeft,
            )
        }
        val detector = Detector(models.detectorNcnn, config.detector, models.imageFiles(models.detectorNcnn))
        var ocr: PageOcr? = null
        try {
            ocr = recognizer()
            val inpainter = Inpainter(models.aotInpainterNcnn, config.inpainter, models.imageFiles(models.aotInpainterNcnn))
            val recognizer = ocr
            return ResumablePipeline({ page -> detector.detect(page, pageRelevanceCheck()) }, recognizer::recognize,
                { page, regions, mask -> inpainter.inpaint(page, regions, mask, pageRelevanceCheck()) }, translator, config,
                release = { runCatching { detector.close() }; runCatching { recognizer.close() }; runCatching { inpainter.close() } },
                warm = { detector.warmUp(); recognizer.warmUp(); inpainter.warmUp() },
                translationIdentity = options.cacheIdentity(), translationBatchSize = batchSize,
                sourceSeparator = sourceSeparator,
                sourceSeparatorProvider = { TranslationLanguages.lineSeparator(resolvedOptions().source) },
                translationIdentityProvider = { resolvedOptions().cacheIdentity() }, rightToLeft = rightToLeft)
        } catch (error: Throwable) {
            ocr?.close()
            detector.close()
            throw error
        }
    }
}
