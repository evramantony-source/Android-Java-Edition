package dev.verdant.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import java.io.File

/**
 * Opens a launcher folder in the system Files app through the app's documents provider
 * (Zalith's FolderProvider, authority `<package>.document.provider`). Folders outside
 * `Android/data/<package>` (an SD card root, private storage) can't be shown that way, so
 * their path is copied instead.
 */
object Folders {
    /** Document id of [dir] for the provider, or null when the provider can't reach it. */
    fun documentId(context: Context, dir: File): String? {
        val dataDir = context.getExternalFilesDir(null)?.parentFile?.canonicalFile ?: return null
        val target = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        val rel = target.relativeToOrNull(dataDir)?.invariantSeparatorsPath ?: return null
        if (rel.startsWith("..")) return null
        return context.packageName + "/android_data" + if (rel.isEmpty()) "" else "/$rel"
    }

    fun open(context: Context, dir: File, copiedMessage: String) {
        dir.mkdirs()
        val id = documentId(context, dir)
        if (id != null) {
            val uri = DocumentsContract.buildDocumentUri(context.packageName + ".document.provider", id)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(view) }.isSuccess) return
        }
        copyPath(context, dir, copiedMessage)
    }

    fun copyPath(context: Context, dir: File, copiedMessage: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("path", dir.absolutePath))
        Toast.makeText(context, copiedMessage, Toast.LENGTH_LONG).show()
    }
}
