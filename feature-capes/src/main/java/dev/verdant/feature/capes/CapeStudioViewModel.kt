package dev.verdant.feature.capes

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.auth.MojangPlayerApi
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
import dev.verdant.studio.CapeTools
import dev.verdant.studio.Motion
import dev.verdant.studio.PixelImage
import dev.verdant.studio.Png
import dev.verdant.studio.SkinLibrary
import dev.verdant.studio.SkinTools
import dev.verdant.studio.TextureEditor
import dev.verdant.studio.TextureLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList(), val text: String? = null)

/** How the cape is shown: on the player, close up, or as the flat 64×32 texture. */
enum class CapeView { PLAYER, CLOSE_UP, FLAT }

/** One of a Microsoft account's official capes. */
data class OfficialCape(val id: String, val name: String, val active: Boolean, val image: PixelImage?)

data class CapeUi(
    val revision: Int = 0,
    val name: String = "",
    val currentId: String? = null,
    val busy: Boolean = false,
    val message: Msg? = null,
    val library: List<SkinLibrary.Entry> = emptyList(),
    val history: List<SkinLibrary.Use> = emptyList(),
    val view: CapeView = CapeView.PLAYER,
    val elytra: Boolean = false,
    val motion: Motion = Motion.WALK,
    val paintOnModel: Boolean = false,
    /** Microsoft account whose official capes are listed, and those capes. */
    val officialFor: Account? = null,
    val official: List<OfficialCape>? = null,
)

