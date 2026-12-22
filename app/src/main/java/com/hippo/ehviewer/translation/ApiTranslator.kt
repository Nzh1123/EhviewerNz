package com.hippo.ehviewer.translation

import com.hippo.ehviewer.R
import kotlinx.coroutines.suspendCancellableCoroutine
import com.hippo.ehviewer.translation.engine.DetailedTranslator
import com.hippo.ehviewer.translation.engine.LlmTranslator
import com.hippo.ehviewer.translation.engine.LlmBatching
import com.hippo.ehviewer.translation.engine.Usage
import com.hippo.ehviewer.translation.engine.TranslationOutputLimitException
import okhttp3.*
import okhttp3.MediaType
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** The transport owns request cancellation, service compatibility and response validation. */
class ApiTranslator internal constructor(private val options: TranslationOptions, private val retry: ApiRetryPolicy) :
    DetailedTranslator, AutoCloseable {
    constructor(options: TranslationOptions) : this(options, ApiRetryPolicy())

    private val config = options.engineConfig().translator
    private val delegate = LlmTranslator(config, transport = { messages -> retry.run { request(messages) } })
    @Volatile private var temperatureRejected = false
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    init {
        if (!options.validApiUrl())
            throw TranslationInputFailure(R.string.translation_api_invalid_url, "Invalid API URL")
    }

    override suspend fun translateDetailed(queries: List<String>): LlmTranslator.TranslateResult =
        translateDetailed(queries) { }

    override suspend fun translateDetailed(queries: List<String>, onCompleted: suspend (Map<Int, String>) -> Unit):
        LlmTranslator.TranslateResult {
        val translations = queries.toMutableList()
        val missing = queries.indices.filterTo(sortedSetOf()) { queries[it].isNotBlank() }
        val errors = linkedSetOf<String>()
        var usage: Usage? = null
        var pending = queries.indices.toList()
        var retry = false
        while (pending.isNotEmpty()) {
            val pass = translatePass(pending, queries, retry) { completed ->
                completed.forEach { (index, text) -> translations[index] = text }
                missing.removeAll(completed.keys)
                if (completed.isNotEmpty()) onCompleted(completed)
            }
            usage = LlmBatching.addUsage(usage, pass.usage)
            pass.error?.let(errors::add)
            // A reply which omitted regions translated others, so this list always gets shorter.
            pending = pass.omitted
            retry = true
        }
        return LlmTranslator.TranslateResult(translations, usage,
            if (missing.isEmpty()) null else errors.joinToString("; ").ifEmpty { "API omitted regions" }, missing)
    }

    private class Pass(val usage: Usage?, val error: String?, val omitted: List<Int>)

    /** Number and send [indices] once. LlmBatching halves replies which cannot be used as a whole. */
    private suspend fun translatePass(indices: List<Int>, queries: List<String>, retry: Boolean,
                                      onAccepted: suspend (Map<Int, String>) -> Unit): Pass {
        val omitted = mutableListOf<Int>()
        var discarded: Usage? = null
        var shifted = false
        val result = LlmBatching.translateIndexed(indices.map(queries::get), onAccepted = { batch, offset, reply ->
            onAccepted(batch.indices.filter { batch[it].isNotBlank() && it !in reply.missingIndices }
                .associate { indices[offset + it] to reply.translations[it] })
        }) { batch, offset ->
            val regions = batch.indices.filter { batch[it].isNotBlank() }
            val reply = try { delegate.translateDetailed(batch) } catch (error: TranslationRequestFailure) {
                // The first pass already produced a usable page. Keep it instead of failing the page.
                if (!retry) throw error
                return@translateIndexed LlmTranslator.TranslateResult(batch, error = error.message,
                    missingIndices = regions.toSet())
            }
            val absent = reply.missingIndices
            when {
                absent.isEmpty() -> reply
                // Every later ID may belong to the following source; no region of this reply is reliable.
                // After that a half without any usable ID is worth splitting too.
                absent == regions.takeLast(absent.size).toSet() && regions.size > 1 &&
                    (shifted || absent.size < regions.size) -> {
                    shifted = true
                    discarded = LlmBatching.addUsage(discarded, reply.usage)
                    null
                }
                // Later IDs prove that the numbering was kept, so only the gaps are asked again.
                absent.size < regions.size -> reply.also { absent.mapTo(omitted) { indices[offset + it] } }
                else -> reply
            }
        }
        return Pass(LlmBatching.addUsage(discarded, result.usage), result.error, omitted)
    }

    /** Settings diagnostics use the same single-sentence protocol as native GGUF, and report the
     * first error at once instead of retrying. */
    internal suspend fun translateSample(source: String): LlmTranslator.TranslateResult =
        LlmBatching.translate(listOf(source)) {
            val (raw, usage) = request(LlmSampleTranslation.messages(options, source))
            LlmSampleTranslation.parse(source, raw, usage)
        }

    private suspend fun request(messages: JSONArray): Pair<String, Usage?> = request(messages, !temperatureRejected)

    private suspend fun request(messages: JSONArray, includeTemperature: Boolean): Pair<String, Usage?> {
        val json = JSONObject().put("messages", messages).put("stream", false)
        if (options.apiModel.isNotBlank()) json.put("model", options.apiModel.trim())
        if (includeTemperature) json.put("temperature", 0.3)
        val request = Request.Builder().url(options.apiUrl.trim())
            .post(RequestBody.create(MediaType.get("application/json; charset=utf-8"), json.toString()))
            .apply { if (options.apiKey.isNotBlank()) header("Authorization", "Bearer ${options.apiKey.trim()}") }
            .build()
        return try { suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    // A timeout already took minutes; only an immediate failure is worth repeating here.
                    if (continuation.isActive) continuation.resumeWithException(
                        ApiServiceFailure(R.string.translation_error_network, "API connection failed",
                            retryable = e !is InterruptedIOException))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            // Do not expose provider response bodies, prompts, URLs or credentials in logs.
                            val body = requireNotNull(it.body()).string()
                            if (!it.isSuccessful) {
                                if (includeTemperature && it.code() == 400 && body.contains("temperature", true) &&
                                    listOf("unsupported", "not supported", "not allowed", "invalid").any { word -> body.contains(word, true) })
                                    throw UnsupportedTemperature()
                                throw ApiServiceFailure.http(it.code(), it.header("Retry-After"))
                            }
                            val responseJson = JSONObject(body)
                            val choice = responseJson.getJSONArray("choices").getJSONObject(0)
                            val usage = responseJson.optJSONObject("usage")?.let { usage ->
                                Usage(usage.optInt("prompt_tokens", 0), usage.optInt("completion_tokens", 0))
                            }
                            if (choice.optString("finish_reason") == "length")
                                throw TranslationOutputLimitException("API output budget exhausted", usage)
                            if (choice.optString("finish_reason") == "content_filter")
                                throw TranslationRequestFailure(R.string.translation_error_incomplete, "API returned an incomplete translation")
                            val content = choice.getJSONObject("message").opt("content") as? String
                            if (content.isNullOrBlank())
                                throw TranslationRequestFailure(R.string.translation_error_incomplete, "API response has no text")
                            content to usage
                        }
                    }.recoverCatching { error ->
                        if (error is IOException || error is TranslationOutputLimitException) throw error
                        throw ApiServiceFailure(R.string.translation_error_api_response, "Invalid API response")
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        } } catch (_: UnsupportedTemperature) {
            temperatureRejected = true
            request(messages, false)
        }
    }

    override fun close() {
        client.dispatcher().cancelAll()
        client.connectionPool().evictAll()
        client.dispatcher().executorService().shutdown()
    }

    private class UnsupportedTemperature : IOException("API does not accept temperature")
}
