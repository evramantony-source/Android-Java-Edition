package dev.verdant.core.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.zip.ZipFile

/**
 * A resource pack format, read from the game's own client jar, never from a table:
 * - 1.14 and newer: `version.json` → `pack_version` (a number; `{resource, data}`; or
 *   `{resource_major, resource_minor, …}` from 1.21.9);
 * - 1.6 and 1.13: the jar's built-in `pack.mcmeta`;
 * - 1.7–1.12 carry neither, so the format follows from what the jar's own files show: lower-case
 *   file names (`lang/en_us.lang`) arrived with format 3, the elytra texture with format 2.
 * Jars without `assets/` (1.5 and older) have no resource packs at all.
 */
data class PackFormat(val major: Int, val minor: Int = 0, val source: Source) {
    enum class Source { VERSION_JSON, PACK_MCMETA, JAR_CONTENTS }

    /** 1.21.9 and later describe a pack by a format range ([min_format], [max_format]). */
    val usesRange get() = major >= RANGE_FROM

    /** The format text shown to players: "15", or "69.0" for the newer two-part formats. */
    val label get() = if (usesRange) "$major.$minor" else "$major"

    /** Format 4 (1.13) renamed texture folders (`blocks` → `block`, `items` → `item`) and made lang files JSON. */
    val flattened get() = major >= 4

    companion object {
        /** First resource pack format that must be declared as a range (Java Edition 1.21.9). */
        const val RANGE_FROM = 65

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun fromJar(jar: ZipFile): PackFormat? {
            jar.getEntry("version.json")?.let { e ->
                val v = runCatching { json.parseToJsonElement(jar.getInputStream(e).use { String(it.readBytes()) }).jsonObject["pack_version"] }.getOrNull()
                when {
                    v is JsonPrimitive -> v.intOrNull?.let { return PackFormat(it, 0, Source.VERSION_JSON) }
                    v is JsonObject -> {
                        v["resource_major"]?.jsonPrimitive?.intOrNull?.let { return PackFormat(it, v["resource_minor"]?.jsonPrimitive?.intOrNull ?: 0, Source.VERSION_JSON) }
                        v["resource"]?.jsonPrimitive?.intOrNull?.let { return PackFormat(it, 0, Source.VERSION_JSON) }
                    }
                }
            }
            jar.getEntry("pack.mcmeta")?.let { e ->
                runCatching {
                    json.parseToJsonElement(jar.getInputStream(e).use { String(it.readBytes()) }).jsonObject["pack"]!!.jsonObject["pack_format"]!!.jsonPrimitive.int
                }.getOrNull()?.let { return PackFormat(it, 0, Source.PACK_MCMETA) }
            }
            if (jar.entries().asSequence().none { it.name.startsWith("assets/") }) return null
            return when {
                jar.getEntry("assets/minecraft/lang/en_us.lang") != null -> PackFormat(3, 0, Source.JAR_CONTENTS)
                jar.getEntry("assets/minecraft/textures/entity/elytra.png") != null -> PackFormat(2, 0, Source.JAR_CONTENTS)
                else -> PackFormat(1, 0, Source.JAR_CONTENTS)
            }
        }

        /** The `pack.mcmeta` for a pack made for exactly this format. */
        fun mcmeta(description: String, f: PackFormat): String {
            val pack = buildJsonObject {
                put("description", description)
                if (f.usesRange) {
                    // Format ≥ 65: the range is required and pack_format is only for older games.
                    put("min_format", buildJsonArray { add(JsonPrimitive(f.major)); add(JsonPrimitive(f.minor)) })
                    put("max_format", buildJsonArray { add(JsonPrimitive(f.major)); add(JsonPrimitive(f.minor)) })
                } else put("pack_format", f.major)
            }
            return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject { put("pack", pack) }) + "\n"
        }
    }
}
