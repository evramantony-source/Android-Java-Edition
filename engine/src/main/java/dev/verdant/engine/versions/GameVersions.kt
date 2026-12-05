package dev.verdant.engine.versions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.OffsetDateTime

/**
 * Orders Minecraft versions by the release time Mojang publishes for them, never by parsing the
 * version name. "26.2-snapshot-1", "26.1-rc-1", "1.21.11" and "24w14a" all sort correctly, and so
 * will any naming Mojang uses next. Release times come from the version's own JSON
 * (`versions/<id>/<id>.json`) or from the cached `version_manifest_v2.json`.
 *
 * Every check answers "unknown" as permissively as is safe: a version this code can't place is
 * treated as new.
 */
object GameVersions {
    /** The game folder (`.minecraft`); set by the launcher at start-up and by the game process. */
    @Volatile var gameHome: File? = null

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile private var manifestStamp = ""
    @Volatile private var manifestTimes: Map<String, Long> = emptyMap()
    @Volatile private var manifestTypes: Map<String, String> = emptyMap()

    /** Milliseconds since the epoch, or null when the version is unknown here. */
    fun releaseTime(id: String): Long? = localTime(id) ?: manifest()[id]

    /** Mojang's type for [id] ("release", "snapshot", "old_beta", "old_alpha"), if known. */
    fun type(id: String): String? { manifest(); return manifestTypes[id] }

    /** Negative if [a] came out before [b]; null if either can't be placed. */
    fun compare(a: String, b: String): Int? {
        if (a == b) return 0
        val ta = releaseTime(a) ?: return null
        val tb = releaseTime(b) ?: return null
        return ta.compareTo(tb)
    }

    /** True unless [version] is known to be newer than [max] (renderer limits). */
    fun notNewerThan(version: String, max: String?): Boolean = max == null || (compare(version, max) ?: 0) <= 0

    /** True unless [version] is known to be older than [min]. */
    fun notOlderThan(version: String, min: String?): Boolean = min == null || (compare(version, min) ?: 0) >= 0

    /** True if [version] is known to have come out before [isoTime]; unknown versions count as new. */
    fun releasedBefore(version: String, isoTime: String): Boolean {
        val t = releaseTime(version) ?: return false
        return t < parse(isoTime)!!
    }

    /** Sort key for lists: newest first when sorted descending; unknown versions sort as newest. */
    fun sortKey(version: String): Long = releaseTime(version) ?: Long.MAX_VALUE

    internal fun parse(iso: String): Long? = runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()

    private fun localTime(id: String): Long? {
        val home = gameHome ?: return null
        val f = File(home, "versions/$id/$id.json")
        if (!f.isFile) return null
        return runCatching {
            json.parseToJsonElement(f.readText()).jsonObject["releaseTime"]?.jsonPrimitive?.content?.let(::parse)
        }.getOrNull()
    }

    private fun manifest(): Map<String, Long> {
        val f = gameHome?.let { File(it, "versions/version_manifest_v2.json") } ?: return manifestTimes
        val stamp = f.absolutePath + "@" + (if (f.isFile) f.lastModified() else 0L)
        if (stamp == manifestStamp) return manifestTimes
        synchronized(this) {
            if (stamp == manifestStamp) return manifestTimes
            val times = HashMap<String, Long>(); val types = HashMap<String, String>()
            if (f.isFile) runCatching { load(f.readText(), times, types) }
            manifestTimes = times; manifestTypes = types; manifestStamp = stamp
        }
        return manifestTimes
    }

    internal fun load(text: String, times: MutableMap<String, Long>, types: MutableMap<String, String>) {
        json.parseToJsonElement(text).jsonObject["versions"]?.jsonArray?.forEach { e ->
            val o = e as? JsonObject ?: return@forEach
            val id = o["id"]?.jsonPrimitive?.content ?: return@forEach
            o["releaseTime"]?.jsonPrimitive?.content?.let(::parse)?.let { times[id] = it }
            o["type"]?.jsonPrimitive?.content?.let { types[id] = it }
        }
    }

    /** For tests: use this manifest text instead of the cached file. */
    internal fun useManifestForTest(text: String) {
        val times = HashMap<String, Long>(); val types = HashMap<String, String>()
        load(text, times, types)
        gameHome = null; manifestTimes = times; manifestTypes = types
    }
}
