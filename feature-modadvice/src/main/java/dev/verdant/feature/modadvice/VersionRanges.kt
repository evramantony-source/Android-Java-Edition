package dev.verdant.feature.modadvice

/**
 * Version ranges as mods write them. Every function answers null when it can't read the range or
 * the version (snapshots, unexpanded `${...}` placeholders, syntax it doesn't know): the advice
 * then stays quiet rather than warn about something that may be fine.
 */
object VersionRanges {
    /** A release-style version: numbers, plus an optional pre-release tag ("1.21-pre.1", "2.0-beta"). */
    data class Version(val parts: List<Int>, val pre: String?) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            val n = maxOf(parts.size, other.parts.size)
            for (k in 0 until n) {
                val c = parts.getOrElse(k) { 0 }.compareTo(other.parts.getOrElse(k) { 0 })
                if (c != 0) return c
            }
            if (pre == other.pre) return 0
            if (pre == null) return 1
            if (other.pre == null) return -1
            val a = pre.split('.', '-'); val b = other.pre.split('.', '-')
            for (k in 0 until minOf(a.size, b.size)) {
                val x = a[k].toIntOrNull(); val y = b[k].toIntOrNull()
                val c = if (x != null && y != null) x.compareTo(y) else if (x != null) -1 else if (y != null) 1 else a[k].compareTo(b[k])
                if (c != 0) return c
            }
            return a.size.compareTo(b.size)
        }
    }

    private val VERSION = Regex("""^(\d+(?:\.\d+)*)(?:[-+](.+))?$""")

    fun parse(v: String): Version? {
        val m = VERSION.matchEntire(v.trim()) ?: return null
        val pre = m.groupValues[2].ifEmpty { null }?.substringBefore('+')
        return Version(m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }, pre)
    }

    /** Whether [version] fits a Fabric/Quilt range: `||` between alternatives, spaces between conditions. */
    fun fabric(range: String, version: String): Boolean? {
        val r = range.trim()
        if (r.isEmpty() || r == "*") return true
        if (r.contains("\${")) return null
        val v = parse(version) ?: return null
        var unknown = false
        for (alt in r.split("||")) {
            val conds = alt.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (conds.isEmpty()) continue
            val results = conds.map { cond(it, v) }
            if (results.any { it == false }) continue
            if (results.any { it == null }) { unknown = true; continue }
            return true
        }
        return if (unknown) null else false
    }

    private fun cond(c: String, v: Version): Boolean? {
        if (c == "*" || c.equals("x", true)) return true
        val op = listOf(">=", "<=", ">", "<", "=", "~", "^").firstOrNull { c.startsWith(it) } ?: ""
        val body = c.removePrefix(op).trim().removePrefix("v")
        val pieces = body.substringBefore('-').split('.')
        val wild = pieces.indexOfFirst { it == "x" || it == "X" || it == "*" }
        if (wild >= 0) {
            if (op != "" && op != "=") return null
            val fixed = pieces.take(wild).map { it.toIntOrNull() ?: return null }
            return fixed.indices.all { v.parts.getOrElse(it) { 0 } == fixed[it] }
        }
        val t = parse(body) ?: return null
        return when (op) {
            ">=" -> v >= t
            "<=" -> v <= t
            ">" -> v > t
            "<" -> v < t
            "", "=" -> v.compareTo(t) == 0
            // ~1.20.1 → >=1.20.1 <1.21; ~1.20 → >=1.20 <1.21; ~1 → >=1 <2
            "~" -> v >= t && v < Version(bump(t.parts, if (t.parts.size >= 2) 1 else 0), "")
            // ^1.20.1 → >=1.20.1 <2
            "^" -> v >= t && v < Version(bump(t.parts, 0), "")
            else -> null
        }
    }

    /** [parts] with position [at] raised by one and everything after it dropped; with "" as pre this is the lowest version there. */
    private fun bump(parts: List<Int>, at: Int) = parts.take(at) + (parts.getOrElse(at) { 0 } + 1)

    /**
     * Whether [version] fits a Maven range as Forge/NeoForge mods.toml write it: `[1.20.1,1.21)`,
     * `[1.20.1]`, `[1.20,)`, several joined by commas. A bare version is only a recommendation, so it fits.
     */
    fun maven(range: String, version: String): Boolean? {
        val r = range.trim()
        if (r.isEmpty() || r == "*") return true
        if (r.contains("\${")) return null
        val v = parse(version) ?: return null
        if (!r.startsWith("[") && !r.startsWith("(")) return if (parse(r) != null) true else null
        val sets = Regex("""([\[(])([^\])]*)([\])])""").findAll(r).toList()
        if (sets.isEmpty()) return null
        for (s in sets) {
            val open = s.groupValues[1]; val body = s.groupValues[2]; val close = s.groupValues[3]
            val bounds = body.split(',').map { it.trim() }
            if (bounds.size == 1) {
                val t = parse(bounds[0]) ?: return null
                if (v.compareTo(t) == 0) return true
                continue
            }
            if (bounds.size != 2) return null
            val lo = bounds[0].takeIf { it.isNotEmpty() }?.let { parse(it) ?: return null }
            val hi = bounds[1].takeIf { it.isNotEmpty() }?.let { parse(it) ?: return null }
            val okLo = lo == null || (if (open == "[") v >= lo else v > lo)
            val okHi = hi == null || (if (close == "]") v <= hi else v < hi)
            if (okLo && okHi) return true
        }
        return false
    }

    /** Fabric syntax for Fabric/Quilt metadata, Maven syntax for Forge/NeoForge. */
    fun matches(range: String, version: String, loader: String?): Boolean? =
        if (loader == "Forge" || loader == "NeoForge") maven(range, version) else fabric(range, version)
}
