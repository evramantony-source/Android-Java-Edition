package dev.verdant.core.device

import dev.verdant.core.launch.PreLaunchChecker
import dev.verdant.core.model.GlobalGameSettings

/** GPU families that behave differently with the game's renderers. */
enum class GpuFamily { ADRENO, MALI, XCLIPSE, POWERVR, OTHER }

/** What the tuner knows about the device. */
data class DeviceProfile(
    val totalRamMb: Int,
    /** OpenGL ES renderer string, e.g. "Adreno (TM) 740" or "Mali-G78 MC24"; null if it couldn't be read. */
    val glRenderer: String?,
    val cpuCores: Int,
    /** Fastest core's top clock in MHz; 0 if unknown. */
    val maxCpuMhz: Int,
    /** Screen size in pixels, long side first. */
    val screenLong: Int,
    val screenShort: Int,
)

/** Settings the tuner suggests, and why, in plain words. */
data class Tuning(val ramMb: Int, val resolutionScale: Int, val tier: Tier, val reasons: List<String>) {
    enum class Tier { LOW, MID, HIGH }

    fun applyTo(g: GlobalGameSettings) = g.copy(ramMb = ramMb, resolutionScale = resolutionScale)
}

/**
 * First-run device auto-tuning: picks game memory and render resolution from the device's RAM,
 * GPU and processor. The renderer stays on Automatic, which already picks per GPU and version.
 * Pure, for tests.
 */
object DeviceTuning {
    fun gpuFamily(glRenderer: String?): GpuFamily {
        val r = glRenderer?.lowercase() ?: return GpuFamily.OTHER
        return when {
            "adreno" in r -> GpuFamily.ADRENO
            "mali" in r || "immortalis" in r -> GpuFamily.MALI
            "xclipse" in r || "samsung" in r && "amd" in r -> GpuFamily.XCLIPSE
            "powervr" in r -> GpuFamily.POWERVR
            else -> GpuFamily.OTHER
        }
    }

    /** The GPU's model number: 740 for "Adreno (TM) 740", 78 for "Mali-G78 MC24", 0 if none. */
    fun gpuModel(glRenderer: String?): Int {
        val r = glRenderer ?: return 0
        return when (gpuFamily(r)) {
            GpuFamily.ADRENO -> Regex("""(\d{3})""").find(r)?.value?.toInt() ?: 0
            GpuFamily.MALI -> Regex("""[GT](\d{2,3})""", RegexOption.IGNORE_CASE).find(r)?.groupValues?.get(1)?.toInt()
                ?: if ("immortalis" in r.lowercase()) 720 else 0
            GpuFamily.XCLIPSE -> Regex("""(\d{3})""").find(r)?.value?.toInt() ?: 0
            else -> 0
        }
    }

    fun tier(p: DeviceProfile): Tuning.Tier {
        val family = gpuFamily(p.glRenderer)
        val model = gpuModel(p.glRenderer)
        val gpu = when (family) {
            GpuFamily.ADRENO -> when { model >= 730 -> 2; model >= 640 -> 1; else -> 0 }
            // Mali-G7x/G7xx and Immortalis are high end; G5x/G6xx mid; older low.
            GpuFamily.MALI -> when { model >= 710 || model in 76..99 -> 2; model >= 610 || model in 52..75 -> 1; else -> 0 }
            GpuFamily.XCLIPSE -> 2
            GpuFamily.POWERVR -> 0
            GpuFamily.OTHER -> 1
        }
        val cpu = when { p.maxCpuMhz >= 2800 -> 2; p.maxCpuMhz >= 2200 || p.maxCpuMhz == 0 -> 1; else -> 0 }
        val ram = when { p.totalRamMb >= 7000 -> 2; p.totalRamMb >= 3800 -> 1; else -> 0 }
        return when (minOf(gpu, cpu, ram)) { 2 -> Tuning.Tier.HIGH; 1 -> Tuning.Tier.MID; else -> Tuning.Tier.LOW }
    }

    fun recommend(p: DeviceProfile): Tuning {
        val reasons = mutableListOf<String>()
        val tier = tier(p)
        val ram = when {
            p.totalRamMb < 3000 -> 1024
            p.totalRamMb < 4500 -> 1536
            p.totalRamMb < 6500 -> 2048
            p.totalRamMb < 9000 -> 3072
            else -> 4096
        }.coerceAtMost(PreLaunchChecker.safeMaxMemory(p.totalRamMb)).coerceAtLeast(768)
        reasons += "Memory: $ram MB of this device's ${p.totalRamMb} MB, leaving the rest for Android and the renderer. Modpacks can ask for more on their own."
        var scale = when (tier) { Tuning.Tier.HIGH -> 100; Tuning.Tier.MID -> 75; Tuning.Tier.LOW -> 50 }
        // Very sharp screens cost a lot of GPU time for little visible gain.
        if (p.screenShort > 1200 && scale > 75) { scale = 75; reasons += "Resolution: 75 % because the screen is very sharp (${p.screenLong}×${p.screenShort})." }
        else reasons += "Resolution: $scale % for a ${tier.name.lowercase()}-end ${p.glRenderer ?: "GPU"}."
        if (gpuFamily(p.glRenderer) == GpuFamily.POWERVR) reasons += "PowerVR GPUs run the game slowly; keep render distance low."
        return Tuning(ram, scale, tier, reasons)
    }
}
