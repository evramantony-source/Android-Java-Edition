package dev.verdant.core.net

import okhttp3.HttpUrl
import okhttp3.Interceptor
import java.io.IOException

/**
 * Where the player's CurseForge key may travel (D-122). The key is added to (and removed from)
 * each single request just before it goes out, redirects included, so a CurseForge link that
 * sends the launcher to another site arrives there without the key.
 */
object CurseForgeAuth {
    const val HEADER = "x-api-key"
    const val KEY_PROBLEM = "CurseForge key missing or invalid"
    const val KEY_FIX = "Enter or check your key in Settings > CurseForge."

    /** CurseForge's API and its two download hosts (edge redirects to mediafilez). Nothing else gets the key. */
    val HOSTS = setOf("api.curseforge.com", "edge.forgecdn.net", "mediafilez.forgecdn.net")

    /** The saved key, or null. Set once by the key store. */
    @Volatile var key: () -> String? = { null }

    /** Hosts that count as CurseForge: [HOSTS], over HTTPS only. Replaced only by tests that use a local server. */
    @Volatile var isHost: (HttpUrl) -> Boolean = DEFAULT_HOSTS

    val DEFAULT_HOSTS: (HttpUrl) -> Boolean get() = { it.isHttps && it.host in HOSTS }

    /** Runs for every hop (a network interceptor), after OkHttp followed a redirect. */
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val explicit = request.header(HEADER) // "Test" sends a key that isn't saved yet
        val wanted = if (isHost(request.url)) explicit ?: key() else null
        if (wanted == explicit) chain.proceed(request)
        else chain.proceed(request.newBuilder().apply { if (wanted == null) removeHeader(HEADER) else header(HEADER, wanted) }.build())
    }

    /** A key as it can be sent in a header, or null if [text] can't be one (empty, spaces inside, line breaks…). */
    fun clean(text: String): String? = text.trim().takeIf { t -> t.length in 8..512 && t.all { it in '!'..'~' } }

    private val HEADER_TEXT = Regex("(?i)(x-api-key[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',;]+")
    /** CurseForge keys are bcrypt strings: `$2a$10$` and 53 more characters. */
    private val KEY_SHAPE = Regex("\\$2[abxy]\\$\\d\\d\\$[./A-Za-z0-9]{20,}")

    /** [text] with the saved key, anything shaped like a CurseForge key and any x-api-key value blanked out. */
    fun redact(text: String): String {
        var t = text
        key()?.let { t = t.replace(it, "[CurseForge key]") }
        if (t.contains("$2")) t = KEY_SHAPE.replace(t, "[CurseForge key]")
        if (t.contains(HEADER, ignoreCase = true)) t = HEADER_TEXT.replace(t) { it.groupValues[1] + "[CurseForge key]" }
        return t
    }
}

/** CurseForge refused a download for lack of a valid key. Retrying can't help, so nothing retries it. */
class CurseForgeKeyException(val code: Int) : IOException("${CurseForgeAuth.KEY_PROBLEM}. ${CurseForgeAuth.KEY_FIX}")
