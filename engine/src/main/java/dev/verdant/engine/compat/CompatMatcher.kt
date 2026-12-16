package dev.verdant.engine.compat

import dev.verdant.core.compat.CompatFile
import dev.verdant.core.compat.Match
import dev.verdant.core.compat.ResolvedCompat
import dev.verdant.engine.versions.GameVersions

/** Picks the compat/overrides.json rules that apply to a game version and loader. */
object CompatMatcher {
    /** The phone a rule's "devices" and "gpus" are checked against; null fields match no such rule. */
    data class Device(val model: String? = null, val gpu: String? = null)

    fun resolve(file: CompatFile, mcVersion: String, loader: String, device: Device = Device()): ResolvedCompat =
        ResolvedCompat.merge(file.rules.filter { matches(it.match, mcVersion, loader, device) })

    /**
     * Every condition given must hold; an empty match applies to every version. Ranges ("from",
     * "to") use Mojang's release times. A version whose release time isn't known yet (not in the
     * cached manifest) is treated as newer than every known one, so "from" rules still reach it.
     */
    fun matches(m: Match, mcVersion: String, loader: String, device: Device = Device()): Boolean {
        if (m.versions.isNotEmpty() && mcVersion !in m.versions) return false
        if (m.devices.isNotEmpty() && m.devices.none { d -> device.model?.startsWith(d, ignoreCase = true) == true }) return false
        if (m.gpus.isNotEmpty() && m.gpus.none { g ->
                device.gpu != null && runCatching { Regex(g, RegexOption.IGNORE_CASE).containsMatchIn(device.gpu) }.getOrDefault(false) }) return false
        if (m.pattern != null && runCatching { !Regex(m.pattern!!).containsMatchIn(mcVersion) }.getOrDefault(true)) return false
        if (m.types.isNotEmpty() && GameVersions.type(mcVersion) !in m.types) return false
        if (m.loaders.isNotEmpty() && m.loaders.none { it.equals(loader, ignoreCase = true) }) return false
        val t = GameVersions.releaseTime(mcVersion) ?: Long.MAX_VALUE
        m.from?.let { from -> val f = GameVersions.releaseTime(from) ?: return false; if (t < f) return false }
        m.to?.let { to -> val e = GameVersions.releaseTime(to) ?: return false; if (t > e) return false }
        return true
    }
}
