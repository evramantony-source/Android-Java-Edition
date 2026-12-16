package dev.verdant.launcher.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import dev.verdant.core.device.DeviceProbe
import dev.verdant.engine.compat.GraphicsSupport
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * Real-device launch test, run by Firebase Test Lab (`.github/workflows/device-test.yml`).
 *
 * Each configuration presses Play through the debug CI hook (`CiActivity`, the same path the
 * emulator rows use) and passes when the game's own `latest.log` reaches the title screen and the
 * game is still running 20 seconds later, MioLibPatcher's OSHI stub loaded, and, for a Vulkan row
 * on an Adreno phone, the launcher gave Minecraft the system Vulkan driver when that driver has
 * everything Minecraft needs (Turnip otherwise). Everything needed to judge a result is written to
 * `/sdcard/Download/verdant/<label>/`, which the workflow pulls: `result.txt`, `device.txt` (GPU,
 * Vulkan support), `screen.png`, `latest.log`, the launcher's log, crash reports and `options.txt`.
 *
 * Configurations come from the instrumentation argument `configs`:
 * `version/loader/api/label` entries joined with `+` (gcloud splits its arguments on commas),
 * e.g. `1.20.1/vanilla/auto/v1201+1.21.11/fabric/auto/fabric12111`.
 */
@RunWith(Parameterized::class)
class DeviceLaunchTest(private val cfg: Config) {

    data class Config(val version: String, val loader: String, val api: String, val label: String) {
        override fun toString() = label
    }

    companion object {
        private const val TAG = "VerdantDevice"
        private const val SHARED = "/sdcard/Download/verdant"
        private val TITLE = Regex("Sound engine started|Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/(blocks|gui)")
        private val BACKEND = Regex("[Uu]sing graphics backend[^\\n]*|Backend library: [^\\n]*|preferredGraphicsBackend[^\\n]*")

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun configs(): List<Array<Any>> {
            val raw = InstrumentationRegistry.getArguments().getString("configs") ?: "1.20.1/vanilla/auto/v1201"
            return raw.split('+').map { it.trim() }.filter { it.isNotEmpty() }.map { e ->
                val p = e.split('/')
                arrayOf<Any>(Config(p[0], p.getOrElse(1) { "vanilla" }, p.getOrElse(2) { "auto" }, p.getOrElse(3) { e.replace('/', '-') }))
            }
        }
    }

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = instr.targetContext
    private val minutes = InstrumentationRegistry.getArguments().getString("minutesPerVersion")?.toLongOrNull() ?: 13

