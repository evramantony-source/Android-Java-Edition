package dev.verdant.core.compat

import dev.verdant.core.net.Http
import java.io.File
import java.io.InputStream

/**
 * Keeps `compat/overrides.json` current: [refresh] downloads it from the repository's main branch
 * and stores it in the launcher folder when it parses; [current] reads that copy, or the one built
 * into the APK when there is none (first start offline) or it is damaged.
 */
class CompatStore(private val cacheFile: File, private val bundled: () -> InputStream?) {
    @Volatile private var memo: Pair<Long, CompatFile>? = null

    suspend fun refresh(): Boolean = runCatching {
        val text = Http.getString(listOf(URL))
        CompatJson.parse(text) // never replace a good copy with one that doesn't parse
        cacheFile.parentFile?.mkdirs()
        val tmp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(cacheFile)) { cacheFile.writeText(text); tmp.delete() }
        memo = null
        true
    }.getOrDefault(false)

    fun current(): CompatFile {
        val stamp = if (cacheFile.isFile) cacheFile.lastModified() else 0L
        memo?.let { (s, f) -> if (s == stamp) return f }
        val cached = if (cacheFile.isFile) runCatching { cacheFile.readText().let { it to CompatJson.parse(it) } }.getOrNull() else null
        val builtIn by lazy { runCatching { bundled()?.use { CompatJson.parse(it.reader().readText()) } }.getOrNull() }
        val file = cached?.let { (text, parsed) ->
            // A downloaded copy older than a section the app knows (no key at all) leaves that section to the built-in copy.
            fun lacks(key: String) = !text.contains("\"$key\"")
            var f = parsed
            if (lacks("androidMods")) f = f.copy(androidMods = builtIn?.androidMods.orEmpty())
            if (lacks("loaderRules")) f = f.copy(loaderRules = builtIn?.loaderRules.orEmpty())
            if (lacks("testedLoaders")) f = f.copy(testedLoaders = builtIn?.testedLoaders.orEmpty())
            f
        } ?: builtIn ?: CompatFile()
        memo = stamp to file
        return file
    }

    /** Where the copy in use came from, for Diagnostics. */
    fun source(): String = if (cacheFile.isFile) "downloaded ${java.util.Date(cacheFile.lastModified())}" else "built into the app"

    companion object {
        /** The file on the repository's main branch; edit it on GitHub to change every install. */
        const val URL = "https://raw.githubusercontent.com/evramantony-source/Android-Java-Edition/main/compat/overrides.json"
    }
}
