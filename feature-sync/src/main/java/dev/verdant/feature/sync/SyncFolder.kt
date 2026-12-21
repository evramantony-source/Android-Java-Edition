package dev.verdant.feature.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** One file or folder in a [SyncFolder]. */
data class SyncEntry(val name: String, val isDir: Boolean, val size: Long, val modified: Long)

/**
 * The backup folder, by relative paths ("instances/abc/x.zip"). [FileSyncFolder] is a plain
 * folder (tests, CI); [SafSyncFolder] is a folder the player picked with Android's file picker,
 * which may live in Google Drive, OneDrive, Dropbox or on the phone.
 */
interface SyncFolder {
    fun list(dir: String): List<SyncEntry>
    fun read(path: String): InputStream?
    /** Writes [path] (making its folders); the file only replaces an older one once [write] returns. */
    fun write(path: String, body: (OutputStream) -> Unit)
    fun delete(path: String): Boolean
    /** A name for the player ("Drive › Minecraft"). */
    val label: String
}

class FileSyncFolder(private val root: File) : SyncFolder {
    override val label: String get() = root.path
    private fun f(path: String) = File(root, path)

    override fun list(dir: String): List<SyncEntry> =
        f(dir).listFiles().orEmpty().map { SyncEntry(it.name, it.isDirectory, it.length(), it.lastModified()) }

    override fun read(path: String): InputStream? = f(path).takeIf { it.isFile }?.inputStream()

    override fun write(path: String, body: (OutputStream) -> Unit) {
        val target = f(path)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        try {
            part.outputStream().buffered().use(body)
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) error("Couldn't save ${target.name}")
        } finally {
            part.delete()
        }
    }

    override fun delete(path: String) = f(path).let { if (it.isDirectory) it.deleteRecursively() else it.delete() }
}

/**
 * A folder chosen with ACTION_OPEN_DOCUMENT_TREE, through DocumentsContract (no extra library).
 * Cloud providers sync the files in the background; the launcher only reads and writes documents.
 */
class SafSyncFolder(private val context: Context, private val tree: Uri) : SyncFolder {
    private val resolver get() = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(tree)

    override val label: String
        get() = runCatching {
            resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: tree.lastPathSegment.orEmpty()

    private data class Doc(val id: String, val name: String, val isDir: Boolean, val size: Long, val modified: Long)

    private fun children(parentId: String): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        return resolver.query(uri, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) add(Doc(
                    c.getString(0), c.getString(1) ?: "", c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4),
                ))
            }
        }.orEmpty()
    }

    private fun parts(path: String) = path.split('/').filter { it.isNotEmpty() }

    /** The document id at [path], or null; with [create] missing folders are made on the way. */
    private fun find(path: String, create: Boolean = false): String? {
        var id = rootId
        for (p in parts(path)) {
            val next = children(id).firstOrNull { it.name == p }
            id = when {
                next != null -> next.id
                create -> DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id), DocumentsContract.Document.MIME_TYPE_DIR, p)
                    ?.let { DocumentsContract.getDocumentId(it) } ?: throw FileNotFoundException("Couldn't make folder $p")
                else -> return null
            }
        }
        return id
    }

    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    override fun list(dir: String): List<SyncEntry> = find(dir)?.let { id -> children(id).map { SyncEntry(it.name, it.isDir, it.size, it.modified) } }.orEmpty()

    override fun read(path: String): InputStream? = find(path)?.let { resolver.openInputStream(uri(it)) }

    override fun write(path: String, body: (OutputStream) -> Unit) {
        val ps = parts(path)
        val parent = find(ps.dropLast(1).joinToString("/"), create = true)!!
        val name = ps.last()
        // Write under a temporary name, then swap, so a half-uploaded file never looks finished.
        val tmpName = "$name.part"
        children(parent).firstOrNull { it.name == tmpName }?.let { DocumentsContract.deleteDocument(resolver, uri(it.id)) }
        val tmp = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", tmpName) ?: throw FileNotFoundException("Couldn't create $name")
        try {
            (resolver.openOutputStream(tmp, "w") ?: throw FileNotFoundException("Couldn't write $name")).buffered().use(body)
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, tmp) }
            throw e
        }
        children(parent).firstOrNull { it.name == name }?.let { DocumentsContract.deleteDocument(resolver, uri(it.id)) }
        // Some providers don't rename; then the file stays under its .part name and is copied once more.
        val renamed = runCatching { DocumentsContract.renameDocument(resolver, tmp, name) }.getOrNull()
        if (renamed == null) {
            val final = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", name) ?: throw FileNotFoundException("Couldn't create $name")
            resolver.openInputStream(tmp)!!.use { input -> resolver.openOutputStream(final, "w")!!.use { input.copyTo(it) } }
            DocumentsContract.deleteDocument(resolver, tmp)
        }
    }

    override fun delete(path: String): Boolean = find(path)?.let { runCatching { DocumentsContract.deleteDocument(resolver, uri(it)) }.getOrDefault(false) } ?: false
}
