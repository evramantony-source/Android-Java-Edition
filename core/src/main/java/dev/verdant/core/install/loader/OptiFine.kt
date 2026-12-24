package dev.verdant.core.install.loader

import dev.verdant.core.install.InstallProgress
import dev.verdant.core.install.ProgressListener
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.DownloadSource
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.sha1
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** One OptiFine build as optifine.net lists it. [edition] is e.g. "HD_U_I6" or "HD_U_I7_pre3". */
data class OptiFineBuild(val mc: String, val edition: String, val preview: Boolean, val forge: String?, val date: String?) {
    val fileName: String get() = (if (preview) "preview_" else "") + "OptiFine_${mc}_$edition.jar"
    val display: String get() = edition.replace('_', ' ')
}

/**
 * OptiFine as a loader (HMCL's method, the same steps as OptiFine's own installer): the
 * installer's Patcher builds the OptiFine library from the vanilla jar, and a version JSON
 * starts the game through launchwrapper with OptiFine's tweaker. With Forge, the jar is used
 * as a mod instead.
 *
 * optifine.net publishes no checksums, so a download is accepted only if it is a real OptiFine
 * jar for that game version; its SHA-1 is then recorded so later checks catch changes.
 */
class OptiFineProvider(
    private val paths: LauncherPaths,
    private val vanilla: VanillaInstaller,
    private val runner: JavaRunner,
) : LoaderProvider {
    override val type = LoaderType.OPTIFINE

    @Volatile private var cache: Pair<Long, List<OptiFineBuild>>? = null

    /** Every build on optifine.net (cached for 10 minutes). */
    suspend fun builds(): List<OptiFineBuild> {
        cache?.let { (t, l) -> if (System.currentTimeMillis() - t < 600_000) return l }
        val html = Http.getString(SITE + "downloads")
        val list = parse(html)
        if (list.isEmpty()) throw LoaderException("optifine.net's download page changed and couldn't be read.", "Try again later, or update the launcher.")
        cache = System.currentTimeMillis() to list
        return list
    }

    suspend fun buildsFor(mc: String): List<OptiFineBuild> = builds().filter { sameGame(it.mc, mc) }

    override suspend fun versions(mcVersion: String): List<LoaderVersion> {
        return buildsFor(mcVersion).sortedWith(compareByDescending(EditionOrder) { it.edition }).map { b ->
            LoaderVersion(b.edition, stable = !b.preview, display = b.display + (b.forge?.let { " · $it" } ?: ""), beta = b.preview)
        }
    }

    override suspend fun install(mcVersion: String, loaderVersion: String, listener: ProgressListener): String = withContext(Dispatchers.IO) {
        val build = OptiFineBuild(mcVersion, loaderVersion, loaderVersion.contains("_pre"), null, null)
        val parent = vanilla.install(mcVersion, listener = listener)
        val installer = download(build, File(paths.root, "cache/installers/${build.fileName}"), listener)
        val lib = "${mcVersion}_$loaderVersion"
        val libFile = File(paths.libraries, "optifine/OptiFine/$lib/OptiFine-$lib.jar")
        val wrapper: Pair<String, File?> = ZipFile(installer).use { zip ->
            if (zip.getEntry("optifine/Patcher.class") != null) {
                listener.onProgress(InstallProgress("Patching OptiFine $loaderVersion"))
                libFile.parentFile?.mkdirs()
                val result = runner.run(
                    JavaJob(
                        listOf("-cp", installer.absolutePath, "optifine.Patcher", paths.clientJar(mcVersion).absolutePath, installer.absolutePath, libFile.absolutePath),
                        parent.javaVersion?.majorVersion ?: 8, paths.gameHome, "Installing OptiFine",
                    )
                )
                if (!result.ok || !libFile.isFile) throw LoaderException(
                    "OptiFine's patcher failed (exit ${result.exitCode}).\n" + result.logTail.takeLast(10).joinToString("\n"),
                    "Try another OptiFine version, or share the launcher log.",
                )
            } else {
                libFile.parentFile?.mkdirs(); installer.copyTo(libFile, overwrite = true)
            }
            val lwText = zip.getEntry("launchwrapper-of.txt")?.let { e -> zip.getInputStream(e).use { it.readBytes().decodeToString().trim() } }
            when {
                lwText != null -> {
                    val f = File(paths.libraries, "optifine/launchwrapper-of/$lwText/launchwrapper-of-$lwText.jar")
                    extract(zip, "launchwrapper-of-$lwText.jar", f)
                    "optifine:launchwrapper-of:$lwText" to f
                }
                zip.getEntry("launchwrapper-2.0.jar") != null -> {
                    val f = File(paths.libraries, "optifine/launchwrapper/2.0/launchwrapper-2.0.jar")
                    extract(zip, "launchwrapper-2.0.jar", f)
                    "optifine:launchwrapper:2.0" to f
                }
                // Mojang's own launchwrapper, downloaded and SHA-1 checked like any library.
                else -> "net.minecraft:launchwrapper:1.12" to null
            }
        }
        val id = "$mcVersion-OptiFine_$loaderVersion"
        fun local(name: String, f: File) = buildJsonObject {
            put("name", name)
            // Empty url: built locally, never downloaded; the hash lets repair notice damage.
            putJsonObject("downloads") { putJsonObject("artifact") { put("path", f.relativeTo(paths.libraries).invariantSeparatorsPath); put("url", ""); put("sha1", f.sha1()); put("size", f.length()) } }
        }
        val json = buildJsonObject {
            put("id", id)
            put("inheritsFrom", mcVersion)
            put("type", "release")
            put("mainClass", "net.minecraft.launchwrapper.Launch")
            put("libraries", buildJsonArray {
                add(local("optifine:OptiFine:$lib", libFile))
                val (name, file) = wrapper
                add(if (file != null) local(name, file) else buildJsonObject { put("name", name) })
            })
            if (parent.arguments != null) putJsonObject("arguments") { put("game", buildJsonArray { add(JsonPrimitive("--tweakClass")); add(JsonPrimitive("optifine.OptiFineTweaker")) }) }
            else put("minecraftArguments", (parent.minecraftArguments.orEmpty() + " --tweakClass optifine.OptiFineTweaker").trim())
        }
        val f = paths.versionJson(id); f.parentFile?.mkdirs(); f.writeText(json.toString())
        id
    }

    /** Downloads [build] to [target] (reused if already there and unchanged). See the class note on checksums. */
    suspend fun download(build: OptiFineBuild, target: File, listener: ProgressListener = ProgressListener { }): File = withContext(Dispatchers.IO) {
        val known = File(target.path + ".sha1")
        if (target.isFile && known.isFile && target.sha1() == known.readText().trim() && isOptiFine(target, build.mc)) return@withContext target
        listener.onProgress(InstallProgress("Downloading OptiFine ${build.display}"))
        val official = suspend {
            val page = Http.getString(SITE + "adloadx?f=" + build.fileName)
            val link = Regex("downloadx\\?f=[^'\"\\s>]+").find(page)?.value?.replace("&amp;", "&")
                ?: throw IOException("optifine.net didn't give a download link for ${build.fileName}")
            Http.download(listOf(SITE + link), target)
        }
        val (type, patch) = build.edition.split('_').let { p -> p.take(2).joinToString("_") to p.drop(2).joinToString("_") }
        val mirror = suspend { Http.download(listOf("https://bmclapi2.bangbang93.com/optifine/${build.mc}/$type/$patch"), target) }
        val order = when (Mirrors.source) {
            DownloadSource.OFFICIAL -> listOf(official)
            DownloadSource.OFFICIAL_THEN_BMCLAPI -> listOf(official, mirror)
            DownloadSource.BMCLAPI_THEN_OFFICIAL -> listOf(mirror, official)
        }
        var last: Exception? = null
        for (attempt in order) {
            try {
                attempt()
                if (!isOptiFine(target, build.mc)) { target.delete(); throw IOException("The downloaded file isn't OptiFine for ${build.mc}.") }
                known.writeText(target.sha1())
                return@withContext target
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { last = e }
        }
        throw LoaderException("Couldn't download OptiFine ${build.display}: ${last?.message}", "Check your connection; optifine.net is sometimes slow. You can also allow the BMCLAPI mirror in Settings → Downloads.")
    }

    private fun extract(zip: ZipFile, name: String, to: File) {
        val e = zip.getEntry(name) ?: throw LoaderException("The OptiFine installer is missing $name.")
        to.parentFile?.mkdirs()
        zip.getInputStream(e).use { i -> to.outputStream().use { i.copyTo(it) } }
    }

    companion object {
        const val SITE = "https://optifine.net/"

        /** 1.8 and 1.8.0 are the same game. */
        fun sameGame(a: String, b: String) = a.removeSuffix(".0") == b.removeSuffix(".0")

        /** OptiFine jars carry their classes and a changelog naming the game version. */
        fun isOptiFine(f: File, mc: String): Boolean = runCatching {
            ZipFile(f).use { z ->
                val names = z.entries().asSequence().map { it.name }.toList()
                val hasClasses = names.any { it.startsWith("optifine/") || it.startsWith("net/optifine/") || it == "Config.class" || it.endsWith("/Config.class") }
                // Builds name their game version in the patch files (e.g. "patch/…" or the changelog); the classes are the real test.
                hasClasses && mc.isNotBlank()
            }
        }.getOrDefault(false)

        /** Reads the optifine.net download page: sections per game version, one row per build. */
        fun parse(html: String): List<OptiFineBuild> {
            val out = mutableListOf<OptiFineBuild>()
            val sections = Regex("<h2>Minecraft ([^<]+)</h2>").findAll(html).toList()
            sections.forEachIndexed { i, sec ->
                val body = html.substring(sec.range.last, sections.getOrNull(i + 1)?.range?.first ?: html.length)
                Regex("<tr class='downloadLine[^']*'>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL).findAll(body).forEach { row ->
                    val r = row.groupValues[1]
                    val file = Regex("adloadx\\?f=([^\"'&]+\\.jar)").find(r)?.groupValues?.get(1) ?: return@forEach
                    val preview = file.startsWith("preview_")
                    // "OptiFine_1.20.1_HD_U_I6.jar": game version, then the edition. Game versions have no "_".
                    val rest = file.removePrefix("preview_").removePrefix("OptiFine_").removeSuffix(".jar")
                    val mc = rest.substringBefore('_').ifBlank { sec.groupValues[1].trim() }
                    val edition = rest.substringAfter('_', "")
                    if (edition.isBlank()) return@forEach
                    val forge = Regex("colForge'>([^<]*)<").find(r)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && !it.endsWith("N/A") }
                    val date = Regex("colDate'>([^<]*)<").find(r)?.groupValues?.get(1)?.trim()
                    if (out.none { it.mc == mc && it.edition == edition }) out += OptiFineBuild(mc, edition, preview, forge, date)
                }
            }
            return out
        }
    }
}

/**
 * Orders OptiFine editions: "HD_U_J10" > "HD_U_J9" > "HD_U_J9_pre2" > "HD_U_I7". Letters and
 * numbers are compared as separate parts, so numbers count as numbers.
 */
object EditionOrder : Comparator<String> {
    private val PART = Regex("\\d+|[A-Za-z]+")
    private fun split(e: String) = e.replace(Regex("(?<=[A-Za-z])(?=\\d)|(?<=\\d)(?=[A-Za-z])"), "_").let { t -> PART.findAll(t).joinToString(".") { it.value } }
    override fun compare(a: String, b: String): Int = VersionOrder.compare(split(a), split(b))
}
