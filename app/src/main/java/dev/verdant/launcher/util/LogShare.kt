package dev.verdant.launcher.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Shares an instance's game logs through the system share sheet (works on Android 11+ without adb). */
object LogShare {
    private val names = listOf("launcher_latest.log", "latest.log")

    fun logFiles(gameDir: File): List<File> =
        names.map { File(gameDir, "logs/$it") }.filter { it.isFile && it.length() > 0 }

    fun share(context: Context, gameDir: File) {
        val files = logFiles(gameDir)
        if (files.isEmpty()) {
            Toast.makeText(context, "No logs yet in ${gameDir.name}", Toast.LENGTH_LONG).show()
            return
        }
        val authority = context.packageName + ".files"
        val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(context, authority, it) })
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/plain"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Verdant Launcher logs (${gameDir.name})")
            clipData = ClipData.newRawUri("log", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
