package dev.verdant.feature.stats

import dev.verdant.core.home.LaunchRecord
import dev.verdant.core.model.Instance
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsTest {
    private fun inst(id: String, v: String, ms: Long, last: Long) = Instance(id, id, v, v, playTimeMs = ms, lastPlayed = last)

    @Test fun addsUpPlayTimeAndLaunches() {
        val now = 100 * Stats.DAY
        val list = listOf(inst("a", "1.20.1", 3_600_000, 50), inst("b", "1.20.1", 600_000, 90), inst("c", "1.8.9", 1_800_000, 10), inst("d", "1.21", 0, 0))
        val history = listOf(LaunchRecord(now - Stats.DAY, "a", "a", "1.20.1", "VANILLA"), LaunchRecord(now - 40 * Stats.DAY, "c", "c", "1.8.9", "VANILLA"))
        val s = Stats.of(list, history, now)
        assertEquals(6_000_000, s.totalMs)
        assertEquals(listOf("a", "c", "b"), s.instances.map { it.id })
        assertEquals("1.20.1", s.versions.first().version)
        assertEquals(4_200_000, s.versions.first().ms)
        assertEquals("b", s.lastPlayed?.id)
        assertEquals(2, s.launches)
        assertEquals(1, s.launches30d)
        assertEquals("a", s.recent.first().instanceId)
    }
}
