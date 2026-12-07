package dev.verdant.core.skins

import dev.verdant.core.net.Http
import dev.verdant.core.net.getJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder

/**
 * MineSkin's public skin gallery through its official API (api.mineskin.org, documented at
 * api.mineskin.org/openapi). Listing and reading public skins needs no key. Images themselves are
 * Mojang-hosted (textures.minecraft.net), so they are downloaded through [dev.verdant.core.auth.MojangPlayerApi.texture].
 */
class MineSkinApi(private val base: String = "https://api.mineskin.org") {
    @Serializable
    data class Skin(val uuid: String, val name: String? = null, val texture: String) {
        val imageUrl get() = "https://textures.minecraft.net/texture/$texture"
    }

    data class Page(val skins: List<Skin>, val next: String?)

    class GalleryException(message: String) : Exception(message)

    @Serializable private data class Cursor(val after: String? = null)
    @Serializable private data class Pagination(val next: Cursor? = null)
    @Serializable private data class ListResponse(val success: Boolean = false, val skins: List<Skin> = emptyList(), val pagination: Pagination? = null)
    @Serializable private data class Texture(val hash: Hashes? = null)
    @Serializable private data class Hashes(val skin: String? = null)
    @Serializable private data class Detail(val uuid: String, val variant: String? = null, val name: String? = null)
    @Serializable private data class DetailResponse(val success: Boolean = false, val skin: Detail? = null)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Newest public skins, or those whose name matches [query]; [after] continues a previous page. */
    suspend fun list(query: String = "", after: String? = null, size: Int = 24): Page {
        val q = buildString {
            append("$base/v2/skins?size=${size.coerceIn(1, 64)}")
            if (query.isNotBlank()) append("&filter=").append(URLEncoder.encode(query.trim().take(32), "UTF-8"))
            if (after != null) append("&after=").append(URLEncoder.encode(after, "UTF-8"))
        }
        val r = Http.getJson(q)
        if (r.code == 429) throw GalleryException("MineSkin is limiting requests right now. Wait a minute and try again.")
        if (!r.ok) throw GalleryException("MineSkin answered HTTP ${r.code}. Try again later.")
        val l = json.decodeFromString(ListResponse.serializer(), r.body)
        return Page(l.skins.filter { HASH.matches(it.texture) }, l.pagination?.next?.after)
    }

    /** True when the skin was made for slim (Alex) arms; null when MineSkin doesn't say. */
    suspend fun isSlim(uuid: String): Boolean? {
        if (!ID.matches(uuid)) return null
        val r = Http.getJson("$base/v2/skins/$uuid")
        if (!r.ok) return null
        return json.decodeFromString(DetailResponse.serializer(), r.body).skin?.variant?.let { it.equals("slim", true) }
    }

    companion object {
        private val HASH = Regex("^[0-9a-fA-F]{32,64}$")
        private val ID = Regex("^[0-9a-fA-F-]{32,36}$")
    }
}