    @Test
    fun reachesTitleScreen() {
        val out = File(ctx.getExternalFilesDir(null), "device-test/${cfg.label}").apply { deleteRecursively(); mkdirs() }
        val results = File(ctx.filesDir, "ci/results.txt").apply { delete() }
        stopGame()
        File(out, "device.txt").writeText(deviceInfo())

        val run = "${cfg.label}-${System.currentTimeMillis()}"
        log("START ${cfg.label}: ${cfg.version} ${cfg.loader} api=${cfg.api}")
        ctx.startActivity(
            Intent().setClassName(ctx.packageName, "dev.verdant.launcher.ci.CiActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("scenario", "launch").putExtra("version", cfg.version)
                .putExtra("loader", cfg.loader).putExtra("api", cfg.api).putExtra("run", run)
        )

        val started = System.currentTimeMillis()
        val deadline = started + minutes * 60_000
        var pass = false
        var detail = "Timed out after $minutes minutes"
        var gameDir: File? = null
        var gameSeen = false
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(5_000)
            val lines = results.readLinesOrEmpty()
            val failed = lines.lastOrNull { it.startsWith("RESULT launch FAIL") }
            if (failed != null) { detail = "Launcher reported a failure: $failed"; break }
            gameDir = lines.lastOrNull { it.startsWith("GAMEDIR ") }?.removePrefix("GAMEDIR ")?.trim()?.let(::File) ?: gameDir
            val gd = gameDir ?: continue
            val latest = File(gd, "logs/latest.log").readTextOrEmpty()
            if (TITLE.containsMatchIn(latest)) {
                val line = latest.lineSequence().first { TITLE.containsMatchIn(it) }
                Thread.sleep(20_000)
                if (gameAlive()) {
                    pass = true
                    detail = "Title screen reached after ${(System.currentTimeMillis() - started) / 1000} s: ${line.trim()}"
                } else {
                    detail = "Reached the title screen, then the game process ended within 20 s"
                }
                break
            }
            val crash = File(gd, "crash-reports").listFiles()?.filter { it.isFile }.orEmpty()
            if (crash.isNotEmpty()) {
                val text = crash.maxBy { it.lastModified() }.readTextOrEmpty()
                val desc = text.lineSequence().firstOrNull { it.startsWith("Description:") }.orEmpty()
                val ex = text.lineSequence().firstOrNull { it.contains("Exception") || it.contains("Error") }.orEmpty()
                detail = "Crash report written: $desc ${ex.trim()}".trim()
                break
            }
            if (gameAlive()) gameSeen = true
            else if (gameSeen) { detail = "The game process ended before the title screen"; break }
        }

        // Evidence: screenshot first (while the game is still on screen), then the files.
        shell("mkdir -p $SHARED/${cfg.label}")
        shell("screencap -p $SHARED/${cfg.label}/screen.png")
        gameDir?.let { gd ->
            copy(File(gd, "logs/latest.log"), out)
            copy(File(gd, "logs/launcher_latest.log"), out, "game-launcher.log")
            copy(File(gd, "options.txt"), out)
            File(gd, "crash-reports").listFiles()?.forEach { copy(it, File(out, "crash-reports")) }
            gd.listFiles { f -> f.name.startsWith("hs_err") }?.forEach { copy(it, out) }
        }
        copy(results, out, "ci.txt")
        listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir).map { File(it, "logs") }
            .flatMap { it.listFiles()?.toList().orEmpty() }.forEach { copy(it, File(out, "launcher-logs")) }
        val backend = File(out, "latest.log").readTextOrEmpty().let { t -> BACKEND.findAll(t).map { it.value.trim() }.distinct().joinToString("; ") }
        val renderer = File(out, "game-launcher.log").readTextOrEmpty().lineSequence()
            .filter { it.contains("Renderer:") || it.contains("Graphics API:") }.map { it.trim() }.distinct().joinToString("; ")
        // Vulkan driver (D-111): which driver the launcher chose, which one the native loader loaded,
        // and how Minecraft's Vulkan renderer did. On an Adreno phone whose own driver has everything
        // Minecraft needs, a Vulkan row must use the system driver, not the bundled Turnip.
        val launcherLog = File(out, "game-launcher.log").readTextOrEmpty()
        val chosen = launcherLog.lineSequence().firstOrNull { "Vulkan driver: " in it }?.substringAfter("Vulkan driver: ")?.trim().orEmpty()
        val loaded = when {
            "AdrenoSupp: Loaded Turnip" in launcherLog -> "Turnip"
            "OSMDroid: Loaded Vulkan" in launcherLog -> "system libvulkan.so"
            else -> "none"
        }
        val vkResult = launcherLog.lineSequence().firstOrNull { "Graphics backend: " in it }?.substringAfter("Graphics backend: ")?.trim().orEmpty()
        var driverCheck = "not checked (not a Vulkan row on an Adreno phone)"
        val gpu = runCatching { DeviceProbe.glRenderer() }.getOrNull().orEmpty()
        if (cfg.api == "vulkan" && gpu.contains("Adreno", ignoreCase = true)) {
            val systemOk = runCatching { GraphicsSupport.check(ctx, null).supported }.getOrDefault(false)
            val expected = if (systemOk) "System driver" else null
            driverCheck = when {
                chosen.isEmpty() -> "fail: the launch log doesn't say which Vulkan driver was chosen"
                expected != null && !chosen.startsWith(expected) -> "fail: system driver has everything Minecraft needs, but the launcher chose $chosen"
                expected != null && loaded == "Turnip" -> "fail: the launcher chose the system driver, but the native loader loaded Turnip"
                else -> "pass: chose $chosen; loaded $loaded"
            }
            if (driverCheck.startsWith("fail") && pass) { pass = false; detail = "Vulkan driver check $driverCheck" }
        }
        if (latestHasOshiError(File(out, "latest.log")) && pass) {
            pass = false; detail = "MioLibPatcher's OSHI stub didn't load (OshiLibcFunctionsStub in latest.log)"
        }
        File(out, "result.txt").writeText(
            "status=${if (pass) "pass" else "fail"}\nversion=${cfg.version}\nloader=${cfg.loader}\napi=${cfg.api}\n" +
                "detail=$detail\nlauncher=$renderer\nbackend=$backend\n" +
                "vulkan_driver=$chosen\nvulkan_loaded=$loaded\nvulkan_result=$vkResult\ndriver_check=$driverCheck\n"
        )
        shell("cp -r ${out.absolutePath}/. $SHARED/${cfg.label}/")
        log("RESULT ${cfg.label} ${if (pass) "PASS" else "FAIL"} $detail")
        stopGame()
        assertTrue("${cfg.label}: $detail", pass)
    }

    // ------------------------------------------------------------------ helpers

    private fun deviceInfo(): String = buildString {
        appendLine("model=${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("hardware=${Build.HARDWARE} board=${Build.BOARD}" + if (Build.VERSION.SDK_INT >= 31) " soc=${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else "")
        appendLine("gl_renderer=${runCatching { DeviceProbe.glRenderer() }.getOrNull() ?: "unknown"}")
        runCatching { GraphicsSupport.check(ctx, null) }.onSuccess { r ->
            appendLine("vulkan=${r.apiVersion ?: "none"} driver=${r.driver} minecraft_vulkan=${if (r.supported) "supported" else "missing: " + r.missing.joinToString()}")
        }.onFailure { appendLine("vulkan=check failed: ${it.message}") }
    }

    private fun gameProcesses() = (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
        .runningAppProcesses.orEmpty().filter { it.processName.endsWith(":game") || it.processName.endsWith(":jvm") }

    private fun gameAlive() = gameProcesses().any { it.processName.endsWith(":game") }

    /** The game runs in its own process under this app's user id, so this process may end it. */
    private fun stopGame() {
        gameProcesses().forEach { Process.killProcess(it.pid) }
        repeat(10) { if (gameProcesses().isEmpty()) return; Thread.sleep(500) }
    }

    private fun shell(cmd: String) {
        val pfd: ParcelFileDescriptor = instr.uiAutomation.executeShellCommand(cmd)
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
    }

    private fun copy(src: File, dir: File, name: String = src.name) {
        if (!src.exists()) return
        runCatching { dir.mkdirs(); src.copyRecursively(File(dir, name), overwrite = true) }
    }

    private fun latestHasOshiError(f: File) = f.readTextOrEmpty().contains("OshiLibcFunctionsStub")

    private fun log(msg: String) { Log.i(TAG, msg) }
    private fun File.readTextOrEmpty() = runCatching { if (isFile) readText() else "" }.getOrDefault("")
    private fun File.readLinesOrEmpty() = runCatching { if (isFile) readLines() else emptyList() }.getOrDefault(emptyList())
}
