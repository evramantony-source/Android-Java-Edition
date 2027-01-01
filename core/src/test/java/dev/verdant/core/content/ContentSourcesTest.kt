package dev.verdant.core.content

import dev.verdant.core.install.LenientJson
import dev.verdant.core.model.LoaderType
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class ContentSourcesTest {
    private fun decode(s: String) = URLDecoder.decode(s, "UTF-8")

    @Test fun modrinthFacets() {
        val p = decode(ModrinthSource.searchParams(SearchQuery("sodium", ProjectType.MOD, "1.20.1", listOf("quilt", "fabric"), listOf("optimization"), SortOrder.DOWNLOADS, 40, 20)))
        assertTrue(p, p.contains("""facets=[["project_type:mod"],["versions:1.20.1"],["categories:quilt","categories:fabric"],["categories:optimization"]]"""))
        assertTrue(p.contains("query=sodium")); assertTrue(p.contains("index=downloads")); assertTrue(p.contains("offset=40"))
    }

    @Test fun modrinthSearchAndVersion() {
        val page = ModrinthSource.parseSearch("""{"hits":[{"project_id":"AANobbMI","project_type":"mod","slug":"sodium","author":"jellysquid3","title":"Sodium","description":"Fast","display_categories":["optimization","fabric"],"downloads":100,"follows":5,"icon_url":"https://cdn/x.png","date_modified":"2024-05-01T10:00:00Z"}],"offset":0,"limit":20,"total_hits":1}""", 0)
        val h = page.hits.single()
        assertEquals("AANobbMI", h.id); assertEquals("jellysquid3", h.author); assertEquals(1, page.total)
        assertEquals(1714557600000L, h.updated)

        val v = ModrinthSource.parseVersion(LenientJson.parseToJsonElement("""{"id":"v1","project_id":"AANobbMI","name":"Sodium 0.5.8","version_number":"mc1.20.1-0.5.8","game_versions":["1.20.1"],"version_type":"beta","loaders":["fabric"],"date_published":"2024-05-01T10:00:00Z","files":[{"url":"https://cdn.modrinth.com/data/AANobbMI/versions/v1/sodium.jar","filename":"sodium.jar","hashes":{"sha1":"abc"},"size":10,"primary":true}],"dependencies":[{"project_id":"P7dR8mSH","dependency_type":"required"},{"project_id":"x","dependency_type":"incompatible"}]}""").jsonObject)
        assertEquals(ReleaseType.BETA, v.releaseType)
        assertEquals("abc", v.primaryFile!!.sha1)
        assertEquals(DependencyType.REQUIRED, v.dependencies[0].type)
        assertEquals(DependencyType.INCOMPATIBLE, v.dependencies[1].type)
    }

    @Test fun curseForgeFile() {
        val v = CurseForgeSource.parseFile(LenientJson.parseToJsonElement("""{"id":4567,"modId":238222,"displayName":"JEI 15","fileName":"jei.jar","releaseType":1,"fileDate":"2024-01-01T00:00:00Z","fileLength":99,"downloadUrl":null,"gameVersions":["1.20.1","Forge","NeoForge","Client"],"hashes":[{"value":"md5x","algo":2},{"value":"sha1x","algo":1}],"dependencies":[{"modId":1,"relationType":3},{"modId":2,"relationType":2}]}""").jsonObject)
        assertEquals("238222", v.projectId); assertEquals(listOf("1.20.1"), v.gameVersions)
        assertEquals(listOf("forge", "neoforge"), v.loaders)
        assertNull(v.primaryFile!!.url) // author blocks third-party downloads
        assertEquals("sha1x", v.primaryFile!!.sha1)
        assertEquals(DependencyType.REQUIRED, v.dependencies[0].type)
    }

    @Test fun curseForgeParams() {
        val p = CurseForgeSource.searchParams(SearchQuery("", ProjectType.SHADER, "1.21", listOf("quilt"), emptyList(), SortOrder.RELEVANCE, 9990, 50))
        assertTrue(p, p.contains("classId=6552")); assertTrue(p, decode(p).contains("modLoaderTypes=[\"Quilt\",\"Fabric\"]")); assertTrue(p.contains("sortField=2"))
        assertTrue(p.contains("index=9950")) // index + pageSize must stay within 10 000
    }

    @Test fun loadersForInstances() {
        assertEquals(listOf("quilt", "fabric"), LoaderType.QUILT.contentLoaders("1.20.1"))
        assertEquals(listOf("neoforge", "forge"), LoaderType.NEOFORGE.contentLoaders("1.20.1"))
        assertEquals(listOf("neoforge"), LoaderType.NEOFORGE.contentLoaders("1.21.1"))
        assertTrue(LoaderType.VANILLA.contentLoaders("1.21").isEmpty())
        assertEquals("saves/World 1/datapacks", ProjectType.DATAPACK.folder("World 1"))
    }

    @Test fun bestPrefersNewestRelease() {
        fun v(id: String, t: ReleaseType, time: Long) = ProjectVersion(Platform.MODRINTH, id, "p", id, id, emptyList(), emptyList(), t, time, 0, emptyList(), emptyList())
        assertEquals("r2", listOf(v("b3", ReleaseType.BETA, 3), v("r2", ReleaseType.RELEASE, 2), v("r1", ReleaseType.RELEASE, 1)).best()!!.id)
        assertEquals("b3", listOf(v("a4", ReleaseType.ALPHA, 4), v("b3", ReleaseType.BETA, 3)).best()!!.id)
        assertFalse(emptyList<ProjectVersion>().best() != null)
    }
}
