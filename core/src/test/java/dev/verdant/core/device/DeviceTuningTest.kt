package dev.verdant.core.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTuningTest {
    @Test fun recognisesGpus() {
        assertEquals(GpuFamily.ADRENO, DeviceTuning.gpuFamily("Adreno (TM) 740"))
        assertEquals(740, DeviceTuning.gpuModel("Adreno (TM) 740"))
        assertEquals(GpuFamily.MALI, DeviceTuning.gpuFamily("Mali-G78 MC24"))
        assertEquals(78, DeviceTuning.gpuModel("Mali-G78 MC24"))
        assertEquals(710, DeviceTuning.gpuModel("Mali-G710 MC10"))
        assertEquals(GpuFamily.MALI, DeviceTuning.gpuFamily("Immortalis-G720 MC12"))
        assertEquals(GpuFamily.POWERVR, DeviceTuning.gpuFamily("PowerVR Rogue GE8320"))
        assertEquals(GpuFamily.OTHER, DeviceTuning.gpuFamily(null))
    }

    @Test fun flagshipGetsFullResolution() {
        val t = DeviceTuning.recommend(DeviceProfile(12_000, "Adreno (TM) 750", 8, 3300, 2400, 1080))
        assertEquals(Tuning.Tier.HIGH, t.tier)
        assertEquals(4096, t.ramMb)
        assertEquals(100, t.resolutionScale)
    }

    @Test fun sharpScreensAreCapped() {
        assertEquals(75, DeviceTuning.recommend(DeviceProfile(12_000, "Adreno (TM) 750", 8, 3300, 3120, 1440)).resolutionScale)
    }

    @Test fun midAndLowRange() {
        val mid = DeviceTuning.recommend(DeviceProfile(6_000, "Mali-G57 MC2", 8, 2400, 2400, 1080))
        assertEquals(Tuning.Tier.MID, mid.tier)
        assertEquals(2048, mid.ramMb)
        assertEquals(75, mid.resolutionScale)
        val low = DeviceTuning.recommend(DeviceProfile(3_000, "PowerVR Rogue GE8320", 8, 2000, 1600, 720))
        assertEquals(Tuning.Tier.LOW, low.tier)
        assertEquals(50, low.resolutionScale)
        assertTrue(low.ramMb <= 3_000 - 1536)
        assertTrue(low.reasons.any { "PowerVR" in it })
    }

    @Test fun unknownCpuClockCountsAsMidRange() {
        assertEquals(Tuning.Tier.MID, DeviceTuning.tier(DeviceProfile(8_000, "Adreno (TM) 740", 8, 0, 2400, 1080)))
    }
}
