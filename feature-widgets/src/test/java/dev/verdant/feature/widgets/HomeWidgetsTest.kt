package dev.verdant.feature.widgets

import dev.verdant.core.model.Instance
import dev.verdant.studio.SkinLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeWidgetsTest {
    private fun inst(id: String, pinned: Boolean = false, ms: Long = 0, last: Long = 0) = Instance(id, id, "1.21", "1.21", pinned = pinned, playTimeMs = ms, lastPlayed = last)

    @Test fun lastPlayedAndFavorites() {
        val list = listOf(inst("a", ms = 50, last = 5), inst("b", pinned = true, last = 1), inst("c", pinned = true, last = 9), inst("d", ms = 90))
        assertEquals("c", HomeWidgets.lastPlayed(list)?.id)
        assertEquals(listOf("c", "b"), HomeWidgets.favorites(list).map { it.id })
        // No pins: the most played.
        assertEquals(listOf("d", "a"), HomeWidgets.favorites(list.map { it.copy(pinned = false) }).map { it.id })
        assertNull(HomeWidgets.lastPlayed(listOf(inst("x"))))
    }

    @Test fun skinOfTheDayIsStableForADay() {
        val skins = (1..5).map { SkinLibrary.Entry("s$it", "Skin $it") }
        val today = HomeWidgets.skinOfTheDay(skins, 20000)
        assertEquals(today, HomeWidgets.skinOfTheDay(skins.reversed(), 20000))
        val week = (20000L..20013L).mapNotNull { HomeWidgets.skinOfTheDay(skins, it)?.id }.toSet()
        assert(week.size > 1) { "should change from day to day" }
        assertNull(HomeWidgets.skinOfTheDay(emptyList(), 1))
    }
}
