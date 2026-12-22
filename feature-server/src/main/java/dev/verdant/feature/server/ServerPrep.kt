package dev.verdant.feature.server

import dev.verdant.core.install.GameInstaller
import dev.verdant.core.install.InstallProgress
import dev.verdant.core.install.LenientJson
import dev.verdant.core.install.ProgressListener
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.install.VersionJson
import dev.verdant.core.install.loader.ForgeLikeProvider
import dev.verdant.core.install.loader.JavaJob
import dev.verdant.core.install.loader.JavaRunner
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.jar.JarFile

/** How to start a prepared server: Java arguments after the memory flags, and the Java it needs. */
data class ServerLaunch(val args: List<String>, val javaMajor: Int, val summary: String)

class ServerException(message: String) : Exception(message)

/**
 * Gets the server for an instance ready in its server folder (D-120). Files come only from
 * official sources, each checked against the SHA-1 its source publishes:
 * - vanilla: Mojang's server jar from the version JSON;
 * - Fabric/Quilt: the loader's own server profile from its meta service, libraries from the
 *   loader's Maven (with their `.sha1`), plus Mojang's server jar;
 * - Forge/NeoForge (1.17+): the loader's official installer run with `--installServer`, which
 *   downloads and checks its own files.
 */
class ServerPrep(
    private val paths: LauncherPaths,
    private val games: GameInstaller,
    private val vanilla: VanillaInstaller,
    private val runner: JavaRunner,
) {
    suspend fun prepare(instance: Instance, dir: File, log: (String) -> Unit): ServerLaunch = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val listener = ProgressListener { p: InstallProgress -> log(p.stage) }
        // The client install gives the version JSON (server jar URL and SHA-1, Java version) and the loader profile.
        games.ensureInstalled(instance, skipIntegrity = true, listener = listener)
        val version = readJson(instance.mcVersion) ?: throw ServerException("Minecraft ${instance.mcVersion} isn't installed.")
        val java = version.javaVersion?.majorVersion ?: 8
        when (instance.loader) {
            LoaderType.VANILLA -> {
                val jar = serverJar(version, dir, listener)
                ServerLaunch(listOf("-cp", jar.absolutePath, mainClass(jar), "nogui"), java, "Minecraft ${instance.mcVersion} server")
            }
            LoaderType.FABRIC, LoaderType.QUILT -> fabricLike(instance, version, dir, java, listener)
            LoaderType.FORGE, LoaderType.NEOFORGE -> forgeLike(instance, dir, java, log)
            else -> throw ServerException("${instance.loader.display} servers aren't supported. Use a vanilla, Fabric, Quilt, Forge or NeoForge instance.")
        }
    }

    private fun readJson(id: String): VersionJson? = paths.versionJson(id).takeIf { it.isFile }?.let { runCatching { LenientJson.decodeFromString(VersionJson.serializer(), it.readText()) }.getOrNull() }

    /** Mojang's server jar for [version] (SHA-1 checked), as `server.jar`. */
    private suspend fun serverJar(version: VersionJson, dir: File, listener: ProgressListener): File {
        val d = version.downloads?.get("server") ?: throw ServerException("Mojang offers no server for Minecraft ${version.id}.")
        val jar = File(dir, "server.jar")
        listener.onProgress(InstallProgress("Downloading the Minecraft server"))
        vanilla.runTasks(listOf(VanillaInstaller.FileTask(Mirrors.urlsFor(d.url), jar, d.sha1, d.size)), listener)
        return jar
    }

    private fun mainClass(jar: File): String = JarFile(jar).use { it.manifest?.mainAttributes?.getValue("Main-Class") }
        ?: throw ServerException("The server jar has no main class.")

    private suspend fun fabricLike(instance: Instance, version: VersionJson, dir: File, java: Int, listener: ProgressListener): ServerLaunch {
        val loader = instance.loaderVersion ?: throw ServerException("This instance has no ${instance.loader.display} version.")
        val meta = if (instance.loader == LoaderType.QUILT) "https://meta.quiltmc.org/v3" else "https://meta.fabricmc.net/v2"
        listener.onProgress(InstallProgress("Downloading the ${instance.loader.display} server profile"))
        val text = Http.getString(Mirrors.urlsFor("$meta/versions/loader/${instance.mcVersion}/$loader/server/json"))
        val profile = LenientJson.decodeFromString(VersionJson.serializer(), text)
        val tasks = vanilla.libraryTasks(profile)
        vanilla.runTasks(tasks, listener)
        val jar = serverJar(version, dir, listener)
        val main = profile.mainClass ?: throw ServerException("The ${instance.loader.display} server profile has no main class.")
        val cp = (tasks.map { it.target.absolutePath } + jar.absolutePath).joinToString(":")
        // The loader finds the game in server.jar (it unpacks Mojang's bundler jar itself).
        val gameProp = if (instance.loader == LoaderType.QUILT) "-Dloader.gameJarPath=${jar.absolutePath}" else "-Dfabric.gameJarPath=${jar.absolutePath}"
        return ServerLaunch(listOf(gameProp, "-cp", cp, main, "nogui"), java, "${instance.loader.display} $loader server for Minecraft ${instance.mcVersion}")
    }

    private suspend fun forgeLike(instance: Instance, dir: File, java: Int, log: (String) -> Unit): ServerLaunch {
        val v = instance.loaderVersion ?: throw ServerException("This instance has no ${instance.loader.display} version.")
        val args = findArgs(dir, v)
        if (args == null) {
            val url = when {
                instance.loader == LoaderType.FORGE -> "${ForgeLikeProvider.FORGE_MAVEN}/net/minecraftforge/forge/$v/forge-$v-installer.jar"
                v.startsWith("1.20.1-") -> "${ForgeLikeProvider.NEOFORGE_MAVEN}/net/neoforged/forge/$v/forge-$v-installer.jar"
                else -> "${ForgeLikeProvider.NEOFORGE_MAVEN}/net/neoforged/neoforge/$v/neoforge-$v-installer.jar"
            }
            val installer = File(paths.root, "cache/installers/${instance.loader.name.lowercase()}-$v-installer.jar")
            log("Downloading the ${instance.loader.display} installer")
            // No SHA-1 given: runTasks reads the Maven .sha1 next to the jar and checks against it.
            vanilla.runTasks(listOf(VanillaInstaller.FileTask(Mirrors.urlsFor(url), installer, null, -1)), ProgressListener { log(it.stage) })
            log("Installing the ${instance.loader.display} server (this takes a few minutes)")
            val r = runner.run(JavaJob(listOf("-jar", installer.absolutePath, "--installServer", dir.absolutePath), java, dir, "Installing ${instance.loader.display} server")) { log(it) }
            if (!r.ok) throw ServerException("The ${instance.loader.display} server installer failed (exit ${r.exitCode}).\n" + r.logTail.takeLast(8).joinToString("\n"))
        }
        val unix = findArgs(dir, v) ?: throw ServerException(
            "${instance.loader.display} $v didn't create a server start file. Servers for Forge before 1.17 aren't supported.",
        )
        val user = File(dir, "user_jvm_args.txt").takeIf { it.isFile }?.let { ServerFiles.argFile(it.readText()) }.orEmpty()
            .filterNot { it.startsWith("-Xmx") || it.startsWith("-Xms") } // memory comes from the app's setting
        return ServerLaunch(user + ServerFiles.argFile(unix.readText()) + "nogui", java, "${instance.loader.display} $v server")
    }

    /** `libraries/.../<version>/unix_args.txt`, written by modern Forge/NeoForge server installs. */
    private fun findArgs(dir: File, v: String): File? = File(dir, "libraries").takeIf { it.isDirectory }?.walkTopDown()
        ?.firstOrNull { it.name == "unix_args.txt" && it.parentFile?.name?.let { p -> p == v || v.endsWith(p) || p.endsWith(v) } == true }
}
