package dev.verdant.launcher.ci

import androidx.activity.ComponentActivity
import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.core.content.pm.ShortcutManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.verdant.core.backup.BackupStore
import dev.verdant.core.content.ContentInstaller
import dev.verdant.core.content.FakeCurseForge
import dev.verdant.core.repo.ContentKind
import dev.verdant.core.content.ContentSources
import dev.verdant.core.content.InstallTarget
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.UpdateChecker
import dev.verdant.core.content.best
import dev.verdant.core.install.GameInstaller
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.launch.LaunchState
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.launcher.launch.LaunchCoordinator
import dev.verdant.ui.util.InstanceShortcuts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/**
 * Test hook for `.github/workflows/launch-test.yml`. Exists only in debug builds
 * (`app/src/debug`), so release APKs never contain it.
 *
 * `adb shell am start -n <pkg>/dev.verdant.launcher.ci.CiActivity --es scenario launch --es version 1.20.1`
 *
 * Every result is a logcat line under tag `VerdantCI` (`RESULT <scenario> PASS|FAIL <detail>`), and
 * is appended to `files/ci/results.txt`.
 */
@AndroidEntryPoint
class CiActivity : ComponentActivity() {
    @Inject lateinit var accounts: AccountRepository
    @Inject lateinit var instances: InstanceRepository
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var launcher: LaunchCoordinator
    @Inject lateinit var games: GameInstaller
    @Inject lateinit var backups: BackupStore
    @Inject lateinit var sources: ContentSources
    @Inject lateinit var contentInstaller: ContentInstaller
    @Inject lateinit var updates: UpdateChecker
    @Inject lateinit var curseForge: dev.verdant.core.content.CurseForgeSource
    @Inject lateinit var curseForgeKeys: dev.verdant.core.content.CurseForgeKeyStore
    @Inject lateinit var catalog: dev.verdant.core.install.VersionCatalog
    @Inject lateinit var paths: dev.verdant.core.paths.LauncherPaths
    @Inject lateinit var sync: dev.verdant.feature.sync.SyncManager
    @Inject lateinit var server: dev.verdant.feature.server.ServerManager
    @Inject lateinit var modpacks: dev.verdant.core.content.modpack.ModpackInstaller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        val extras = intent.extras ?: Bundle()
        val scenario = extras.getString("scenario") ?: "launch"
        // Android can create this activity twice for one start (it is translucent and finishes at
        // once); two runs of one scenario would race on the same instance folder.
        // It must stay open (Android 14 freezes a process with no visible activity); it just
        // doesn't start the scenario again.
        // "run" tells two deliberate starts apart (the device test launches several versions in one process).
        if (!started.add(scenario + (extras.getString("run") ?: ""))) {
            Log.i(TAG, "scenario $scenario already running, not starting it again")
            return
        }
        val runner = Runner(applicationContext, this)
        scope.launch {
            runCatching { runner.run(scenario, extras) }
                .onFailure { runner.result(scenario, false, "${it::class.java.simpleName}: ${it.message}") ; Log.e(TAG, "scenario failed", it) }
            // Stay open until the checks finish: Android 14 freezes a process that has no visible
            // activity left, which stopped the checks halfway.
            if (scenario != "launch") current?.let { act -> act.runOnUiThread { act.finish() } }
        }
    }

    private class Runner(val context: Context, val a: CiActivity) {
        fun log(msg: String) {
            Log.i(TAG, msg)
            runCatching { File(context.filesDir, "ci").apply { mkdirs() }.resolve("results.txt").appendText("$msg\n") }
        }
        fun result(name: String, pass: Boolean, detail: String) = log("RESULT $name ${if (pass) "PASS" else "FAIL"} $detail")
        fun check(name: String, cond: Boolean, detail: String) { result(name, cond, detail); if (!cond) error("$name: $detail") }

        suspend fun account(): String {
            val acc = a.accounts.addOffline("CITest")
            a.accounts.setDefault(acc.id)
            log("ACCOUNT ${acc.id}")
            return acc.id
        }

        /**
         * [loaderBuild] is a build's number as people write it ("0.30.2"); without it the instance gets
         * the build the launcher itself picks in "Create instance", never one chosen here (D-121).
         */
        suspend fun instance(id: String, version: String, loader: LoaderType = LoaderType.VANILLA, loaderBuild: String? = null): Instance {
            a.instances.reload()
            a.instances.get(id)?.let { a.instances.delete(id) }
            val loaderVersion = if (loader == LoaderType.VANILLA) null else {
                val list = a.games.loaderVersions(loader, version)
                val pick = if (loaderBuild == null) list.firstOrNull { it.suggested } else list.firstOrNull { it.version == loaderBuild || it.display == loaderBuild }
                log("LOADERPICK ${loader.display} $version: ${pick?.version ?: "none"} (${if (loaderBuild == null) "the launcher's pick" else "asked for"}; ${list.size} builds, newest ${list.firstOrNull()?.version}, beta=${pick?.beta}, tested=${pick?.tested})")
                (pick ?: error("no ${loader.display} ${loaderBuild ?: "build that works"} for $version")).version
            }
            return a.instances.create("CI $version", version, loader = loader, loaderVersion = loaderVersion, id = id)
        }

        /** applyFix starts the launch again; stop it so the next check starts clean. */
        suspend fun settle() { repeat(3) { kotlinx.coroutines.delay(1500); a.launcher.cancel() } }

        suspend fun gameDir(inst: Instance): File = a.instances.gameDirFor(inst, a.settings.current().game)

        suspend fun run(scenario: String, e: Bundle) {
            log("SCENARIO $scenario")
            when (scenario) {
                "launch" -> launch(e)
                "precheck" -> precheck()
                "crash" -> crashScreen()
                "curseforge" -> curseForge()
                "backup" -> backup()
                "updates" -> updates()
                "shortcuts" -> shortcuts()
                "studio" -> studio()
                "sync" -> syncTest()
                "server" -> serverTest(scenario, e2eVersion(), LoaderType.VANILLA)
                "server-fabric" -> serverTest(scenario, e2eVersion(), LoaderType.FABRIC)
                "server-forge" -> serverTest(scenario, e2eVersion(), LoaderType.FORGE)
                "server-neoforge" -> serverTest(scenario, "1.21.1", LoaderType.NEOFORGE)
                else -> result(scenario, false, "unknown scenario")
            }
        }

        // --------------------------------------------------------------- launch (matrix rows)

        suspend fun launch(e: Bundle) {
            val version = e.getString("version") ?: error("version extra missing")
            // "fabric", "quilt", "forge", "neoforge", "optifine", "legacy_fabric", "cleanroom"; else vanilla.
            val loader = e.getString("loader")?.uppercase()?.let { n -> LoaderType.entries.firstOrNull { it.name == n } } ?: LoaderType.VANILLA
            val api = e.getString("api") ?: "opengl"
            val acc = account()
            // Modpack rows: "modrinth:<slug>" or "curseforge:<project id>", installed like Browse does.
            var inst = e.getString("modpack")?.takeIf { it.isNotBlank() }?.let { modpack(it, version, loader) }
                ?: instance("ci-" + InstanceRepository.slug("$version-${loader.name}-$api"), version, loader, e.getString("loaderVersion")?.ifBlank { null })
            e.getString("profile")?.takeIf { it.isNotBlank() }?.let { modProfile(inst, it) }
            inst = a.instances.update(inst.id) {
                it.copy(settings = it.settings.copy(
                    graphicsApi = api, ramMb = e.getString("ram")?.toIntOrNull() ?: 2048,
                    // Display test: the instance's resolution scale in percent (else the global one).
                    resolutionScale = e.getString("scale")?.toIntOrNull(),
                    // A renderer's id or name (e.g. "GL4ES"); stored as the uniqueId the settings use.
                    renderer = e.getString("renderer")?.ifBlank { null }?.let { r ->
                        dev.verdant.engine.renderer.Renderers.all.firstOrNull { it.uniqueId == r || it.id == r || it.name.equals(r, true) || it.name.startsWith("$r ", true) }?.uniqueId ?: r
                    },
                ))
            } ?: inst
            log("GAMEDIR ${gameDir(inst).absolutePath}")
            log("INSTANCE ${inst.id} ${inst.mcVersion} ${inst.loader} ${inst.loaderVersion ?: ""} api=$api")
            e.getString("pack")?.takeIf { it.isNotBlank() }?.let { inst = resourcePack(inst, if (it == "1") setOf("texture", "lang", "model") else it.split(',').toSet()) }
            // Seeds: a world made from a saved seed, opened straight away (quick play).
            val join = if (e.getString("seed") == "1") {
                val world = dev.verdant.core.home.Worlds.createSeedWorld(gameDir(inst), "Verdant CI seed", dev.verdant.core.home.Worlds.parseSeed("verdant"), 0)
                log("SEED world ${world.name} seed=${dev.verdant.core.home.Worlds.parseSeed("verdant")}")
                dev.verdant.core.launch.QuickJoin(world = world.name)
            } else null
            var last = ""
            val job = scope.launch {
                a.launcher.state.collect { s ->
                    val line = when (s) {
                        is LaunchState.Working -> "STEP ${s.step}"
                        is LaunchState.Started -> "STARTED ${s.notes.joinToString("; ")}"
                        is LaunchState.Failed -> "FAILED ${s.reason} ${s.fix ?: ""}"
                        is LaunchState.NeedsAttention -> "ATTENTION ${s.issues.joinToString { it.id }}"
                        LaunchState.Idle -> "IDLE"
                    }
                    if (line != last) { last = line; log(line) }
                }
            }
            a.launcher.launch(inst.id, acc, skipChecks = true, join = join)
            val end = a.launcher.state.first { it is LaunchState.Started || it is LaunchState.Failed }
            when (end) {
                is LaunchState.Started -> result("launch", true, "game process started (title screen is checked from latest.log)")
                is LaunchState.Failed -> result("launch", false, "${end.reason} ${end.fix ?: ""}")
                else -> Unit
            }
            job.cancel()
            if (end is LaunchState.Started && e.getString("quick") == "1") quickCheck(inst)
        }

        /**
         * In-game quick settings, live: once the title screen is up, changes render distance and
         * GUI scale through the options bridge (what the panel does) and checks that the game took
         * them and saved them to options.txt with its own save().
         */
        suspend fun quickCheck(inst: Instance) {
            val gd = gameDir(inst)
            val latest = File(gd, "logs/latest.log")
            val title = Regex("Sound engine started|Created: \\d+x\\d+x\\d+ minecraft:textures/atlas/(blocks|gui)")
            val up = kotlinx.coroutines.withTimeoutOrNull(20 * 60_000L) {
                while (!(latest.isFile && title.containsMatchIn(latest.readText()))) kotlinx.coroutines.delay(5000)
                true
            }
            if (up != true) return result("quick-live", false, "the title screen wasn't reached")
            kotlinx.coroutines.delay(5000)
            val client = dev.verdant.feature.quicksettings.BridgeClient(gd)
            var s: dev.verdant.feature.quicksettings.BridgeClient.State? = null
            kotlinx.coroutines.withTimeoutOrNull(240_000L) {
                while (true) {
                    s = client.refresh()
                    if (s?.live == true || s?.status == "unsupported" && File(gd, ".verdant/bridge/names.properties").isFile) break
                    kotlinx.coroutines.delay(4000)
                }
            }
            File(gd, ".verdant/bridge/names.log").takeIf { it.isFile }?.readLines()?.forEach { log("QUICK names: $it") }
            log("QUICK state: ${s?.status} namespace=${s?.namespace} error=${s?.error} values=${s?.values}")
            val st = s
            if (st?.live != true) return result("quick-live", false, "bridge not live: ${st?.status ?: "no answer"} ${st?.error.orEmpty()}")
            val r = client.send(mapOf("set.renderDistance" to "5", "set.guiScale" to "1"))
                ?: return result("quick-live", false, "no answer to the change")
            log("QUICK set: results=${r.results} values=${r.values}")
            if (r.results["renderDistance"] != "ok" || r.values["renderDistance"] != "5") return result("quick-live", false, "render distance: ${r.results} ${r.values}")
            if (r.results["guiScale"] != "ok" || r.values["guiScale"] != "1") return result("quick-live", false, "GUI scale: ${r.results} ${r.values}")
            val saved = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                while (true) {
                    val o = dev.verdant.feature.quicksettings.PendingOptions.readOptions(File(gd, "options.txt"))
                    if (o["renderDistance"] == "5" && o["guiScale"] == "1") break
                    kotlinx.coroutines.delay(1000)
                }
                true
            }
            result("quick-live", saved == true, "namespace ${r.namespace}: render distance 5 and GUI scale 1 applied" + if (saved == true) " and saved to options.txt" else ", but options.txt didn't change")
        }

        /**
         * Installs a real modpack the way Browse does (ContentActions.installModpack): the newest
         * release of the pack for [version] and [loader], its file downloaded and SHA-1 checked,
         * then ModpackInstaller, which downloads every mod (SHA-1 checked) and installs the game
         * and loader. The checks: the instance has the pack's version and loader, and every mod
         * file the pack lists is in the mods folder.
         */
        suspend fun modpack(spec: String, version: String, loader: LoaderType): Instance {
            val platform = if (spec.substringBefore(':') == "curseforge") dev.verdant.core.content.Platform.CURSEFORGE else dev.verdant.core.content.Platform.MODRINTH
            // "<slug>!<text>": mods whose file name contains <text> are turned off before the launch.
            val id = spec.substringAfter(':').substringBefore('!')
            val turnOff = spec.substringAfter('!', "")
            val src = runCatching { a.sources[platform] }.getOrElse {
                result("modpack-install", false, "SKIP ${platform.name}: ${it.message}"); throw it
            }
            val loaderName = loader.name.lowercase()
            val versions = src.versions(id, version, listOf(loaderName))
            // A pack can publish several loaders under one version filter; keep the one asked for.
            val v = versions.filter { pv -> pv.loaders.any { it.equals(loaderName, true) } && version in pv.gameVersions }.best()
                ?: versions.best() ?: error("$spec has no version for $version $loaderName")
            val file = v.files.firstOrNull { it.primary && (it.fileName.endsWith(".mrpack") || it.fileName.endsWith(".zip")) }
                ?: v.files.first { it.fileName.endsWith(".mrpack") || it.fileName.endsWith(".zip") }
            log("MODPACK $spec ${v.versionNumber} (${v.gameVersions.joinToString()} ${v.loaders.joinToString()}) file=${file.fileName} ${file.size} bytes")
            val tmp = File(a.paths.root, "cache/modpacks/${file.fileName}")
            val started = System.currentTimeMillis()
            dev.verdant.core.net.Http.download(listOf(file.url ?: error("${file.fileName} has no download URL")), tmp, file.sha1 ?: error("no SHA-1"), file.size)
            val format = if (platform == dev.verdant.core.content.Platform.MODRINTH) dev.verdant.core.content.modpack.PackFormat.MRPACK else dev.verdant.core.content.modpack.PackFormat.CURSEFORGE
            val info = a.modpacks.inspect(tmp)
            // Every client file the pack lists must end up in the instance, byte for byte (the
            // installer checks SHA-1 while downloading; this checks nothing was skipped).
            val expected = if (format == dev.verdant.core.content.modpack.PackFormat.MRPACK) java.util.zip.ZipFile(tmp).use { z ->
                dev.verdant.core.content.modpack.Packs.mrpackInfo(z.getInputStream(z.getEntry(dev.verdant.core.content.modpack.Packs.MR_INDEX)).readBytes().decodeToString())
                    .second.filterNot { it.clientUnsupported }.map { it.path }
            } else emptyList()
            var lastStage = ""
            val res = try {
                a.modpacks.install(tmp, "CI pack $id", dev.verdant.core.content.modpack.PackSource(format, id, v.versionNumber, platform, id, v.id)) { st, _ ->
                    if (st != lastStage) { lastStage = st; log("PACKSTEP $st") }
                }
            } finally { tmp.delete() }
            val inst = res.instance
            val mods = File(gameDir(inst), "mods").listFiles().orEmpty().filter { it.isFile && (it.name.endsWith(".jar") || it.name.endsWith(".jar.disabled")) }
            log("MODPACK installed ${inst.id} mc=${inst.mcVersion} ${inst.loader} ${inst.loaderVersion ?: ""} mods=${mods.size} files=${info.downloads} manual=${res.manual.size} in ${(System.currentTimeMillis() - started) / 1000}s")
            val missing = expected.filterNot { File(gameDir(inst), it).isFile }
            check("modpack-files", missing.isEmpty(), "${expected.size - missing.size}/${expected.size} pack files present${if (missing.isEmpty()) "" else "; missing: " + missing.take(5).joinToString()}")
            check("modpack-version", inst.mcVersion == info.mcVersion && inst.loader == info.loader,
                "instance ${inst.mcVersion} ${inst.loader}, pack ${info.mcVersion} ${info.loader} ${info.loaderVersion ?: ""}")
            check("modpack-loader-version", info.loader == LoaderType.VANILLA || inst.loaderVersion != null, "loader version ${inst.loaderVersion}")
            check("modpack-mods", mods.isNotEmpty(), "${mods.size} mod files")
            // Fabric/Quilt profiles reuse the vanilla version's jar; Forge/NeoForge make their own profile too.
            check("modpack-game-installed", a.paths.versionJson(inst.versionId).isFile && a.paths.clientJar(inst.mcVersion).isFile,
                "profile ${inst.versionId} and the ${inst.mcVersion} client jar")
            if (turnOff.isNotBlank()) {
                val off = mods.filter { it.name.contains(turnOff, ignoreCase = true) && dev.verdant.core.content.SameMod.turnOff(it) }
                check("modpack-turned-off", off.isNotEmpty(), "turned off for this row: ${off.map { it.name }}")
            }
            result("modpack-install", true, "${v.versionNumber}: ${mods.size} mods, ${inst.loader} ${inst.loaderVersion ?: ""}")
            return inst
        }

        /**
         * Mod profiles: makes the starter profiles from the installed mods exactly as the instance
         * page does and switches to [starter] ("performance", "shaders", "all"); the game then
         * starts with that profile, so a profile that left a mod without its dependency fails the row.
         */
        suspend fun modProfile(inst: Instance, starter: String): Unit = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val dir = gameDir(inst)
            val store = dev.verdant.feature.modprofiles.ModProfiles(dir)
            val before = dev.verdant.core.repo.InstanceFiles.content(dir, dev.verdant.core.repo.ContentKind.MODS).map { it.displayName }.toSet()
            val starters = dev.verdant.feature.modprofiles.Starters.generate(dir)
            val mine = store.capture(name = "My setup")
            store.save(dev.verdant.feature.modprofiles.ProfileFile(listOf(mine) + starters, active = mine.id, startersMade = true))
            log("PROFILES ${starters.joinToString { "${it.starter}=${it.enabledMods}/${it.mods.size}" }}")
            val p = starters.firstOrNull { it.starter == starter }
            check("mod-profile-made", p != null, "starter '$starter' among ${starters.map { it.starter }}")
            val r = store.switchTo(p!!.id)
            val after = dev.verdant.core.repo.InstanceFiles.content(dir, dev.verdant.core.repo.ContentKind.MODS)
            check("mod-profile-files", after.map { it.displayName }.toSet() == before, "same ${before.size} mod files after the switch (renamed only)")
            check("mod-profile-state", after.all { it.enabled == (p.mods[it.displayName] ?: it.enabled) } && r.failed.isEmpty(),
                "on=${r.turnedOn} off=${r.turnedOff} failed=${r.failed}")
            log("PROFILE ${p.name}: off=${after.filter { !it.enabled }.joinToString { it.displayName }}")
            result("mod-profile", true, "${p.name}: ${after.count { it.enabled }}/${after.size} mods on")
        }

        /**
         * Resource Pack Creator, the "Test in game" path: installs the version (the normal checked
         * download), makes a pack from its own jar with one texture changed, a string and an item
         * model, then installs it into the game folder and turns it on.
         */
        suspend fun resourcePack(instance: Instance, parts: Set<String>): Instance {
            val inst = a.games.ensureInstalled(instance, false) { }
            val jarFile = a.paths.clientJar(inst.versionId)
            val store = dev.verdant.core.packs.PackStore(File(context.cacheDir, "ci-packs").apply { deleteRecursively() })
            dev.verdant.core.packs.VanillaJar(jarFile).use { jar ->
                val format = jar.format ?: error("no pack format in ${jarFile.name}")
                val p = store.create("Verdant CI pack", "Made by the CI hook", inst.versionId, format)
                val tex = jar.textures.first { it.startsWith("block") && it.contains("dirt") }
                if ("texture" in parts) {
                    val img = dev.verdant.studio.Png.decode(jar.texture(tex)!!)!!
                    for (y in 0 until img.height) for (x in 0 until img.width) img[x, y] = 0xFFE53935.toInt()
                    val png = dev.verdant.studio.Png.encode(img)
                    log("PACK texture $tex ${img.width}x${img.height} png=${png.size} bytes head=${png.take(8).joinToString(" ") { "%02x".format(it) }}")
                    p.saveTexture(tex, png, jar.textureMeta(tex))
                }
                if ("lang" in parts) jar.english()?.let { en -> p.saveLang(dev.verdant.core.packs.Lang(en.code, en.legacy, mapOf(en.entries.keys.first() to "Verdant"))) }
                if ("model" in parts) jar.itemModelParent(true)?.let { parent -> jar.textures.firstOrNull { it.startsWith("item") && it.contains("stick") }?.let { st -> p.saveItemModel("stick", parent, st.removeSuffix(".png")) } }
                val zip = File(context.cacheDir, "ci-packs/${p.zipName()}")
                p.export(zip)
                dev.verdant.core.packs.PackInstaller.install(gameDir(inst), zip, format, enable = true)
                val opts = File(gameDir(inst), "options.txt").readLines().firstOrNull { it.startsWith("resourcePacks:") }
                log("PACK format=${format.label} (${format.source}) parts=$parts options: $opts")
            }
            return inst
        }

        // --------------------------------------------------------------- P6-1 pre-launch checker

        suspend fun precheck() {
            val acc = account()
            val totalMb = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / (1 shl 20)
            var inst = instance("ci-precheck", e2eVersion())
            inst = a.instances.update(inst.id) { it.copy(settings = it.settings.copy(ramMb = (totalMb + 4096).toInt())) }!!
            a.launcher.launch(inst.id, acc)
            val s = withTimeout(120_000) { a.launcher.state.first { it is LaunchState.NeedsAttention || it is LaunchState.Failed || it is LaunchState.Started } }
            a.launcher.cancel()
            check("precheck-memory-listed", s is LaunchState.NeedsAttention && s.issues.any { it.id == "memory-high" },
                "first issue: ${(s as? LaunchState.NeedsAttention)?.issues?.joinToString { it.id } ?: s.toString()}")
            val fix = (s as LaunchState.NeedsAttention).issues.first { it.id == "memory-high" }.fix as LaunchFix.SetMemory
            a.launcher.applyFix(inst.id, acc, fix)
            withTimeout(30_000) { while (a.instances.get(inst.id)?.settings?.ramMb != fix.mb) kotlinx.coroutines.delay(200) }
            settle()
            check("precheck-memory-fix", a.instances.get(inst.id)?.settings?.ramMb == fix.mb, "memory set to ${fix.mb} MB")

            // A Forge mod in a Fabric instance.
            var fab = instance("ci-precheck-fabric", e2eVersion(), LoaderType.FABRIC)
            val mods = File(gameDir(fab), "mods").apply { mkdirs() }
            ZipOutputStream(File(mods, "forge-only.jar").outputStream()).use { z ->
                z.putNextEntry(ZipEntry("META-INF/mods.toml"))
                z.write("modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\n[[mods]]\nmodId=\"ciforgeonly\"\nversion=\"1.0\"\n".toByteArray())
                z.closeEntry()
            }
            fab = a.instances.update(fab.id) { it.copy(settings = it.settings.copy(ramMb = 1024)) }!!
            a.launcher.launch(fab.id, acc)
            val s2 = withTimeout(120_000) { a.launcher.state.first { it is LaunchState.NeedsAttention || it is LaunchState.Failed || it is LaunchState.Started } }
            a.launcher.cancel()
            val issue = (s2 as? LaunchState.NeedsAttention)?.issues?.firstOrNull { it.id == "mods-loader" }
            check("precheck-other-loader", issue != null, "issues: ${(s2 as? LaunchState.NeedsAttention)?.issues?.joinToString { it.id } ?: s2.toString()}")
            a.launcher.applyFix(fab.id, acc, issue!!.fix!!)
            withTimeout(30_000) { while (!File(mods, "forge-only.jar.disabled").isFile) kotlinx.coroutines.delay(200) }
            settle()
            check("precheck-disable-mod", File(mods, "forge-only.jar.disabled").isFile && !File(mods, "forge-only.jar").exists(), "mod renamed to .disabled")

            // Smart mod advice (D-118): a missing dependency (installed from Modrinth by the fix) and a mod on the Android list.
            fun fabricJar(name: String, json: String) = ZipOutputStream(File(mods, name).outputStream()).use { z ->
                z.putNextEntry(ZipEntry("fabric.mod.json")); z.write(json.toByteArray()); z.closeEntry()
            }
            fabricJar("ci-needs-sodium.jar", """{"schemaVersion":1,"id":"cineedssodium","version":"1.0","depends":{"sodium":"*","minecraft":"1.20.x","fabricloader":">=0.14"}}""")
            fabricJar("ci-physics.jar", """{"schemaVersion":1,"id":"physicsmod","version":"1.0"}""")
            suspend fun attention(): LaunchState {
                val st = withTimeout(120_000) { a.launcher.state.first { it is LaunchState.NeedsAttention || it is LaunchState.Failed || it is LaunchState.Started } }
                a.launcher.cancel()
                return st
            }
            a.launcher.launch(fab.id, acc)
            val s3 = attention()
            val ids3 = (s3 as? LaunchState.NeedsAttention)?.issues?.map { it.id }.orEmpty()
            check("advice-listed", "advice-missing:sodium" in ids3 && "advice-android:physicsmod" in ids3, "issues: ${ids3.ifEmpty { listOf(s3.toString()) }.joinToString()}")
            val install = (s3 as LaunchState.NeedsAttention).issues.first { it.id == "advice-missing:sodium" }.fix as LaunchFix.InstallMod
            fun sodiumJar() = mods.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().firstOrNull { dev.verdant.core.repo.ModMetadata.read(it)?.id == "sodium" }
            a.launcher.applyFix(fab.id, acc, install)
            // The fix downloads Sodium (SHA-1 checked), then starts the launch again, which stops at the Android-list mod.
            val s4 = attention()
            val ids4 = (s4 as? LaunchState.NeedsAttention)?.issues?.map { it.id }.orEmpty()
            check("advice-install-dependency", sodiumJar() != null && "advice-missing:sodium" !in ids4,
                "installed ${sodiumJar()?.name ?: "nothing"}; state ${(s4 as? LaunchState.Failed)?.reason ?: ids4.joinToString()}")
            val android = (s4 as LaunchState.NeedsAttention).issues.first { it.id == "advice-android:physicsmod" }
            check("advice-android-plain", android.level == dev.verdant.core.launch.IssueLevel.BLOCKER && android.detail.contains("Android", true), android.detail)
            a.launcher.applyFix(fab.id, acc, android.fix!!)
            withTimeout(30_000) { while (!File(mods, "ci-physics.jar.disabled").isFile) kotlinx.coroutines.delay(200) }
            settle()
            check("advice-android-disable", File(mods, "ci-physics.jar.disabled").isFile, "Physics Mod disabled")
            log("ADVICE ok: ${sodiumJar()?.name}")

            // An instance an earlier version of the app made with Quilt 0.24.0: stopped, and updated with one tap (D-121).
            val newest = a.catalog.load().latestRelease
            var old = instance("ci-precheck-quilt", newest, LoaderType.QUILT, "0.24.0")
            old = a.instances.update(old.id) { it.copy(settings = it.settings.copy(ramMb = 1024)) }!!
            a.launcher.launch(old.id, acc)
            val s5 = attention()
            val loaderIssue = (s5 as? LaunchState.NeedsAttention)?.issues?.firstOrNull { it.id == "loader-old" }
            check("loader-old-listed", loaderIssue?.level == dev.verdant.core.launch.IssueLevel.BLOCKER && loaderIssue.fix is LaunchFix.UpdateLoader,
                "Quilt 0.24.0 on $newest: ${loaderIssue?.title ?: s5.toString()} | ${loaderIssue?.detail} | ${loaderIssue?.fix}")
            val want = a.games.loaderVersions(LoaderType.QUILT, newest).first { it.suggested }.version
            a.launcher.applyFix(old.id, acc, loaderIssue!!.fix!!)
            withTimeout(30_000) { while (a.instances.get(old.id)?.loaderVersion == "0.24.0") kotlinx.coroutines.delay(200) }
            settle()
            check("loader-update", a.instances.get(old.id)?.loaderVersion == want, "updated to ${a.instances.get(old.id)?.loaderVersion}, the launcher's pick is $want")
            result("precheck", true, "all checks passed")
        }

        /**
         * The crash screen with the logs of a loader that failed before latest.log had anything to say.
         * scripts/ci/emulator-run.sh then reads the screen (crash-ui-check.py) at two font sizes.
         */
        suspend fun crashScreen() {
            account()
            a.settings.update { it.copy(firstRunDone = true) } // a fresh emulator would show the welcome page instead
            val inst = instance("ci-crash", a.catalog.load().latestRelease, LoaderType.QUILT, "0.24.0")
            val logs = File(gameDir(inst), "logs").apply { mkdirs() }
            val start = "[19:42:05] [main/INFO]: Loading Minecraft ${inst.mcVersion} with Quilt Loader 0.24.0\n[19:42:05] [main/INFO]: Mappings not present!\n"
            File(logs, "latest.log").writeText(start)
            File(logs, "launcher_latest.log").writeText(start + "java.lang.reflect.InvocationTargetException\n\tat mio.Wrapper.main(Wrapper.java:21)\n" +
                "Caused by: java.lang.IllegalArgumentException: Unsupported class file major version 69\n\tat org.objectweb.asm.ClassReader.<init>(ClassReader.java:200)\n\t... 2 more\n")
            context.startActivity(android.content.Intent(context, dev.verdant.launcher.MainActivity::class.java)
                .putExtra(dev.verdant.launcher.game.GameActivity.EXTRA_EXIT_CODE, 1)
                .putExtra(dev.verdant.launcher.game.GameActivity.EXTRA_GAME_DIR, gameDir(inst).absolutePath)
                .putExtra(dev.verdant.launcher.game.GameActivity.EXTRA_INSTANCE_ID, inst.id)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            kotlinx.coroutines.delay(3000)
            result("crash", true, "crash screen opened")
        }

        /**
         * CurseForge without a real key: a small server in this process answers like CurseForge's
         * API and download hosts ([FakeCurseForge]). Everything else is the app's own code, with the
         * real Android Keystore and the real game install for the modpack. Then the launcher opens
         * on Browse without a key, and scripts/ci/curseforge-ui.py drives the screens.
         */
        suspend fun curseForge() {
            account()
            a.settings.update { it.copy(firstRunDone = true, browsePlatform = "CURSEFORGE") }
            val cf = kotlinx.coroutines.withContext(Dispatchers.IO) { FakeCurseForge().start() } // stays up for the screens
            a.curseForge.base = cf.base
            dev.verdant.core.net.CurseForgeAuth.isHost = cf.isHost
            val curse = dev.verdant.core.content.Platform.CURSEFORGE
            val problem = dev.verdant.core.net.CurseForgeAuth.KEY_PROBLEM
            suspend fun message(block: suspend () -> Unit): String = try { block(); "no error" } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { e.message ?: e.toString() }

            a.curseForgeKeys.remove()
            message { a.sources[curse] }.let { check("curseforge-no-key", it == problem && cf.hits.isEmpty(), "\"$it\", ${cf.hits.size} requests sent") }

            a.curseForgeKeys.save("an-invalid-key")
            message { a.sources[curse].search(dev.verdant.core.content.SearchQuery("jei")) }.let { check("curseforge-invalid-key", it == problem, "search: \"$it\"") }
            val jei = cf.file(9102)
            message { dev.verdant.core.net.Http.download(listOf(cf.base.removeSuffix("/v1") + "/edge/9102/jei-2.jar"), File(context.cacheDir, "jei.jar"), FakeCurseForge.sha1(jei.bytes), jei.bytes.size.toLong()) }
                .let { check("curseforge-invalid-key-download", it.startsWith(problem) && "Size mismatch" !in it, "download: \"$it\"") }

            a.curseForgeKeys.save(FakeCurseForge.KEY)
            a.curseForge.testKey(null)
            val keyFile = File(context.noBackupFilesDir, "curseforge.key")
            check("curseforge-key-encrypted", keyFile.isFile && FakeCurseForge.KEY !in keyFile.readText(), "the Keystore-encrypted file has ${keyFile.length()} bytes")

            val hit = a.sources[curse].search(dev.verdant.core.content.SearchQuery("enough", ProjectType.MOD, "1.20.1", listOf("fabric"))).hits.singleOrNull()
            check("curseforge-search", hit?.id == "238222", "found ${hit?.title}")

            val inst = instance("ci-curseforge", "1.20.1", LoaderType.FABRIC)
            val dir = gameDir(inst)
            val target = InstallTarget(dir, "1.20.1", listOf("fabric"), ProjectType.MOD)
            fun mods(d: File) = File(d, "mods").list().orEmpty().sorted()
            a.contentInstaller.install(a.contentInstaller.plan(target, hit!!))
            check("curseforge-mod", mods(dir) == listOf("fabric-api-1.jar", "jei-2.jar"), "mod and required dependency: ${mods(dir)}")
            a.contentInstaller.install(a.contentInstaller.plan(target, cf.summary(500002)))
            val far = cf.hits.last { it.path.startsWith("/cdn") }
            check("curseforge-key-dropped", "far-1.jar" in mods(dir) && far.host == "localhost" && far.key == null, "after a redirect to ${far.host} the key was ${if (far.key == null) "not sent" else "SENT"}")

            val packInst = modpack("curseforge:600001", "1.20.1", LoaderType.FABRIC)
            val packDir = gameDir(packInst)
            val waiting = dev.verdant.core.content.modpack.ManualDownloads.list(packDir)
            check("curseforge-modpack", mods(packDir) == listOf("fabric-api-1.jar", "jei-2.jar") && File(packDir, "config/mock.txt").isFile, "mods ${mods(packDir)}")
            check("curseforge-blocked", waiting.singleOrNull()?.pageUrl == "https://www.curseforge.com/minecraft/mc-mods/closed-mod/files/9201" && cf.hits.none { "9201/" in it.path && !it.path.startsWith("/v1") },
                "left to the player: ${waiting.map { it.pageUrl }}")
            val picked = File(context.cacheDir, "closed-1 (1).jar").apply { writeBytes(cf.file(9201).bytes) }
            val added = dev.verdant.core.content.modpack.ManualDownloads.import(packDir, picked, picked.name)
            check("curseforge-blocked-import", added is dev.verdant.core.content.modpack.ManualDownloads.Result.Added && "closed-1.jar" in mods(packDir), "$added")

            // A pack that lists CurseForge files for its Missing Mods Checker, whose window never shows on
            // Android (Better MC): Play stops instead of freezing, and the fix gets what CurseForge allows.
            val acc = account()
            val waits = instance("ci-pack-files", "1.20.1", LoaderType.FABRIC).let { i -> a.instances.update(i.id) { it.copy(settings = it.settings.copy(ramMb = 1024)) } ?: i }
            val waitsDir = gameDir(waits)
            File(waitsDir, "mods").mkdirs(); File(waitsDir, "config").mkdirs()
            File(waitsDir, "mods/checker.jar").writeBytes(FakeCurseForge.modJar(dev.verdant.core.content.modpack.PackFiles.CHECKER_ID, "Missing Mods Checker", "1.0.1"))
            File(waitsDir, "config/missing_mods_checker.json").writeText("""[
                {"displayName":"Mock Textures","pattern":"textures.zip","url":"https://www.curseforge.com/minecraft/texture-packs/mock-textures/download/9601","destination":"resourcepacks"},
                {"displayName":"Closed Mod","pattern":"closed-1.jar","url":"https://www.curseforge.com/minecraft/mc-mods/closed-mod/download/9201","destination":"mods"}]""")
            suspend fun stopped(): List<dev.verdant.core.launch.LaunchIssue> {
                val s = withTimeout(120_000) { a.launcher.state.first { it is LaunchState.NeedsAttention || it is LaunchState.Failed || it is LaunchState.Started } }
                return (s as? LaunchState.NeedsAttention)?.issues ?: error("Play didn't stop for the missing pack files: $s")
            }
            a.launcher.launch(waits.id, acc)
            val first = stopped()
            val get = first.firstOrNull { it.id == "pack-files" }?.fix
            check("pack-files-listed", get == LaunchFix.GetPackFiles(2) && first.any { it.id == "pack-files-checker" && it.fix == LaunchFix.DisableMods(listOf("checker.jar")) }, "issues: ${first.joinToString { "${it.id} ${it.fix}" }}")
            a.launcher.applyFix(waits.id, acc, get!!)
            withTimeout(60_000) { while (!File(waitsDir, "resourcepacks/textures.zip").isFile) kotlinx.coroutines.delay(200) }
            val second = stopped() // the fix presses Play again by itself
            check("pack-files-fetched", second.firstOrNull { it.id == "pack-files" }?.let { it.fix == null && "Closed Mod" in it.detail && "Mock Textures" !in it.detail } == true,
                "after the fix: ${second.firstOrNull { it.id == "pack-files" }?.detail}")
            a.launcher.cancel()

            // The key as text in any file the app wrote: settings, logs, instances, databases, caches.
            val roots = listOfNotNull(context.dataDir, context.getExternalFilesDir(null), context.externalCacheDir)
            val leaks = kotlinx.coroutines.withContext(Dispatchers.IO) {
                roots.flatMap { r -> r.walkTopDown().filter { it.isFile && it.length() in 1..8_000_000 && it.extension != "jar" }.filter { f -> runCatching { FakeCurseForge.KEY in f.readText(Charsets.ISO_8859_1) }.getOrDefault(false) }.toList() }
            }
            check("curseforge-key-not-in-files", leaks.isEmpty(), "files with the key as text: ${leaks.map { it.path }}")

            a.curseForgeKeys.remove()
            check("curseforge-key-removed", !keyFile.exists() && !a.curseForgeKeys.hasKey.value, "key file deleted")
            context.startActivity(android.content.Intent(context, dev.verdant.launcher.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            kotlinx.coroutines.delay(3000)
            result("curseforge", true, "all checks passed, launcher opened for the screen checks")
        }

        // --------------------------------------------------------------- Q6 local server (D-120)

        /**
         * Starts Mojang's vanilla server for the e2e version in the `:server` process, checks the
         * console (RCON) and the LAN announcement, joins it with the game client, then stops it.
         * The loader rows start that loader's official server instead and skip the client.
         */
        suspend fun serverTest(name: String, version: String, loader: LoaderType) {
            val acc = account()
            val inst = instance("ci-$name", version, loader).let { i -> a.instances.update(i.id) { it.copy(settings = it.settings.copy(ramMb = 1280)) } ?: i }
            log("GAMEDIR ${gameDir(inst).absolutePath}")
            val m = a.server
            m.save(inst.id, dev.verdant.feature.server.ServerSettings(eulaAccepted = true, onlineMode = false, ramMb = 768, viewDistance = 4, maxPlayers = 3, motd = "Verdant CI"))
            if (loader == LoaderType.FABRIC) {
                val mods = File(gameDir(inst), "mods").apply { mkdirs() }
                for ((id, env) in listOf("ci_both" to "*", "ci_client" to "client"))
                    java.util.zip.ZipOutputStream(File(mods, "$id.jar").outputStream()).use { z ->
                        z.putNextEntry(java.util.zip.ZipEntry("fabric.mod.json"))
                        z.write("""{"schemaVersion":1,"id":"$id","version":"1.0.0","name":"$id","environment":"$env"}""".toByteArray()); z.closeEntry()
                    }
            }
            var shown = 0
            val printer = scope.launch {
                m.state.collect { s -> s.console.drop(shown.coerceAtMost(s.console.size)).forEach { log("SERVER $it") }; shown = s.console.size }
            }
            // A LAN listener, as a friend's game on the same network would be.
            val lan = scope.async(Dispatchers.IO) {
                runCatching {
                    java.net.MulticastSocket(dev.verdant.feature.server.ServerService.LAN_PORT).use { sock ->
                        sock.soTimeout = 1000
                        sock.joinGroup(java.net.InetAddress.getByName(dev.verdant.feature.server.ServerService.LAN_GROUP))
                        val buf = ByteArray(1024)
                        val end = System.currentTimeMillis() + 20 * 60_000L
                        while (System.currentTimeMillis() < end) {
                            val p = java.net.DatagramPacket(buf, buf.size)
                            try { sock.receive(p) } catch (_: java.net.SocketTimeoutException) { continue }
                            val text = String(p.data, 0, p.length)
                            if (text.contains("[AD]25565[/AD]")) return@runCatching text
                        }
                        null
                    }
                }.getOrElse { "error: ${it.message}" }
            }
            m.start(inst.id)
            val ready = withTimeoutOrNull(15 * 60_000L) {
                m.state.first { it.status == dev.verdant.feature.server.ServerStatus.RUNNING || it.status == dev.verdant.feature.server.ServerStatus.FAILED }
            }
            check("server-started", ready?.status == dev.verdant.feature.server.ServerStatus.RUNNING, "status ${ready?.status} ${ready?.error ?: ""} ${ready?.summary ?: ""}")
            log("SERVER addresses ${ready!!.addresses.joinToString()}")

            m.command("say verdant-ci-hello")
            val said = withTimeoutOrNull(30_000) { m.state.first { s -> s.console.any { it.contains("verdant-ci-hello") && !it.startsWith(">") } }; true } == true
            check("server-console", said, "RCON command echoed in the console")
            val announce = withTimeoutOrNull(30_000) { lan.await() }
            // Multicast inside one emulator isn't guaranteed; reported, not required.
            result("server-lan-announce", true, if (announce != null && !announce.startsWith("error")) "received: $announce" else "not received on the emulator (${announce ?: "timeout"}); check on a real network")

            if (loader == LoaderType.FABRIC) {
                val lines = m.state.value.console
                check("server-mods", lines.any { it.contains("- ci_both 1.0.0") } && lines.none { it.contains("- ci_client") }, "the shared mod is loaded, the client-only one isn't")
            }
            if (loader == LoaderType.VANILLA) serverJoin(inst, acc)

            m.stop()
            // Loader servers can take longer to shut down.
            val stopped = withTimeoutOrNull(180_000) { m.state.first { !it.active } }
            check("server-stopped", stopped?.status == dev.verdant.feature.server.ServerStatus.STOPPED, "status ${stopped?.status} ${stopped?.error ?: ""}")
            check("server-world-saved", File(m.serverDir(inst.id), "world/level.dat").isFile, "world/level.dat written")
            printer.cancel()
            lan.cancel()
            result(name, true, "all checks passed")
        }

        suspend fun serverJoin(inst: Instance, acc: String) {
            val m = a.server
            // A client joins: Quick Play straight into the server.
            var last = ""
            val watch = scope.launch {
                a.launcher.state.collect { s ->
                    val line = when (s) {
                        is LaunchState.Working -> "STEP ${s.step}"
                        is LaunchState.Started -> "STARTED"
                        is LaunchState.Failed -> "FAILED ${s.reason}"
                        is LaunchState.NeedsAttention -> "ATTENTION ${s.issues.joinToString { it.id }}"
                        LaunchState.Idle -> "IDLE"
                    }
                    if (line != last) { last = line; log(line) }
                }
            }
            a.launcher.launch(inst.id, acc, skipChecks = true, join = dev.verdant.core.launch.QuickJoin(server = "127.0.0.1:25565"))
            val end = a.launcher.state.first { it is LaunchState.Started || it is LaunchState.Failed }
            watch.cancel()
            check("server-client-launch", end is LaunchState.Started, (end as? LaunchState.Failed)?.reason ?: "game started")
            val joined = withTimeoutOrNull(20 * 60_000L) { m.state.first { s -> s.console.any { it.contains("CITest joined the game") } }; true } == true
            check("server-client-joined", joined, "\"CITest joined the game\" in the server console")
            val listed = withTimeoutOrNull(30_000) { m.state.first { "CITest" in it.players }; true } == true
            check("server-player-list", listed, "players ${m.state.value.players}")
            m.command("kick CITest")
            kotlinx.coroutines.delay(3000)
            a.launcher.stopGame()
        }

        // --------------------------------------------------------------- Q5 backup & sync (D-119)

        suspend fun syncTest() {
            val folder = File(context.cacheDir, "ci-sync").apply { deleteRecursively(); mkdirs() }
            a.sync.setFolderPath(folder.absolutePath)
            a.sync.update { it.copy(autoAfterSession = false, keep = 3, includeLauncherSettings = true) }
            val inst = instance("ci-sync", e2eVersion())
            val game = gameDir(inst)
            fun world(data: String) {
                val w = File(game, "saves/CI World").apply { mkdirs() }
                File(w, "level.dat").writeText("level")
                File(w, "region").mkdirs(); File(w, "region/r.0.0.mca").writeText(data)
            }
            world("v1")
            val lines = a.sync.backup(listOf(inst.id))
            val root = File(folder, dev.verdant.feature.sync.SyncManager.ROOT)
            check("sync-backup", File(root, "instances/${inst.id}").listFiles { f -> f.name.endsWith(".zip") }.orEmpty().size == 1, lines.joinToString(" | "))
            check("sync-launcher-settings", File(root, "launcher").listFiles().orEmpty().any { it.name.startsWith("settings-") }, "launcher settings saved")
            check("sync-skip-unchanged", a.sync.backup(listOf(inst.id)).first().contains("nothing changed"), "second backup skipped")

            // A second device writing into the same folder: same instance, a different change.
            val stateFile = File(a.instances.folder(inst.id), dev.verdant.feature.sync.SyncEngine.STATE)
            val phoneState = stateFile.readText()
            val tablet = dev.verdant.feature.sync.SyncEngine(dev.verdant.feature.sync.FileSyncFolder(root), a.instances, "citablet", "CI Tablet", File(context.cacheDir, "ci-sync-cache"))
            world("v2-tablet")
            tablet.backup(inst, a.settings.current().game, includeMods = false, keep = 3)
            stateFile.writeText(phoneState) // this device never saw the tablet's copy
            world("v3-phone")
            val remote = a.sync.remote().first { it.syncId == inst.id }
            val tabletSnap = remote.snapshots.first { it.deviceId == "citablet" }
            val plan = a.sync.plan(tabletSnap)
            val status = plan.worlds.firstOrNull()?.status
            check("sync-conflict-detected", status == dev.verdant.feature.sync.WorldStatus.CONFLICT, "status $status")
            // Not choosing leaves this device's copy alone; "keep both" adds the tablet's copy beside it.
            a.sync.restore(plan, emptyMap(), settingsToo = false, mods = false)
            check("sync-no-silent-overwrite", File(game, "saves/CI World/region/r.0.0.mca").readText() == "v3-phone", "local world kept")
            a.sync.restore(plan, mapOf("CI World" to dev.verdant.feature.sync.WorldChoice.KEEP_BOTH), settingsToo = false, mods = false)
            check("sync-keep-both", File(game, "saves/CI World (CI Tablet)/region/r.0.0.mca").readText() == "v2-tablet" &&
                File(game, "saves/CI World/region/r.0.0.mca").readText() == "v3-phone", "both copies present")

            // Automatic backup after a play session.
            a.sync.update { it.copy(autoAfterSession = true) }
            val before = File(root, "instances/${inst.id}").listFiles { f -> f.name.endsWith(".zip") }.orEmpty().size
            world("v4-after-session")
            val t0 = a.sync.config.value.lastBackupAt
            a.sync.afterSession(inst.id)
            val finished = withTimeoutOrNull(90_000) { while (a.sync.config.value.lastBackupAt <= t0) kotlinx.coroutines.delay(500); true } == true
            val after = File(root, "instances/${inst.id}").listFiles { f -> f.name.endsWith(".zip") }.orEmpty().map { it.name }.sorted()
            check("sync-auto-after-session", finished && after.size > before,
                "finished=$finished zips $before -> ${after.size} ${after.joinToString()} | ${a.sync.config.value.lastMessage.replace("\n", " / ")}")
            a.sync.update { it.copy(autoAfterSession = false, folder = null) }
            result("sync", true, "all checks passed")
        }

        // --------------------------------------------------------------- P6-5 backups

        suspend fun backup() {
            val global = a.settings.current().game
            var inst = instance("ci-backup", e2eVersion())
            inst = a.instances.update(inst.id) { it.copy(settings = it.settings.copy(versionIsolation = true)) }!!
            val dir = gameDir(inst)
            val world = File(dir, "saves/World1").apply { mkdirs() }
            File(world, "level.dat").writeText("world-data")
            File(dir, "mods").mkdirs(); File(dir, "mods/keep.jar").writeText("jar")
            val b = a.backups.create(inst, global, note = "ci note")
            check("backup-create", a.backups.list(inst.id).any { it.file == b.file && it.info.note == "ci note" }, "backup listed with note, ${b.size} bytes")

            world.deleteRecursively(); File(dir, "mods/new-after-backup.jar").writeText("x")
            val replaced = a.backups.restore(b, replace = true, newName = null, global = global)
            val rdir = gameDir(replaced)
            check("backup-restore-replace", replaced.id == inst.id && File(rdir, "saves/World1/level.dat").readText() == "world-data" && !File(rdir, "mods/new-after-backup.jar").exists(),
                "world back, later file gone")

            val copy = a.backups.restore(b, replace = false, newName = "CI restored", global = global)
            check("backup-restore-new", copy.id != inst.id && File(gameDir(copy), "saves/World1/level.dat").isFile && File(gameDir(copy), "mods/keep.jar").isFile,
                "new instance ${copy.id}")

            val shared = File(context.cacheDir, "shared-backup.zip").also { b.file.copyTo(it, overwrite = true) }
            a.instances.delete(inst.id)
            val imported = a.backups.importFile(shared)
            check("backup-import", imported != null, "imported ${imported?.file?.name}")
            val back = a.backups.restore(imported!!, replace = true, newName = null, global = global)
            check("backup-import-restore", File(gameDir(back), "saves/World1/level.dat").isFile, "instance ${back.id} restored from shared file")
            a.instances.delete(copy.id)
            result("backup", true, "all checks passed")
        }

        // --------------------------------------------------------------- P6-6 update checker

        suspend fun updates() {
            val version = e2eVersion()
            val inst = instance("ci-updates", version, LoaderType.FABRIC)
            val dir = gameDir(inst)
            val target = InstallTarget(dir, version, listOf("fabric"), ProjectType.MOD)
            val installed = mutableListOf<String>()
            for (slug in listOf("lithium", "ferrite-core")) {
                val project = a.sources.modrinth.project(slug)
                val versions = a.sources.modrinth.versions(project.summary.id, version, listOf("fabric"))
                check("updates-$slug-versions", versions.size >= 2, "${versions.size} versions for $version")
                val oldest = versions.minBy { it.published }
                a.contentInstaller.install(a.contentInstaller.plan(target, project.summary, oldest))
                installed += (oldest.files.firstOrNull { it.primary } ?: oldest.files.first()).fileName
            }
            // The second mod is disabled: it must stay disabled after updating.
            val disabledName = installed[1]
            File(dir, "mods/$disabledName").renameTo(File(dir, "mods/$disabledName.disabled"))
            val found = a.updates.check(dir, version, listOf("fabric"), listOf(ContentKind.MODS))
            check("updates-found", found.size >= 2, "found ${found.joinToString { "${it.title} ${it.currentVersion} -> ${it.version.versionNumber}" }}")
            a.updates.apply(dir, found)
            val mods = File(dir, "mods").list().orEmpty().toSet()
            check("updates-replaced", installed[0] !in mods && "$disabledName.disabled" !in mods, "old files gone: $mods")
            check("updates-disabled-kept", mods.count { it.endsWith(".jar.disabled") } == 1 && mods.count { it.endsWith(".jar") } == 1, "files: $mods")
            result("updates", true, "all checks passed")
        }

        // --------------------------------------------------------------- P6-7 shortcuts

        suspend fun shortcuts() {
            val acc = account()
            var inst = instance("ci-shortcut", e2eVersion())
            a.instances.markLaunched(inst.id)
            inst = a.instances.get(inst.id)!!
            InstanceShortcuts.sync(context, a.instances.reload(), "gone")
            val dynamic = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
            check("shortcuts-recent", InstanceShortcuts.id(inst.id) in dynamic, "dynamic shortcuts: $dynamic")
            log("PIN_SUPPORTED ${InstanceShortcuts.pinSupported(context)}")

            // Opening the shortcut's intent starts that instance.
            a.launcher.cancel()
            context.startActivity(InstanceShortcuts.launchIntent(context, inst.id))
            val s = withTimeout(60_000) {
                a.launcher.state.first { it is LaunchState.Working && it.instanceId == inst.id || it is LaunchState.NeedsAttention && it.instanceId == inst.id || it is LaunchState.Failed && it.instanceId == inst.id }
            }
            settle()
            check("shortcuts-launch", s !is LaunchState.Failed, "shortcut started a launch of ${inst.id}: ${s::class.simpleName}")

            a.instances.delete(inst.id)
            InstanceShortcuts.sync(context, a.instances.reload(), "gone")
            val after = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
            check("shortcuts-deleted", InstanceShortcuts.id(inst.id) !in after, "dynamic shortcuts after delete: $after")
            result("shortcuts", true, "all checks passed (pinning needs the home screen's prompt; see TEST_REPORT)")
        }

        // --------------------------------------------------------------- Minecraft home: studio tools

        suspend fun studio() {
            // Skin Studio: PNG round trip through Android's codec, editing, the 3D renderer, the library, applying.
            val l = dev.verdant.studio.TextureLayout.skin(false)
            val e = dev.verdant.studio.TextureEditor(dev.verdant.studio.SkinTools.template(dev.verdant.studio.SkinTools.TEMPLATES[1], false), l)
            e.color = 0xFFFF0000.toInt(); e.mirror = true; e.apply(44, 20)
            val png = dev.verdant.studio.Png.encode(e.image)
            val back = dev.verdant.studio.Png.decode(png)
            check("skins-png", back == e.image && back!![39, 52] == 0xFFFF0000.toInt(), "PNG round trip keeps every pixel, mirror painted the left arm")
            val bmp = dev.verdant.studio.renderModel(dev.verdant.studio.PlayerModel.parts(false), listOf(e.image), 200, 250)
            val drawn = (0 until 200 step 4).sumOf { x -> (0 until 250 step 4).count { y -> (bmp.getPixel(x, y) ushr 24) != 0 } }
            check("skins-3d", drawn > 300, "3D model drew $drawn sampled pixels")
            val lib = dev.verdant.studio.SkinLibrary(File(context.cacheDir, "ci-skins").apply { deleteRecursively() })
            val entry = lib.save(png, "CI skin", false)
            check("skins-library", lib.png(entry.id)?.contentEquals(png) == true && lib.all().size == 1, "saved and read back")
            val accId = account()
            a.accounts.setSkin(accId, png.inputStream(), slim = false)
            val applied = a.accounts.get(accId)?.skinPath?.let { File(it) }
            check("skins-apply-offline", applied?.isFile == true && dev.verdant.studio.Png.decode(applied.readBytes()) == e.image, "offline account skin file: ${applied?.path}")
            // Cape Studio: a cape template, the elytra preview, and applying to the offline account.
            val cape = dev.verdant.studio.CapeTools.draw(dev.verdant.studio.CapeTools.STYLES[1])
            val capePng = dev.verdant.studio.Png.encode(cape)
            val elytra = dev.verdant.studio.renderModel(dev.verdant.studio.PlayerModel.parts(false, dev.verdant.studio.PlayerModel.Extra.ELYTRA), listOf(e.image, cape), 200, 250, dev.verdant.studio.PlayerModel.View(yaw = 180f))
            val wing = (0 until 200 step 4).sumOf { x -> (0 until 250 step 4).count { y -> elytra.getPixel(x, y).let { c -> (c ushr 24) != 0 && c and 0xFFFFFF == cape[2, 2] and 0xFFFFFF } } }
            a.accounts.setCape(accId, capePng.inputStream())
            val capeFile = a.accounts.get(accId)?.capePath?.let { File(it) }
            check("capes-apply-offline", capeFile?.isFile == true && dev.verdant.studio.Png.decode(capeFile.readBytes()) == cape, "offline account cape file: ${capeFile?.path}; elytra pixels in cape colour seen: $wing")
            // Mojang lookup is an outside service: a failure is reported, not fatal.
            runCatching { dev.verdant.core.auth.MojangPlayerApi().lookup("Notch") }
                .onSuccess { p -> log(if (p?.skinUrl != null) "INFO skins-mojang-lookup ok ${p.name} ${p.uuid}" else "WARN skins-mojang-lookup no skin: $p") }
                .onFailure { log("WARN skins-mojang-lookup ${it.message}") }
            // Skin & Cape Search: the MineSkin gallery and a texture download, both outside services.
            runCatching {
                val page = dev.verdant.core.skins.MineSkinApi().list("")
                val first = page.skins.first()
                val img = dev.verdant.studio.Png.decode(dev.verdant.core.auth.MojangPlayerApi().texture(first.imageUrl))?.let { dev.verdant.studio.SkinTools.normalize(it) }
                "${page.skins.size} skins, first ${first.uuid} decodes=${img != null}"
            }.onSuccess { log("INFO skin-search-gallery $it") }.onFailure { log("WARN skin-search-gallery ${it.message}") }
            // Worlds and Seeds on the device's own storage: a seed world, read back, zipped and restored.
            val home = File(context.cacheDir, "ci-home").apply { deleteRecursively(); mkdirs() }
            val seed = dev.verdant.core.home.Worlds.parseSeed("verdant")
            val world = dev.verdant.core.home.Worlds.createSeedWorld(home, "CI world", seed, 1)
            val details = dev.verdant.core.home.Worlds.details(world)
            check("worlds-seed", details.seed == seed && details.info.gameMode == 1, "seed ${details.seed} (wanted $seed), mode ${details.info.gameMode}")
            val backup = dev.verdant.core.home.Worlds.backup(world, File(home, "backups"))
            val restored = dev.verdant.core.home.Worlds.restore(backup, home)
            check("worlds-backup", restored != world && dev.verdant.core.home.Worlds.details(restored).seed == seed, "restored ${restored.name}")
            // Minecraft news: Mojang's launcher feeds, an outside service, so reported, not fatal.
            runCatching { dev.verdant.core.home.MinecraftNews().patchNotes().let { "${it.size} patch notes, newest ${it.firstOrNull()?.version}" } }
                .onSuccess { log("INFO news-feed $it") }.onFailure { log("WARN news-feed ${it.message}") }
            // Widgets: picking the favourites and the skin of the day (no home screen on the emulator).
            dev.verdant.feature.widgets.HomeWidgets.updateAll(context)
            log("INFO widgets updateAll ok")
            result("studio", true, "all checks passed")
        }

        /** A light vanilla version that the P6 scenarios use; downloads are not needed for them. */
        fun e2eVersion() = "1.20.1"
    }

    companion object {
        const val TAG = "VerdantCI"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val started: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
        /** The newest instance of this activity (Android may recreate it while a scenario runs). */
        @Volatile private var current: CiActivity? = null
    }
}
