package dev.verdant.feature.skinsearch

import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.auth.MojangPlayerApi
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.skins.MineSkinApi
import dev.verdant.studio.PixelImage
import dev.verdant.studio.Png
import dev.verdant.studio.SkinLibrary
import dev.verdant.studio.SkinTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** A skin found by search, with its images once downloaded. */
data class Found(
    val title: String,
    val skinUrl: String?,
    val capeUrl: String?,
    val slim: Boolean,
    /** Player lookups: dashed UUID. */
    val uuid: String? = null,
    val skin: PixelImage? = null,
    val cape: PixelImage? = null,
)

data class SearchUi(
    val busy: Boolean = false,
    val error: String? = null,
    val notice: Int? = null,
    val noticeArg: String = "",
    val player: Found? = null,
    val notFound: String? = null,
    val gallery: List<MineSkinApi.Skin> = emptyList(),
    val galleryQuery: String = "",
    val next: String? = null,
    val galleryLoaded: Boolean = false,
    /** A gallery skin opened in full. */
    val open: Found? = null,
)

@HiltViewModel
class SkinSearchViewModel @Inject constructor(
    paths: LauncherPaths,
    private val accounts: AccountRepository,
) : ViewModel() {
    private val mojang = MojangPlayerApi()
    private val mineskin = MineSkinApi()
    private val library = SkinLibrary(File(paths.skins, "library"))
    private val images = LruCache<String, PixelImage>(96)
    private val gate = Semaphore(4)

    private val _ui = MutableStateFlow(SearchUi())
    val ui: StateFlow<SearchUi> = _ui.asStateFlow()
    val accountList: StateFlow<List<Account>> = accounts.accounts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun dismiss() = _ui.update { it.copy(error = null, notice = null) }
    fun close() = _ui.update { it.copy(open = null) }

    fun lookup(name: String) = run {
        _ui.update { it.copy(player = null, notFound = null) }
        val p = mojang.lookup(name) ?: return@run _ui.update { it.copy(notFound = name.trim()) }
        val found = Found(p.name, p.skinUrl, p.capeUrl, p.slim, uuid = p.uuid)
        _ui.update { it.copy(player = found) }
        _ui.update { it.copy(player = withImages(found)) }
    }

    fun gallery(query: String, more: Boolean = false) = run {
        val after = if (more) _ui.value.next else null
        val page = mineskin.list(query, after)
        _ui.update { it.copy(gallery = if (more) it.gallery + page.skins else page.skins, next = page.next, galleryQuery = query, galleryLoaded = true) }
    }

    fun openGallery(s: MineSkinApi.Skin) = run {
        val slim = runCatching { mineskin.isSlim(s.uuid) }.getOrNull() ?: false
        val f = Found(s.name ?: "MineSkin ${s.uuid.take(8)}", s.imageUrl, null, slim)
        _ui.update { it.copy(open = f) }
        _ui.update { it.copy(open = withImages(f)) }
    }

    /** The skin image behind [url], cached; null while it can't be fetched. */
    suspend fun image(url: String): PixelImage? {
        images.get(url)?.let { return it }
        return gate.withPermit { // a few at a time is plenty for thumbnails
            images.get(url) ?: runCatching { Png.decode(mojang.texture(url))?.let { normalize(it) } }.getOrNull()?.also { images.put(url, it) }
        }
    }

    /** Saves [f]'s skin to the Skin Studio library; returns its library id. */
    suspend fun saveToLibrary(f: Found): String? = withContext(Dispatchers.IO) {
        val skin = f.skin ?: return@withContext null
        library.save(Png.encode(skin), f.title, f.slim).id
    }

    fun applyTo(f: Found, account: Account) = run {
        val skin = f.skin ?: return@run
        val png = Png.encode(skin)
        when (account.type) {
            AccountType.OFFLINE -> accounts.setSkin(account.id, png.inputStream(), f.slim)
            AccountType.MICROSOFT -> accounts.uploadMicrosoftSkin(account.id, png.inputStream(), f.slim)
            AccountType.AUTHLIB_INJECTOR -> accounts.uploadAuthlibTexture(account.id, "skin", png, f.slim)
        }
        library.recordUse(null, f.title, account.username)
        _ui.update { it.copy(notice = R.string.search_applied, noticeArg = account.username) }
    }

    private suspend fun withImages(f: Found) = f.copy(
        skin = f.skinUrl?.let { image(it) },
        cape = f.capeUrl?.let { url -> runCatching { Png.decode(mojang.texture(url)) }.getOrNull() },
    )

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null) }
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    private fun normalize(img: PixelImage) = SkinTools.normalize(img)
}
