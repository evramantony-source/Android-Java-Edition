package dev.verdant.core.install

import dev.verdant.core.paths.LauncherPaths
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/** What a clean-up removed. */
data class CleanResult(val files: Int, val bytes: Long, val failed: Int)

/**
 * Zalith's game asset cleaner: deletes files in `assets/objects` that no installed version's
 * asset index lists. Like upstream (its issue #617), libraries are left alone. If any installed
 * version's asset index can't be read, nothing is deleted, because the files it needs can't be
 * told apart from unused ones.
 */
object AssetCleaner {

    class CannotCleanException(message: String) : Exception(message)

    /** Asset index ids the installed versions use, following `inheritsFrom`. */
    fun usedIndexIds(versions: File): Set<String> {
        val jsons = versions.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { dir ->
            val f = File(dir, "${dir.name}.json")
            if (!f.isFile) null else dir.name to (runCatching { LenientJson.parseToJsonElement(f.readText()).jsonObject }.getOrNull()
                ?: throw CannotCleanException("The version file of ${dir.name} can't be read. Repair or delete that version first."))
        }.toMap()
        fun indexOf(id: String, depth: Int = 0): String? {
            val o = jsons[id] ?: return null
            val own = (o["assetIndex"] as? JsonObject)?.let { (it["id"] as? JsonPrimitive)?.contentOrNull } ?: (o["assets"] as? JsonPrimitive)?.contentOrNull
            if (own != null || depth > 8) return own
            return (o["inheritsFrom"] as? JsonPrimitive)?.contentOrNull?.let { indexOf(it, depth + 1) }
        }
        return jsons.keys.mapNotNull { indexOf(it) }.toSet()
    }

    /** Object hashes listed by the asset indexes [ids]. */
    fun usedHashes(indexes: File, ids: Set<String>): Set<String> = ids.flatMap { id ->
        val f = File(indexes, "$id.json")
        if (!f.isFile) throw CannotCleanException("The asset index $id is missing. Start that game version once (or repair it) before cleaning up.")
        val objects = runCatching { LenientJson.parseToJsonElement(f.readText()).jsonObject["objects"] as? JsonObject }.getOrNull()
            ?: throw CannotCleanException("The asset index $id can't be read. Repair the version that uses it first.")
        objects.values.mapNotNull { ((it as? JsonObject)?.get("hash") as? JsonPrimitive)?.contentOrNull?.lowercase() }
    }.toSet()

    /** Files under `assets/objects` no installed version needs. */
    fun unused(paths: LauncherPaths): List<File> {
        val objects = File(paths.assets, "objects")
        if (!objects.isDirectory) return emptyList()
        val used = usedHashes(File(paths.assets, "indexes"), usedIndexIds(paths.versions))
        return objects.walkTopDown().filter { it.isFile && it.name.lowercase() !in used }.toList()
    }

    fun clean(paths: LauncherPaths, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): CleanResult {
        val files = unused(paths)
        var bytes = 0L; var removed = 0; var failed = 0
        files.forEachIndexed { i, f ->
            val size = f.length()
            if (f.delete()) { removed++; bytes += size } else failed++
            if (i % 200 == 0) onProgress(i, files.size)
        }
        // Empty hash folders.
        File(paths.assets, "objects").listFiles { f -> f.isDirectory }?.forEach { d -> if (d.list()?.isEmpty() == true) d.delete() }
        onProgress(files.size, files.size)
        return CleanResult(removed, bytes, failed)
    }
}
