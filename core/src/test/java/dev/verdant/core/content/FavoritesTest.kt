package dev.verdant.core.content

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FavoritesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun summary(id: String, title: String = id, p: Platform = Platform.MODRINTH) =
        ProjectSummary(p, id, id.lowercase(), ProjectType.MOD, title, "desc", "author", null, 10, 2, emptyList(), 0)

    @Test fun togglesAndPersists() = runBlocking {
        val file = File(tmp.root, "favorites.json")
        val store = FavoritesStore(file)
        assertTrue(store.toggle(summary("A")))
        assertTrue(store.toggle(summary("B")))
        assertTrue(store.isFavorite(Platform.MODRINTH, "A"))
        assertFalse(store.isFavorite(Platform.CURSEFORGE, "A"))
        assertEquals(listOf("B", "A"), store.items.value.map { it.id })
        assertFalse(store.toggle(summary("A")))

        val again = FavoritesStore(file)
        assertEquals(listOf("B"), again.load().map { it.id })
        again.refresh(listOf(summary("B", "New name")))
        assertEquals("New name", FavoritesStore(file).load().single().title)
    }

    @Test fun corruptFileIsEmpty() = runBlocking {
        val file = File(tmp.root, "favorites.json").apply { writeText("{not json") }
        assertEquals(emptyList<Favorite>(), FavoritesStore(file).load())
    }

    @Test fun parsesIdsAndLinks() {
        assertEquals(ProjectRef(Platform.MODRINTH, "AANobbMI"), ProjectRefs.parse(" AANobbMI ", Platform.MODRINTH))
        assertEquals(ProjectRef(Platform.MODRINTH, "iris", ProjectType.MOD), ProjectRefs.parse("https://modrinth.com/mod/iris", Platform.CURSEFORGE))
        assertEquals(ProjectRef(Platform.MODRINTH, "fabulously-optimized", ProjectType.MODPACK), ProjectRefs.parse("modrinth.com/modpack/fabulously-optimized/versions", Platform.MODRINTH))
        assertEquals(ProjectRef(Platform.CURSEFORGE, "238222"), ProjectRefs.parse("238222", Platform.CURSEFORGE))
        assertEquals(ProjectRef(Platform.CURSEFORGE, "jei", ProjectType.MOD), ProjectRefs.parse("https://www.curseforge.com/minecraft/mc-mods/jei", Platform.MODRINTH))
        assertEquals(ProjectRef(Platform.CURSEFORGE, "238222"), ProjectRefs.parse("https://www.curseforge.com/projects/238222", Platform.MODRINTH))
        assertNull(ProjectRefs.parse("not a project", Platform.MODRINTH))
        assertNull(ProjectRefs.parse("https://example.com/mod/x", Platform.MODRINTH))
        assertNull(ProjectRefs.parse("", Platform.MODRINTH))
    }
}
