package dev.verdant.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** A finished HTTP exchange. Non-2xx responses are returned, not thrown, so callers can read API errors. */
data class HttpResult(val code: Int, val body: String, val headers: Headers) {
    val ok get() = code in 200..299
}

/** Network failure after all retries; [message] is user-presentable. */
class NetworkException(message: String, cause: Throwable?) : IOException(message, cause)

private val JSON = "application/json; charset=utf-8".toMediaType()

/**
 * API call with retry and exponential backoff on network errors, HTTP 429 and 5xx.
 * Timeouts come from [Http.client]. 4xx answers are returned to the caller unchanged.
 */
suspend fun Http.call(
    method: String,
    url: String,
    body: RequestBody? = null,
    headers: Map<String, String> = emptyMap(),
    retries: Int = 3,
): HttpResult = withContext(Dispatchers.IO) {
    var backoff = 700L
    var last: Throwable? = null
    for (attempt in 1..retries) {
        try {
            val req = Request.Builder().url(url).method(method, body).header("User-Agent", userAgent)
                .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            val result = client.newCall(req).execute().use { r -> HttpResult(r.code, r.body.string(), r.headers) }
            if (result.code != 429 && result.code < 500) return@withContext result
            last = IOException("HTTP ${result.code} from ${req.url.host}")
            if (attempt == retries) return@withContext result
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            last = e
        }
        if (attempt < retries) { delay(backoff); backoff *= 2 }
    }
    throw NetworkException("Can't reach ${url.toHttpHost()}: ${last?.message ?: "network error"}. Check your connection and try again.", last)
}

suspend fun Http.getJson(url: String, headers: Map<String, String> = emptyMap()) =
    call("GET", url, null, headers + ("Accept" to "application/json"))

suspend fun Http.postJson(url: String, json: String, headers: Map<String, String> = emptyMap()) =
    call("POST", url, json.toRequestBody(JSON), headers + ("Accept" to "application/json"))

suspend fun Http.postForm(url: String, fields: Map<String, String>) =
    call("POST", url, FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build(), mapOf("Accept" to "application/json"))

private fun String.toHttpHost() = substringAfter("://").substringBefore('/').substringBefore(':')
