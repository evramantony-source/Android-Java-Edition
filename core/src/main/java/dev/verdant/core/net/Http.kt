package dev.verdant.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class HttpException(val code: Int, url: String, val retryAfterSeconds: Long? = null) : IOException("HTTP $code for $url") {
    /** Rate limited or temporarily unavailable: worth waiting longer before the next try. */
    val throttled get() = code == 429 || code == 503
}

/** The Retry-After header in seconds (the date form is ignored), capped at a minute. */
internal fun retryAfter(r: okhttp3.Response): Long? = r.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(0, 60)

/** Thrown after every URL and retry failed; [message] is user-presentable. */
class DownloadFailedException(message: String, cause: Throwable?) : IOException(message, cause)

/** SHA-1 of nothing: a few game assets really are empty files. */
private const val EMPTY_SHA1 = "da39a3ee5e6b4b0d3255bfef95601890afd80709"

object Http {
    var userAgent = "VerdantLauncher/1.0"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .addNetworkInterceptor(CurseForgeAuth.interceptor)
            .build()
    }

    /**
     * Runs [block] for each URL in order, retrying each up to [retries] times with
     * exponential backoff (500 ms, 1 s, 2 s …). HTTP 404 skips straight to the next URL.
     * HTTP 429 and 503 (rate limited, busy) get [THROTTLE_EXTRA] more tries, waiting the server's
     * Retry-After or at least 2 s, 4 s, 8 s …: a busy mirror recovers within seconds.
     * File downloads get [DOWNLOAD_THROTTLE_EXTRA] instead: Maven Central can keep refusing a
     * shared address (mobile carriers put many phones behind one) for minutes, and waiting
     * about five minutes beats failing the launch (D-106). Calls a person is watching (searches,
     * galleries) keep the short limit.
     */
    const val THROTTLE_EXTRA = 4
    const val DOWNLOAD_THROTTLE_EXTRA = 12

    suspend fun <T> withFallback(
        urls: List<String>,
        retries: Int = 3,
        throttleExtra: Int = THROTTLE_EXTRA,
        block: suspend (url: String) -> T,
    ): T {
        require(urls.isNotEmpty())
        var last: Throwable? = null
        for (url in urls) {
            var backoff = 500L
            var limit = retries
            var attempt = 0
            while (attempt < limit) {
                attempt++
                coroutineContext.ensureActive()
                var wait = backoff
                try {
                    return block(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CurseForgeKeyException) {
                    throw e // the same answer every time, and the message must reach the player as it is
                } catch (e: HttpException) {
                    last = e
                    if (e.code == 404 || e.code == 403) break
                    if (e.throttled) {
                        limit = retries + throttleExtra
                        wait = e.retryAfterSeconds?.let { it * 1000 } ?: maxOf(backoff, 2000L)
                    }
                } catch (e: Exception) {
                    last = e
                }
                if (attempt < limit) {
                    delay(minOf(wait, 60_000L)); backoff = minOf(maxOf(backoff, wait) * 2, 30_000L)
                }
            }
        }
        throw DownloadFailedException(
            "Could not download ${urls.first().substringAfterLast('/')}: ${last?.message ?: "unknown error"}", last
        )
    }

    suspend fun getString(urls: List<String>): String = withFallback(urls) { url ->
        withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
                if (!r.isSuccessful) throw HttpException(r.code, url, retryAfter(r))
                r.body.string()
            }
        }
    }

    suspend fun getString(url: String) = getString(listOf(url))

    /** Downloads a small file into memory (skins, icons), refusing anything over [maxBytes]. */
    suspend fun getBytes(url: String, maxBytes: Long = 4L shl 20): ByteArray = withFallback(listOf(url)) { u ->
        withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(u).header("User-Agent", userAgent).build()).execute().use { r ->
                if (!r.isSuccessful) throw HttpException(r.code, u, retryAfter(r))
                val len = r.body.contentLength()
                if (len > maxBytes) throw IOException("${u.substringAfterLast('/')} is too large ($len bytes)")
                val bytes = r.body.byteStream().use { it.readNBytesCompat(maxBytes + 1) }
                if (bytes.size > maxBytes) throw IOException("${u.substringAfterLast('/')} is too large")
                bytes
            }
        }
    }

    /**
     * Downloads to [target] atomically through a ".part" file. If [sha1] is given the result
     * must match, otherwise the attempt fails and is retried. [size] only counts without a
     * [sha1]: modpacks list wrong sizes for files that are otherwise exactly right (the Better MC
     * packs do, D-123), and a matching SHA-1 already proves every byte.
     */
    suspend fun download(
        urls: List<String>,
        target: File,
        sha1: String? = null,
        size: Long = -1,
        onBytes: (Long) -> Unit = {},
    ) = withFallback(urls, throttleExtra = DOWNLOAD_THROTTLE_EXTRA) { url ->
        withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            val md = MessageDigest.getInstance("SHA-1")
            client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
                if ((r.code == 401 || r.code == 403) && CurseForgeAuth.isHost(r.request.url)) throw CurseForgeKeyException(r.code)
                if (!r.isSuccessful) throw HttpException(r.code, url, retryAfter(r))
                r.body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            md.update(buf, 0, n)
                            onBytes(n.toLong())
                        }
                    }
                }
            }
            if (part.length() == 0L && size != 0L && !sha1.equals(EMPTY_SHA1, ignoreCase = true)) {
                part.delete(); throw IOException("The server sent an empty file for ${target.name}")
            }
            if (sha1 == null && size > 0 && part.length() != size) {
                part.delete(); throw IOException("Size mismatch for ${target.name}: ${part.length()} != $size")
            }
            if (sha1 != null) {
                val actual = md.digest().toHex()
                if (!actual.equals(sha1, ignoreCase = true)) {
                    part.delete(); throw IOException("SHA-1 mismatch for ${target.name}")
                }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Cannot move ${part.name} into place")
        }
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (total < limit) {
        val n = read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
        if (n < 0) break
        out.write(buf, 0, n); total += n
    }
    return out.toByteArray()
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun File.sha1(): String {
    val md = MessageDigest.getInstance("SHA-1")
    inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().toHex()
}

/** True when the file exists and matches the expected SHA-1 (or size, when no hash is known). */
fun File.isValid(sha1: String?, size: Long = -1): Boolean {
    if (!isFile) return false
    if (size > 0 && length() != size) return false
    return sha1 == null || sha1().equals(sha1, ignoreCase = true)
}
