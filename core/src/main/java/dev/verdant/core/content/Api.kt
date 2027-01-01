package dev.verdant.core.content

import dev.verdant.core.net.Http
import dev.verdant.core.net.HttpResult
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.NetworkException
import dev.verdant.core.net.call
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.time.Instant

/**
 * GET/POST against a content API: [Http.call] retries with backoff on each URL, then the next
 * URL (opt-in mirror, see [Mirrors]) is tried. Errors become [ContentException] with a message for the UI.
 */
internal suspend fun apiCall(
    urls: List<String>,
    service: String,
    headers: Map<String, String> = emptyMap(),
    postJson: String? = null,
): String {
    var last: Exception? = null
    for (u in urls) {
        val r: HttpResult = try {
            Http.call(
                if (postJson != null) "POST" else "GET", u,
                postJson?.toRequestBody("application/json; charset=utf-8".toMediaType()),
                headers + ("Accept" to "application/json"),
            )
        } catch (e: NetworkException) {
            last = e; continue
        }
        when {
            r.ok -> return r.body
            r.code == 404 -> throw NotFoundException("$service doesn't have that project or file any more.")
            (r.code == 401 || r.code == 403) && service == "CurseForge" -> throw CurseForgeKeyProblem()
            r.code == 401 || r.code == 403 -> throw ContentException("$service refused the request (HTTP ${r.code}).", "If this keeps happening, the launcher's $service access may have been revoked; update the launcher.")
            r.code == 429 -> last = ContentException("$service is rate-limiting requests.", "Wait a minute and try again.")
            else -> last = ContentException("$service answered with HTTP ${r.code}.", "Try again later.")
        }
    }
    if (last is ContentException) throw last
    throw ContentException("Can't reach $service.", "Check your internet connection and try again.", last)
}

internal fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(key: String): Long = (this[key] as? JsonPrimitive)?.longOrNull ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.strings(key: String): List<String> = arr(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
internal val JsonElement.o: JsonObject? get() = this as? JsonObject

internal fun parseTime(iso: String?): Long = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
