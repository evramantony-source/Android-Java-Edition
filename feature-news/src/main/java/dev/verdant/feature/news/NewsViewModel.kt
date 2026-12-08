package dev.verdant.feature.news

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.home.MinecraftNews
import dev.verdant.core.install.VersionCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The newest release and snapshot from Mojang's version manifest. */
data class Latest(val release: VersionCatalog.GameVersion?, val snapshot: VersionCatalog.GameVersion?)

data class NewsUi(
    val loading: Boolean = true,
    val latest: Latest? = null,
    val notes: List<MinecraftNews.PatchNote> = emptyList(),
    val articles: List<MinecraftNews.Article> = emptyList(),
    val error: String? = null,
    val open: MinecraftNews.PatchNote? = null,
    val body: String? = null,
    val bodyError: String? = null,
)

@HiltViewModel
class NewsViewModel @Inject constructor(private val catalog: VersionCatalog) : ViewModel() {
    val news = MinecraftNews()
    private val _ui = MutableStateFlow(NewsUi())
    val ui: StateFlow<NewsUi> = _ui.asStateFlow()

    init { refresh() }

    /** Loads the three sources side by side; one failing leaves the others shown. */
    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _ui.update { it.copy(loading = true, error = null) }
        val latest = async { attempt { catalog.load().let { c -> Latest(c.find(c.latestRelease), c.find(c.latestSnapshot)) } } }
        val notes = async { attempt { news.patchNotes() } }
        val articles = async { attempt { news.articles() } }
        val l = latest.await(); val n = notes.await(); val a = articles.await()
        val error = listOf(l, n, a).firstNotNullOfOrNull { it.exceptionOrNull() }?.let { it.message ?: it.toString() }
        _ui.update { u ->
            u.copy(
                loading = false, error = error,
                latest = l.getOrNull() ?: u.latest, notes = n.getOrNull() ?: u.notes, articles = a.getOrNull() ?: u.articles,
            )
        }
    }

    fun open(n: MinecraftNews.PatchNote) {
        _ui.update { it.copy(open = n, body = null, bodyError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val r = attempt { news.patchNoteBody(n) }
            _ui.update { if (it.open?.id == n.id) it.copy(body = r.getOrNull(), bodyError = r.exceptionOrNull()?.let { e -> e.message ?: e.toString() }) else it }
        }
    }

    fun close() = _ui.update { it.copy(open = null, body = null) }

    private inline fun <T> attempt(block: () -> T): Result<T> =
        try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
}