@HiltViewModel
class CapeStudioViewModel @Inject constructor(
    paths: LauncherPaths,
    private val accounts: AccountRepository,
) : ViewModel() {
    /** Saved capes: the skin library's format in its own folder. */
    val library = SkinLibrary(File(paths.skins, "capes"))
    val editor = TextureEditor(CapeTools.draw(CapeTools.STYLES[1]), TextureLayout.CAPE)
    /** The player wearing the cape in the preview. */
    val skin: PixelImage = SkinTools.template(SkinTools.TEMPLATES[1], false)
    private val mojang = MojangPlayerApi()

    private val _ui = MutableStateFlow(CapeUi())
    val ui: StateFlow<CapeUi> = _ui.asStateFlow()
    val accountList: StateFlow<List<Account>> = accounts.accounts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init { refreshLibrary() }

    fun changed() = _ui.update { it.copy(revision = it.revision + 1) }
    fun setView(v: CapeView) = _ui.update { it.copy(view = v) }
    fun setElytra(v: Boolean) = _ui.update { it.copy(elytra = v) }
    fun setMotion(m: Motion) = _ui.update { it.copy(motion = m) }
    fun setPaintOnModel(v: Boolean) = _ui.update { it.copy(paintOnModel = v) }
    fun setName(n: String) = _ui.update { it.copy(name = n.take(40)) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }
    fun closeOfficial() = _ui.update { it.copy(officialFor = null, official = null) }

    fun style(s: CapeTools.Style) { editor.replace(CapeTools.draw(s)); _ui.update { it.copy(name = if (s.id == "blank") "" else s.name, currentId = null) }; changed() }
    fun randomize() { editor.replace(CapeTools.randomize()); _ui.update { it.copy(currentId = null) }; changed() }

    fun importBytes(bytes: ByteArray, name: String) {
        val img = Png.decode(bytes) ?: return say(Msg(R.string.capes_not_png))
        val cape = CapeTools.normalize(img) ?: return say(Msg(R.string.capes_bad_size, listOf(img.width, img.height)))
        editor.replace(cape)
        _ui.update { it.copy(name = name, currentId = null, message = Msg(R.string.capes_imported, listOf(name))) }
        changed()
    }

    /** Loads a player's current cape through Mojang's official lookup. */
    fun importUsername(name: String) = run {
        val p = mojang.lookup(name) ?: return@run say(Msg(R.string.capes_no_player, listOf(name)))
        val url = p.capeUrl ?: return@run say(Msg(R.string.capes_player_none, listOf(p.name)))
        val bytes = mojang.texture(url)
        withContext(Dispatchers.Main) { importBytes(bytes, p.name) }
    }

    fun open(id: String) {
        val e = library.all().firstOrNull { it.id == id } ?: return
        val img = library.png(id)?.let { Png.decode(it) }?.let { CapeTools.normalize(it) } ?: return say(Msg(R.string.capes_not_png))
        editor.load(img, TextureLayout.CAPE)
        _ui.update { it.copy(name = e.name, currentId = e.id) }
        changed()
    }

    fun save(asNew: Boolean = false) = run {
        val u = _ui.value
        val e = library.save(Png.encode(editor.image), u.name.ifBlank { "Cape ${library.all().size + 1}" }, false, if (asNew) null else u.currentId)
        _ui.update { it.copy(currentId = e.id, name = e.name) }
        say(Msg(R.string.capes_saved, listOf(e.name)))
        refreshLibrary()
    }

    fun exportPng(): ByteArray = Png.encode(editor.image)

    /**
     * Offline: the cape is kept for the local skin server. authlib-injector: uploaded to the
     * account's server. Microsoft: custom capes can't be uploaded, so the owned official capes are listed.
     */
    fun apply(account: Account) = run {
        val png = Png.encode(editor.image)
        when (account.type) {
            AccountType.OFFLINE -> accounts.setCape(account.id, png.inputStream())
            AccountType.AUTHLIB_INJECTOR -> accounts.uploadAuthlibTexture(account.id, "cape", png, false)
            AccountType.MICROSOFT -> return@run loadOfficial(account)
        }
        library.recordUse(_ui.value.currentId, _ui.value.name.ifBlank { "Cape" }, account.username)
        refreshLibrary()
        say(Msg(if (account.type == AccountType.OFFLINE) R.string.capes_applied_offline else R.string.capes_applied_online, listOf(account.username)))
    }

    /** Lists a Microsoft account's official capes (with their pictures, from textures.minecraft.net). */
    fun showOfficial(account: Account) = run { loadOfficial(account) }

    private suspend fun loadOfficial(account: Account) {
        val profile = accounts.microsoftProfile(account.id)
        val capes = profile.capes.map { c ->
            OfficialCape(c.id, c.alias.ifBlank { "Cape" }, c.active, runCatching { Png.decode(mojang.texture(c.url))?.let { CapeTools.normalize(it) } }.getOrNull())
        }
        _ui.update { it.copy(officialFor = account, official = capes) }
    }

    /** Wears the official cape [capeId] on the listed Microsoft account, or hides the cape when null. */
    fun wearOfficial(capeId: String?) = run {
        val acc = _ui.value.officialFor ?: return@run
        accounts.setMicrosoftCape(acc.id, capeId)
        loadOfficial(acc)
        say(Msg(if (capeId == null) R.string.capes_official_hidden else R.string.capes_official_worn, listOf(acc.username)))
    }

    fun toggleFavorite(id: String) { library.update(id) { it.copy(favorite = !it.favorite) }; refreshLibrary() }
    fun rename(id: String, name: String) { library.update(id) { it.copy(name = name.take(40).ifBlank { it.name }) }; refreshLibrary() }
    fun delete(id: String) { library.delete(id); if (_ui.value.currentId == id) _ui.update { it.copy(currentId = null) }; refreshLibrary() }
    fun thumbnail(id: String): PixelImage? = library.png(id)?.let { Png.decode(it) }?.let { CapeTools.normalize(it) }

    private fun refreshLibrary() = _ui.update { it.copy(library = library.all(), history = library.history()) }
    private fun say(m: Msg) = _ui.update { it.copy(message = m) }

    private fun run(block: suspend () -> Unit) {
        if (_ui.value.busy) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(Msg(R.string.capes_error, text = e.message ?: e.toString()))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }
}
