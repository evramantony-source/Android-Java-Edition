package dev.verdant.core.content

import dev.verdant.core.net.CurseForgeAuth
import dev.verdant.core.security.SecretCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The player's own CurseForge API key (D-122). On disk it exists only encrypted with a key that
 * never leaves the Android Keystore, in a file ([file]) outside the launcher's data folder, its
 * settings and the folders it can share, so no backup, sync, export or log bundle contains it.
 */
class CurseForgeKeyStore(private val file: File, private val cipher: SecretCipher) {
    @Volatile private var value: String? = null
    private val _hasKey = MutableStateFlow(false)
    /** Whether a readable key is saved. The key itself is only available to the network layer. */
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    private val _changes = MutableStateFlow(0)
    /** Goes up each time a key is saved or removed, so pages also reload when one key replaces another. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    init {
        value = runCatching { file.takeIf { it.isFile }?.readText()?.let(cipher::decrypt)?.let(CurseForgeAuth::clean) }.getOrNull()
        _hasKey.value = value != null
        CurseForgeAuth.key = { value }
    }

    /** Encrypts and saves [text]. Throws a [ContentException] when it can't be a key or can't be stored safely. */
    suspend fun save(text: String) = withContext(Dispatchers.IO) {
        val key = CurseForgeAuth.clean(text) ?: throw ContentException("That doesn't look like a CurseForge key.", "Copy the whole key, without spaces or line breaks.")
        val sealed = try { cipher.encrypt(key) } catch (e: Exception) {
            throw ContentException("This device couldn't encrypt the key, so it wasn't saved (${e.javaClass.simpleName}).", "Restart the device and try again.")
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(sealed)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) { tmp.delete(); throw ContentException("The key couldn't be saved.", "Free up some storage and try again.") } }
        value = key
        _hasKey.value = true
        _changes.update { it + 1 }
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        value = null
        _hasKey.value = false
        _changes.update { it + 1 }
        file.delete()
        File(file.path + ".tmp").delete()
        Unit
    }
}
