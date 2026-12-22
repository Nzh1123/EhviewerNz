package com.hippo.ehviewer.translation

import android.content.Context
import androidx.annotation.StringRes
import com.hippo.ehviewer.AppLanguage
import com.hippo.ehviewer.R
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal sealed interface TranslationFailure {
    @get:StringRes val detail: Int
    val arguments: Array<out Any>
}

internal open class TranslationRequestFailure(
    @param:StringRes override val detail: Int,
    diagnostic: String,
    vararg override val arguments: Any,
) : IOException(diagnostic), TranslationFailure

/** The service, not the content of one page, is the cause; other pages will likely fail as well.
 * [configuration] problems last until the user changes the address, the key or the account. */
internal class ApiServiceFailure(
    @StringRes detail: Int,
    diagnostic: String,
    vararg arguments: Any,
    val configuration: Boolean = false,
    val retryable: Boolean = false,
    val retryAfterMillis: Long? = null,
) : TranslationRequestFailure(detail, diagnostic, *arguments) {
    companion object {
        fun http(code: Int, retryAfter: String?) = ApiServiceFailure(R.string.translation_error_http, "API HTTP $code", code,
            // Redirects are not followed, so they are a wrong address too.
            configuration = code in 300..399 || code in setOf(401, 402, 403, 404, 405, 410),
            retryable = code in setOf(408, 425, 429) || code >= 500,
            retryAfterMillis = ApiRetryPolicy.retryAfterMillis(retryAfter))
    }
}

internal class TranslationModelFailure(
    @param:StringRes override val detail: Int,
    diagnostic: String,
    vararg override val arguments: Any,
) : IllegalStateException(diagnostic), TranslationFailure

internal class TranslationInputFailure(
    @param:StringRes override val detail: Int,
    diagnostic: String,
) : IllegalArgumentException(diagnostic), TranslationFailure {
    override val arguments = arrayOf<Any>()
}

internal fun modelVerificationFailure(name: String, diagnostic: String) =
    TranslationModelFailure(R.string.translation_error_model_integrity, diagnostic, name)

internal fun translationFailureMessage(context: Context, @StringRes summary: Int, error: Exception): String {
    val strings = AppLanguage.context(context)
    // Exception messages can contain raw SDK text, server data or filesystem paths.
    val detail = when (error) {
        is TranslationFailure -> strings.getString(error.detail, *error.arguments)
        is SocketTimeoutException, is SocketException, is UnknownHostException ->
            strings.getString(R.string.translation_error_network)
        is FileNotFoundException, is SecurityException ->
            strings.getString(R.string.translation_error_storage)
        else -> strings.getString(R.string.translation_error_retry)
    }
    return strings.getString(summary, detail)
}
