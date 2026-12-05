package dev.verdant.launcher.game

import org.junit.Assert.assertEquals
import org.junit.Test

class FpsHistoryTest {
    @Test fun keepsOnlyTheLastSamples() {
        val h = FpsHistory(capacity = 3)
        listOf(10, 20, 30, 40).forEach(h::add)
        assertEquals(listOf(20, 30, 40), h.samples)
        assertEquals(40, h.current)
        assertEquals(30, h.average)
    }

    @Test fun minimumSkipsLoadingZeros() {
        val h = FpsHistory()
        listOf(0, 0, 45, 60, 38).forEach(h::add)
        assertEquals(38, h.minimum)
        assertEquals(0, FpsHistory().minimum)
    }

    @Test fun frameTime() {
        assertEquals("16.7", FpsHistory.frameTimeMs(60))
        assertEquals("–", FpsHistory.frameTimeMs(0))
    }
}
