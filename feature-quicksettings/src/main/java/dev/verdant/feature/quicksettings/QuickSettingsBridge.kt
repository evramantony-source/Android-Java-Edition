package dev.verdant.feature.quicksettings

import android.content.Context
import dev.verdant.core.install.VersionJson
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.install.LenientJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong
import java.util.jar.JarFile
import java.util.zip.ZipFile

/** The panel's side of the options bridge: command files in, state.properties out. */
class BridgeClient(gameDir: File) {
    val dir = File(gameDir, BRIDGE_DIR)

    data class State(
        /** "waiting" (game not ready yet), "ready" (live changes work) or "unsupported". */
        val status: String,
        val namespace: String,
        val error: String,
        val values: Map<String, String>,
        val results: Map<String, String>,
        val seq: Long,
    ) {
        val live get() = status == "ready"
    }

    fun state(): State? {
        val f = File(dir, "state.properties")
        if (!f.isFile) return null
        val p = Properties()
        runCatching { f.inputStream().use { p.load(it) } }.getOrElse { return null }
        val names = p.stringPropertyNames()
        return State(
            status = p.getProperty("status").orEmpty(),
            namespace = p.getProperty("namespace").orEmpty(),
            error = p.getProperty("error").orEmpty(),
            values = names.filter { it.startsWith("value.") }.associate { it.removePrefix("value.") to p.getProperty(it) },
            results = names.filter { it.startsWith("result.") }.associate { it.removePrefix("result.") to p.getProperty(it) },
            seq = p.getProperty("seq")?.toLongOrNull() ?: 0,
        )
    }

    /** Sends one command and waits for the game's answer (null: no answer in time, e.g. no bridge in this launch). */
    suspend fun send(lines: Map<String, String>, timeoutMs: Long = 6_000): State? = withContext(Dispatchers.IO) {
        if (!dir.isDirectory) return@withContext null
        val n = seq.incrementAndGet()
        val tmp = File(dir, "cmd-$n.tmp")
        tmp.writeText(lines.entries.joinToString("\n") { (k, v) -> "$k=$v" } + "\n")
        if (!tmp.renameTo(File(dir, "cmd-$n.properties"))) return@withContext null
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            state()?.takeIf { it.seq == n }?.let { return@withContext it }
            delay(100)
        }
        File(dir, "cmd-$n.properties").delete()
        null
    }

    suspend fun refresh() = send(mapOf("get" to "1"))

    companion object {
        const val BRIDGE_DIR = ".verdant/bridge"
        // Process-wide and increasing, so a reopened panel never reuses a number the game has answered.
        private val seq = AtomicLong(System.currentTimeMillis())
    }
}

/** What the launcher does for quick settings around a launch. None of it may stop a launch. */
object QuickSettingsLaunch {
    private const val ASSET = "quicksettings/options-bridge.jar"
    private const val PREMAIN = "dev.verdant.bridge.OptionsBridge"

    /**
     * Before a launch (game not running): writes the changes kept for this launch, clears the
     * bridge folder and returns the JVM argument that adds the bridge, or nothing if the agent jar
     * can't be put in place and checked (a broken -javaagent would stop the JVM, so it is only
     * added when the jar opens and names the expected entry point).
     */
    fun prepare(context: Context, gameDir: File, withAgent: Boolean = true, log: (String) -> Unit = {}): List<String> {
        runCatching { PendingOptions(gameDir).apply().takeIf { it.isNotEmpty() }?.let { log("Quick settings: applied for this launch: ${it.keys.joinToString()}") } }
            .onFailure { log("Quick settings: couldn't apply the saved changes (${it.message})") }
        if (!withAgent) return emptyList()
        return runCatching {
            val bridge = File(gameDir, BridgeClient.BRIDGE_DIR).apply { mkdirs() }
            bridge.listFiles().orEmpty().forEach { it.delete() }
            val jar = File(context.filesDir, ASSET)
            val bytes = context.assets.open(ASSET).use { it.readBytes() }
            if (!jar.isFile || jar.length() != bytes.size.toLong() || !jar.readBytes().contentEquals(bytes)) {
                jar.parentFile?.mkdirs()
                val tmp = File(jar.path + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(jar)) { jar.delete(); tmp.renameTo(jar) }
            }
            val premain = JarFile(jar).use { it.manifest?.mainAttributes?.getValue("Premain-Class") }
            check(premain == PREMAIN) { "agent jar has Premain-Class $premain" }
            check(!jar.absolutePath.contains('=')) { "agent path contains '='" }
            listOf("-javaagent:${jar.absolutePath}=${bridge.absolutePath}")
        }.getOrElse {
            log("Quick settings: live changes off for this launch (${it.message}); changes apply on the next launch")
            emptyList()
        }
    }

