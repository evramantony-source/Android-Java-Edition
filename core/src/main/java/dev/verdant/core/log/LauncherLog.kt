package dev.verdant.core.log

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The launcher's own log (Zalith: "launcher logs"), one file per app start in
 * `logs/`, named `launcher-<date>_<time>.log`. Files older than the retention setting
 * are deleted when the launcher starts. The game writes its own logs per instance.
 */
class LauncherLog(private val dir: File) {
    private val lock = Any()
    private var writer: Writer? = null
    var file: File? = null
        private set

    /** Opens a new file for this run. Returns false (and logs nothing) if the folder can't be written. */
    fun open(now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        if (writer != null) return true
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val name = "$PREFIX${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(now))}$SUFFIX"
        val f = File(dir, name)
        writer = runCatching { f.bufferedWriter() }.getOrNull() ?: return false
        file = f
        true
    }

    fun write(level: Char, tag: String, message: String, error: Throwable? = null, now: Long = System.currentTimeMillis()): Unit = synchronized(lock) {
        val w = writer ?: return
        runCatching {
            w.write("${TIME.get()!!.format(Date(now))} $level/$tag: ${dev.verdant.core.net.CurseForgeAuth.redact(message)}\n")
            if (error != null) w.write(dev.verdant.core.net.CurseForgeAuth.redact(StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()))
            w.flush()
        }
        Unit
    }

    fun close(): Unit = synchronized(lock) { runCatching { writer?.close() }; writer = null }

    /** Every launcher log, newest first. */
    fun files(): List<File> = dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
        ?.sortedByDescending { it.name }.orEmpty()

    /** Deletes logs older than [days] days, never the file in use. Returns how many were deleted. */
    fun prune(days: Int, now: Long = System.currentTimeMillis()): Int {
        val cutoff = now - TimeUnit.DAYS.toMillis(days.coerceAtLeast(1).toLong())
        val current = file
        return files().count { it != current && it.lastModified() < cutoff && it.delete() }
    }

    companion object {
        const val PREFIX = "launcher-"
        const val SUFFIX = ".log"
        private val TIME = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    }
}
