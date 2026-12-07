package dev.verdant.feature.skins

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.auth.MojangPlayerApi
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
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

/** A message for the user: a string resource with arguments, or a ready text (errors from the server). */
data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList(), val text: String? = null)

data class SkinUi(
    val revision: Int = 0,
    val slim: Boolean = false,
    val name: String = "",
    /** Library entry being edited; null = not saved yet. */
    val currentId: String? = null,
    val busy: Boolean = false,
    val message: Msg? = null,
    val library: List<SkinLibrary.Entry> = emptyList(),
    val history: List<SkinLibrary.Use> = emptyList(),
    val tags: List<String> = emptyList(),
    val motion: Motion = Motion.STILL,
    val view3d: Boolean = true,
    val paintOnModel: Boolean = false,
    val showOverlay: Boolean = true,
)

@HiltViewModel
class SkinStudioViewModel @Inject constructor(
    paths: LauncherPaths,
    private val accounts: AccountRepository,
    saved: SavedStateHandle,
) : ViewModel() {
    val library = SkinLibrary(File(paths.skins, "library"))
    val editor = TextureEditor(SkinTools.template(SkinTools.TEMPLATES[1], false), TextureLayout.skin(false))
    private val mojang = MojangPlayerApi()

    private val _ui = MutableStateFlow(SkinUi())
    val ui: StateFlow<SkinUi> = _ui.asStateFlow()
    val accountList: StateFlow<List<Account>> = accounts.accounts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        refreshLibrary()
        saved.get<String>("skinId")?.let { open(it) }
    }

    /** The editor changed (it isn't Compose state): redraw. */
    fun changed() = _ui.update { it.copy(revision = it.revision + 1) }

    fun setMotion(m: Motion) = _ui.update { it.copy(motion = m) }
    fun setView3d(v: Boolean) = _ui.update { it.copy(view3d = v) }
    fun setPaintOnModel(v: Boolean) = _ui.update { it.copy(paintOnModel = v) }
    fun setShowOverlay(v: Boolean) = _ui.update { it.copy(showOverlay = v) }
    fun setName(n: String) = _ui.update { it.copy(name = n.take(40)) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }

    fun setSlim(slim: Boolean) {
        editor.layout = TextureLayout.skin(slim)
        _ui.update { it.copy(slim = slim) }; changed()
    }

    fun template(t: SkinTools.Template) { editor.replace(SkinTools.template(t, _ui.value.slim)); _ui.update { it.copy(name = if (t.look == null) "" else t.name, currentId = null) }; changed() }
    fun randomize() { editor.replace(SkinTools.randomize(_ui.value.slim)); _ui.update { it.copy(currentId = null) }; changed() }

    /** Loads a PNG skin: 64×64, 64×32 (converted) or an HD multiple (scaled down). */
    fun importBytes(bytes: ByteArray, name: String, slim: Boolean? = null) {
        val img = Png.decode(bytes) ?: return say(Msg(R.string.skins_not_png))
        val skin = normalize(img) ?: return say(Msg(R.string.skins_bad_size, listOf(img.width, img.height)))
        val s = slim ?: SkinTools.looksSlim(skin)
        editor.layout = TextureLayout.skin(s)
        editor.replace(skin)
        _ui.update { it.copy(slim = s, name = name, currentId = null, message = Msg(R.string.skins_imported, listOf(name))) }
        changed()
    }

    fun importUsername(name: String) = run {
        val p = mojang.lookup(name) ?: return@run say(Msg(R.string.skins_no_player, listOf(name)))
        val url = p.skinUrl ?: return@run say(Msg(R.string.skins_player_default, listOf(p.name)))
        val bytes = mojang.texture(url)
        withContext(Dispatchers.Main) { importBytes(bytes, p.name, p.slim) }
    }

    fun open(id: String) {
        val e = library.all().firstOrNull { it.id == id } ?: return
        val img = library.png(id)?.let { Png.decode(it) }?.let { normalize(it) } ?: return say(Msg(R.string.skins_not_png))
        editor.load(img, TextureLayout.skin(e.slim))
        _ui.update { it.copy(slim = e.slim, name = e.name, currentId = e.id) }
        changed()
    }

    /** Saves to the library: replaces the open entry unless [asNew]. */
    fun save(asNew: Boolean = false) = run {
        val png = Png.encode(editor.image)
        val u = _ui.value
        val e = library.save(png, u.name.ifBlank { "Skin ${library.all().size + 1}" }, u.slim, if (asNew) null else u.currentId)
        _ui.update { it.copy(currentId = e.id, name = e.name) }
        say(Msg(R.string.skins_saved, listOf(e.name)))
        refreshLibrary()
    }

    fun exportPng(): ByteArray = Png.encode(editor.image)

    /** Applies the skin to [account]: locally for offline accounts, through the account's service otherwise. */
    fun apply(account: Account) = run {
        val png = Png.encode(editor.image)
        val slim = _ui.value.slim
        when (account.type) {
            AccountType.OFFLINE -> accounts.setSkin(account.id, png.inputStream(), slim)
            AccountType.MICROSOFT -> accounts.uploadMicrosoftSkin(account.id, png.inputStream(), slim)
            AccountType.AUTHLIB_INJECTOR -> accounts.uploadAuthlibTexture(account.id, "skin", png, slim)
        }
        library.recordUse(_ui.value.currentId, _ui.value.name.ifBlank { "Skin" }, account.username)
        refreshLibrary()
        say(Msg(if (account.type == AccountType.OFFLINE) R.string.skins_applied_offline else R.string.skins_applied_online, listOf(account.username)))
    }

    fun toggleFavorite(id: String) { library.update(id) { it.copy(favorite = !it.favorite) }; refreshLibrary() }
    fun setTags(id: String, tags: String) { library.update(id) { it.copy(tags = tags.split(',')) }; refreshLibrary() }
    fun rename(id: String, name: String) { library.update(id) { it.copy(name = name.take(40).ifBlank { it.name }) }; refreshLibrary() }
    fun delete(id: String) { library.delete(id); if (_ui.value.currentId == id) _ui.update { it.copy(currentId = null) }; refreshLibrary() }
    fun thumbnail(id: String): PixelImage? = library.png(id)?.let { Png.decode(it) }?.let { normalize(it) }

    private fun refreshLibrary() = _ui.update { it.copy(library = library.all(), history = library.history(), tags = library.tags()) }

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
                say(Msg(R.string.skins_error, text = e.message ?: e.toString()))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        /** 64×64 as is, 64×32 upgraded, square HD skins (128, 256…) scaled down; else null. */
        fun normalize(img: PixelImage): PixelImage? = when {
            img.width == 64 && img.height == 64 -> img
            img.width == 64 && img.height == 32 -> SkinTools.upgradeLegacy(img)
            img.width > 64 && img.width % 64 == 0 && (img.height == img.width || img.height * 2 == img.width) -> {
                val f = img.width / 64
                val small = PixelImage(64, img.height / f)
                for (y in 0 until small.height) for (x in 0 until 64) small[x, y] = img[x * f, y * f]
                if (small.height == 32) SkinTools.upgradeLegacy(small) else small
            }
            else -> null
        }
    }
}
