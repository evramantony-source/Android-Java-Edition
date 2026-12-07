package dev.verdant.core.home

import dev.verdant.core.net.Http
import dev.verdant.core.net.getJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Minecraft news from Mojang's own launcher feeds (the ones the official launcher shows):
 * Java Edition patch notes, each naming its version, and minecraft.net news for Java Edition.
 */
class MinecraftNews(private val base: String = "https://launchercontent.mojang.com") {
    @Serializable data class Image(val title: String = "", val url: String = "")
    @Serializable data class PatchNote(
        val title: String, val version: String = "", val type: String = "", val image: Image? = null,
        val id: String = "", val date: String = "", val shortText: String = "", val contentPath: String = "",
    )
    @Serializable data class Article(
        val title: String, val category: String = "", val date: String = "", val text: String = "",
        val playPageImage: Image? = null, val readMoreLink: String = "", val id: String = "",
    )
    @Serializable private data class PatchNotes(val entries: List<PatchNote> = emptyList())
    @Serializable private data class News(val entries: List<Article> = emptyList())
    @Serializable data class Body(val body: String = "")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    fun imageUrl(i: Image?): String? = i?.url?.takeIf { it.startsWith("/") }?.let { base + it }

    suspend fun patchNotes(): List<PatchNote> =
        json.decodeFromString(PatchNotes.serializer(), Http.getJson("$base/v2/javaPatchNotes.json").also { check(it.ok) { "HTTP ${it.code}" } }.body).entries.sortedByDescending { it.date }

    /** The full patch note text (HTML from Mojang). */
    suspend fun patchNoteBody(n: PatchNote): String {
        require(Regex("^[A-Za-z0-9/_.-]+\\.json$").matches(n.contentPath) && ".." !in n.contentPath) { "Bad content path" }
        return json.decodeFromString(Body.serializer(), Http.getJson("$base/v2/${n.contentPath}").also { check(it.ok) { "HTTP ${it.code}" } }.body).body
    }

    /** minecraft.net news for Java Edition. */
    suspend fun articles(): List<Article> =
        json.decodeFromString(News.serializer(), Http.getJson("$base/v2/news.json").also { check(it.ok) { "HTTP ${it.code}" } }.body).entries
            .filter { it.category.contains("Java", ignoreCase = true) }.sortedByDescending { it.date }
}
