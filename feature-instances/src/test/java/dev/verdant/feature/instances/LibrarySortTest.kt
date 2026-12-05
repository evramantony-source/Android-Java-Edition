package dev.verdant.feature.instances

import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.engine.versions.GameVersions
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibrarySortTest {
    private val list = listOf(
        Instance("a", "Alpha", "1.20.1", "1.20.1", LoaderType.FORGE, createdAt = 1, lastPlayed = 30, playTimeMs = 5),
        Instance("b", "beta", "1.21.4", "1.21.4", createdAt = 3, lastPlayed = 10, playTimeMs = 50),
        Instance("c", "Gamma", "1.12.2", "1.12.2", pinned = true, createdAt = 2, lastPlayed = 0, group = "Old"),
    )

    @get:Rule val tmp = TemporaryFolder()

    /** Version order comes from Mojang's release times (cached manifest), not from the numbers. */
    @Before fun manifest() {
        val home = tmp.newFolder("minecraft")
        home.resolve("versions").apply { mkdirs() }.resolve("version_manifest_v2.json").writeText(
            """{"versions": [
              {"id": "1.21.4", "type": "release", "releaseTime": "2024-12-03T10:12:57+00:00"},
              {"id": "1.20.1", "type": "release", "releaseTime": "2023-06-12T13:25:51+00:00"},
              {"id": "1.12.2", "type": "release", "releaseTime": "2017-09-18T08:39:46+00:00"}
            ]}"""
        )
        GameVersions.gameHome = home
    }

    private fun ids(ui: LibraryUi) = InstancesViewModel.filterSortGroup(list, ui, "Other").flatMap { it.second }.map { it.id }

    @Test fun sorts() {
        assertEquals(listOf("c", "a", "b"), ids(LibraryUi(sort = SortBy.LAST_PLAYED)))
        assertEquals(listOf("a", "b", "c"), ids(LibraryUi(sort = SortBy.NAME)))
        assertEquals(listOf("b", "c", "a"), ids(LibraryUi(sort = SortBy.CREATED)))
        assertEquals(listOf("b", "a", "c"), ids(LibraryUi(sort = SortBy.PLAY_TIME)))
        assertEquals(listOf("b", "a", "c"), ids(LibraryUi(sort = SortBy.GAME_VERSION)))
    }

    @Test fun searches() {
        assertEquals(listOf("a"), ids(LibraryUi(query = "forge")))
        assertEquals(listOf("b"), ids(LibraryUi(query = "1.21")))
        assertEquals(emptyList<String>(), ids(LibraryUi(query = "zzz")))
    }

    @Test fun groups() {
        val byLoader = InstancesViewModel.filterSortGroup(list, LibraryUi(group = GroupBy.LOADER, sort = SortBy.NAME), "Other")
        assertEquals(setOf("Forge", "Vanilla"), byLoader.map { it.first }.toSet())
        val byGroup = InstancesViewModel.filterSortGroup(list, LibraryUi(group = GroupBy.GROUP), "Other")
        assertEquals(setOf("Old", "Other"), byGroup.map { it.first }.toSet())
        val byVersion = InstancesViewModel.filterSortGroup(list, LibraryUi(group = GroupBy.GAME_VERSION), "Other")
        assertEquals(listOf("1.21.4", "1.20.1", "1.12.2"), byVersion.map { it.first })
    }
}
