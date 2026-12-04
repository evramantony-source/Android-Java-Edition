package dev.verdant.ui.util

import android.app.ActivityManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Shares files (logs, crash reports) through the system share sheet via the app's FileProvider. */
object Share {
    fun files(context: Context, files: List<File>, subject: String, emptyMessage: String, mime: String = "text/plain") {
        val existing = files.filter { it.isFile && it.length() > 0 }
        if (existing.isEmpty()) { Toast.makeText(context, emptyMessage, Toast.LENGTH_LONG).show(); return }
        val authority = context.packageName + ".files"
        val uris = runCatching { ArrayList<Uri>(existing.map { FileProvider.getUriForFile(context, authority, it) }) }.getOrElse {
            Toast.makeText(context, it.message ?: "Can't share files from this storage location.", Toast.LENGTH_LONG).show(); return
        }
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri("file", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The two logs that explain a launch: the launcher's and the game's. */
    fun gameLogs(gameDir: File) = listOf(File(gameDir, "logs/launcher_latest.log"), File(gameDir, "logs/latest.log"))
}

object DeviceInfo {
    fun totalRamMb(context: Context): Int {
        val mi = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return (mi.totalMem / (1024 * 1024)).toInt()
    }

    /** The device's preferred ABI, e.g. arm64-v8a. */
    val primaryAbi: String get() = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()

    /** True when the game engine isn't made for this processor (upstream's arch-mismatch screen). */
    val archMismatch: Boolean get() = primaryAbi != "arm64-v8a"

    /** Upper bound for the memory slider: 3/4 of the device's RAM, at least 1 GB. */
    fun maxGameRamMb(context: Context) = (totalRamMb(context) * 3 / 4).coerceAtLeast(1024)
}
