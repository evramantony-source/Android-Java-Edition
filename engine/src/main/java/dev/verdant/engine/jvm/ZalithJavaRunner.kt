/*
 * Launcher side of the installer JVM, after Zalith Launcher 2
 * game/download/jvm_server/GameJVMRunner.kt (GPL-3.0): start the `:jvm` process, follow its
 * log, wait for its exit code, and retry on a newer Java if the program fails.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.jvm

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.core.install.loader.JavaJob
import dev.verdant.core.install.loader.JavaResult
import dev.verdant.core.install.loader.JavaRunner
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.runtime.BundledRuntimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile

class ZalithJavaRunner(private val context: Context) : JavaRunner {
    private val mutex = Mutex()

    override suspend fun run(job: JavaJob, onLog: (String) -> Unit): JavaResult = mutex.withLock {
        EnginePaths.init(context)
        var last: JavaResult? = null
        val tried = HashSet<String>()
        for (major in RETRY_ORDER.filter { it >= job.javaMajor }.ifEmpty { listOf(job.javaMajor) }) {
            val runtime = BundledRuntimes.ensureFor(context, major) { onLog(it) } ?: continue
            if (!tried.add(runtime)) continue
            val result = runOnce(job, runtime, onLog)
            if (result.ok) return@withLock result
            Logger.warning(TAG, "${job.title} failed on $runtime (exit ${result.exitCode}); trying a newer Java")
            last = result
        }
        last ?: JavaResult(-1, "", listOf("No Java runtime for Java ${job.javaMajor} or newer is available."))
    }

    private suspend fun runOnce(job: JavaJob, runtime: String, onLog: (String) -> Unit): JavaResult = withContext(Dispatchers.IO) {
        stopJvmProcess()
        val dir = File(EnginePaths.cache, "jvm").apply { mkdirs() }
        val log = File(dir, "jvm.log").apply { delete() }
        val result = File(dir, "result").apply { delete() }
        val ram = (totalRamMb() / 4).coerceIn(512, 1536)
        val spec = JvmJobSpec(runtime, job.args, job.workDir.absolutePath, log.absolutePath, result.absolutePath, ram)
        val intent = Intent(context, JvmService::class.java)
            .putExtra(JvmService.EXTRA_JOB, Json.encodeToString(JvmJobSpec.serializer(), spec))
            .putExtra(JvmService.EXTRA_TITLE, job.title)
        context.startForegroundService(intent)

        val tail = ArrayDeque<String>()
        var offset = 0L
        fun pump() {
            if (!log.isFile) return
            RandomAccessFile(log, "r").use { raf ->
                if (raf.length() <= offset) return
                raf.seek(offset)
                val bytes = ByteArray((raf.length() - offset).toInt()); raf.readFully(bytes); offset += bytes.size
                String(bytes, Charsets.UTF_8).lines().filter { it.isNotBlank() }.forEach { line ->
                    onLog(line); tail.addLast(line); if (tail.size > 80) tail.removeFirst()
                }
            }
        }
        val started = System.currentTimeMillis()
        var seenProcess = false
        try {
            while (true) {
                delay(300)
                pump()
                if (result.isFile) {
                    val code = result.readText().substringAfter("exit=").trim().toIntOrNull() ?: -1
                    delay(300); pump()
                    return@withContext JavaResult(code, runtime, tail.toList())
                }
                val alive = jvmPid() != null
                if (alive) seenProcess = true
                val elapsed = System.currentTimeMillis() - started
                if ((seenProcess && !alive) || (!seenProcess && elapsed > 30_000)) {
                    delay(500); pump()
                    if (result.isFile) continue
                    return@withContext JavaResult(-1, runtime, tail.toList() + "The Java process ended without an exit code (native crash or out of memory).")
                }
                if (elapsed > TIMEOUT_MS) {
                    stopJvmProcess()
                    return@withContext JavaResult(-1, runtime, tail.toList() + "Timed out after ${TIMEOUT_MS / 60000} minutes.")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        } catch (e: CancellationException) {
            stopJvmProcess(); throw e
        }
    }

    private fun jvmPid(): Int? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses?.firstOrNull { it.processName == context.packageName + ":jvm" }?.pid
    }

    private fun stopJvmProcess() { jvmPid()?.let { Process.killProcess(it) } }

    private fun totalRamMb(): Int {
        val mi = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return (mi.totalMem / (1024 * 1024)).toInt()
    }

    companion object {
        private const val TAG = "JavaRunner"
        private val RETRY_ORDER = listOf(8, 17, 21, 25)
        private const val TIMEOUT_MS = 15 * 60_000L
    }
}