    /**
     * Whether live changes can work for [mcVersion]: Mojang publishes mappings for 1.14.4–1.21.11,
     * and 26.x isn't obfuscated (no mappings, released after the last obfuscated version). Older
     * versions get no agent at all; their changes always apply on the next launch.
     */
    fun liveCapable(paths: LauncherPaths, mcVersion: String): Boolean = runCatching {
        val o = LenientJson.parseToJsonElement(paths.versionJson(mcVersion).readText()).jsonObject
        val mappings = o["downloads"]?.jsonObject?.get("client_mappings") != null
        val released = o["releaseTime"]?.jsonPrimitive?.content.orEmpty()
        mappings || released >= UNOBFUSCATED_SINCE
    }.getOrDefault(false)

    /** Minecraft 1.21.11 (the last obfuscated release) came out 2025-12-09; everything after is in Mojang's names. */
    private const val UNOBFUSCATED_SINCE = "2025-12-10"

    /** The resolution scale set from the in-game panel, taken (and removed) before a launch. */
    fun takeResolutionScale(gameDir: File): Int? {
        val store = PendingOptions(gameDir)
        val v = store.read()[PendingOptions.RESOLUTION]?.toIntOrNull() ?: return null
        store.remove(PendingOptions.RESOLUTION)
        return v.coerceIn(25, 300)
    }

    /**
     * After the launch has started, in the background: writes names.properties for versions whose
     * code isn't in Mojang's names (1.14.4–1.21.11), from Mojang's client mappings (downloaded once
     * from the URL and SHA-1 in the version JSON) plus Fabric's intermediary or Forge's MCPConfig
     * tables when that loader is installed. Minecraft 26.x needs nothing: it isn't obfuscated.
     */
    suspend fun resolveNames(paths: LauncherPaths, mcVersion: String, loader: LoaderType, gameDir: File, log0: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val log: (String) -> Unit = { m -> log0(m); runCatching { File(gameDir, "${BridgeClient.BRIDGE_DIR}/names.log").appendText(m + "\n") } }
        runCatching {
            val out = File(gameDir, "${BridgeClient.BRIDGE_DIR}/names.properties")
            val cacheDir = File(paths.root, "cache/quicksettings").apply { mkdirs() }
            val cached = File(cacheDir, "names-v2-$mcVersion-${loader.name.lowercase()}.properties")
            if (cached.isFile) { cached.copyTo(out, overwrite = true); return@runCatching }
            val vj = LenientJson.decodeFromString(VersionJson.serializer(), paths.versionJson(mcVersion).readText())
            val dl = vj.downloads?.get("client_mappings")
            if (dl == null || dl.url.isBlank()) { log("Quick settings: Minecraft $mcVersion uses Mojang's names; no mappings needed"); return@runCatching }
            val txt = File(cacheDir, "mappings-$mcVersion.txt")
            if (!txt.isFile) Http.download(Mirrors.urlsFor(dl.url), txt, dl.sha1, dl.size)
            val official = txt.bufferedReader().use { BridgeNames.official(it) }
            val spaces = linkedMapOf<String, Map<String, BridgeNames.Ref>>("official" to official)
            if (loader == LoaderType.FABRIC || loader == LoaderType.QUILT) {
                intermediaryJar(paths, mcVersion)?.let { jar ->
                    ZipFile(jar).use { z ->
                        z.getEntry("mappings/mappings.tiny")?.let { e -> spaces["intermediary"] = z.getInputStream(e).bufferedReader().use { BridgeNames.intermediary(official, it) } }
                    }
                }
            }
            if (loader == LoaderType.FORGE || loader == LoaderType.NEOFORGE) {
                mcpConfig(paths, mcVersion)?.let { zip ->
                    ZipFile(zip).use { z ->
                        (z.getEntry("config/joined.tsrg") ?: z.getEntry("joined.tsrg"))?.let { e -> spaces["srg"] = z.getInputStream(e).bufferedReader().use { BridgeNames.srg(official, it) } }
                    }
                }
            }
            val text = BridgeNames.properties(spaces)
            cached.writeText(text)
            out.parentFile?.mkdirs()
            out.writeText(text)
            log("Quick settings: names ready (${spaces.entries.joinToString { "${it.key} ${it.value.size}" }})")
        }.onFailure { log("Quick settings: live changes unavailable for this launch (${it.message})") }
    }

    private fun intermediaryJar(paths: LauncherPaths, mc: String): File? =
        // Quilt Loader runs on Fabric's intermediary names too.
        File(paths.libraries, "net/fabricmc/intermediary/$mc").takeIf { it.isDirectory }?.listFiles { f -> f.name.endsWith(".jar") }?.maxByOrNull { it.length() }

    private fun mcpConfig(paths: LauncherPaths, mc: String): File? =
        File(paths.libraries, "de/oceanlabs/mcp/mcp_config").listFiles { f -> f.isDirectory && (f.name == mc || f.name.startsWith("$mc-")) }
            .orEmpty().sortedByDescending { it.name }
            .firstNotNullOfOrNull { d -> d.listFiles { f -> f.name.endsWith(".zip") }?.firstOrNull() }
}
