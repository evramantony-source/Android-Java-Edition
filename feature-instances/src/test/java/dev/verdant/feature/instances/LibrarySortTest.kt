package dev.verdant.feature.instances

import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortTest {
    private val list = listOf(
        Instance("a", "Alpha", "1.20.1", "1.20.1", LoaderType.FORGE, createdAt = 1, lastPlayed = 30, playTimeMs = 5),
        Instance("b", "beta", "1.21.4", "1.21.4", createdAt = 3, lastPlayed = 10, playTimeMs = 50),
        Instance("c", "Gamma", "1.12.2", "1.12.2", pinned = true, createdAt = 2, lastPlayed = 0, group = "Old"),
    )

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
