package dev.verdant.feature.quicksettings

import java.io.BufferedReader

/**
 * Works out the runtime names of the few game members the options bridge uses, for versions
 * whose code isn't in Mojang's own names: vanilla 1.14.4–1.21.11 (obfuscated, "official"),
 * Fabric/Quilt on those versions ("intermediary") and Forge 1.17–1.20.x ("srg").
 *
 * Inputs are only official files the launcher already trusts: Mojang's client mappings (listed in
 * the version JSON with their SHA-1), Fabric's intermediary jar and Forge's MCPConfig zip, both
 * already in the libraries folder when that loader is installed.
 *
 * Output: lines for names.properties, `ns.<namespace>.<key>=<owner>|<name>|<descriptor>`, where
 * key is one of [MEMBERS] (Mojang's names, as the bridge writes them).
 */
object BridgeNames {
    private const val MC = "net/minecraft/client/Minecraft"
    private const val OPTIONS = "net/minecraft/client/Options"
    private const val OPTION_INSTANCE = "net/minecraft/client/OptionInstance"
    private const val WINDOW = "com/mojang/blaze3d/platform/Window"
    private const val LEVEL_RENDERER = "net/minecraft/client/renderer/LevelRenderer"

    /** Same list as OptionsBridge.MEMBERS (the agent's built-in "named" namespace). */
    val MEMBERS = listOf(
        "$MC.getInstance()L$MC;",
        "$MC.options:L$OPTIONS;",
        "$MC.levelRenderer:L$LEVEL_RENDERER;",
        "$MC.getWindow()L$WINDOW;",
        "$MC.resizeDisplay()V",
        "$MC.resizeGui()V",
        "$OPTIONS.save()V",
        "$OPTIONS.renderDistance()L$OPTION_INSTANCE;",
        "$OPTIONS.simulationDistance()L$OPTION_INSTANCE;",
        "$OPTIONS.framerateLimit()L$OPTION_INSTANCE;",
        "$OPTIONS.guiScale()L$OPTION_INSTANCE;",
        "$OPTIONS.sensitivity()L$OPTION_INSTANCE;",
        "$OPTIONS.renderDistance:I",
        "$OPTIONS.simulationDistance:I",
        "$OPTIONS.framerateLimit:I",
        "$OPTIONS.guiScale:I",
        "$OPTIONS.sensitivity:D",
        "$OPTION_INSTANCE.get()Ljava/lang/Object;",
        "$OPTION_INSTANCE.set(Ljava/lang/Object;)V",
        "$WINDOW.setFramerateLimit(I)V",
        "$LEVEL_RENDERER.allChanged()V",
    )

    /** A member key split up: owner class, name, descriptor (fields: the type), and whether it's a method. */
    data class Key(val owner: String, val name: String, val desc: String, val method: Boolean) {
        companion object {
            fun parse(key: String): Key {
                val split = listOf(key.indexOf('('), key.indexOf(':')).filter { it >= 0 }.min()
                val dot = key.lastIndexOf('.', split)
                val method = key[split] == '('
                return Key(key.substring(0, dot), key.substring(dot + 1, split), if (method) key.substring(split) else key.substring(split + 1), method)
            }
        }
    }

    /**
     * A resolved member in one namespace. [alts]: the same member as declared in other classes
     * (an interface method the owner implements); Fabric and Forge name such a method after the
     * class that declares it, so their names are looked up there when the owner has none.
     */
    data class Ref(val owner: String, val name: String, val desc: String, val alts: List<Ref> = emptyList()) {
        override fun toString() = "$owner|$name|$desc"
        override fun equals(other: Any?) = other is Ref && other.owner == owner && other.name == name && other.desc == desc
        override fun hashCode() = toString().hashCode()
    }

    /**
     * Mojang's ProGuard-style client mappings → "official" refs for [MEMBERS]. Keys missing from
     * this version (e.g. OptionInstance before 1.19) are left out.
     */
    fun official(mojang: BufferedReader): Map<String, Ref> {
        val keys = MEMBERS.map(Key::parse)
        val wantedClasses = keys.map { it.owner.replace('/', '.') }.toSet()
        val classes = HashMap<String, String>()            // named (dots) → obf (dots), every class
        val members = HashMap<String, MutableList<Triple<String, String, String>>>() // named class → (named sig, obf name, kind)
        // Wanted method signatures (no owner) → every class declaring one: (named class, obf name).
        val wantedSigs = keys.filter { it.method }.map { "${it.name}${it.desc}" }.toSet()
        val elsewhere = HashMap<String, MutableList<Pair<String, String>>>()
        var currentAny: String? = null
        var current: String? = null
        mojang.forEachLine { raw ->
            if (raw.isEmpty() || raw.startsWith("#")) return@forEachLine
            if (!raw[0].isWhitespace()) {
                val arrow = raw.indexOf(" -> ")
                if (arrow < 0 || !raw.endsWith(":")) { current = null; return@forEachLine }
                val named = raw.substring(0, arrow)
                classes[named] = raw.substring(arrow + 4, raw.length - 1)
                current = named.takeIf { it in wantedClasses }
                currentAny = named
                return@forEachLine
            }
            val line0 = raw.trim()
            if (current == null) {
                // Other classes: only a wanted method signature is of interest (cheap check first).
                val any = currentAny ?: return@forEachLine
                val a = line0.indexOf(" -> ")
                val paren = line0.indexOf('(')
                if (a < 0 || paren < 0 || paren > a) return@forEachLine
                val left = line0.substring(0, a).replace(Regex("^\\d+:\\d+:"), "")
                val sp = left.indexOf(' ')
                val p2 = left.indexOf('(')
                if (sp < 0 || p2 < sp) return@forEachLine
                val name = left.substring(sp + 1, p2)
                if (wantedSigs.none { it.startsWith("$name(") }) return@forEachLine
                val args = left.substring(p2 + 1, left.indexOf(')', p2)).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val sig = "$name(${args.joinToString("") { javaToDesc(it) }})${javaToDesc(left.substring(0, sp))}"
                if (sig in wantedSigs) elsewhere.getOrPut(sig) { mutableListOf() } += any to line0.substring(a + 4)
                return@forEachLine
            }
            val cls = current ?: return@forEachLine
            val line = line0
            if (line.startsWith("#")) return@forEachLine
            val arrow = line.indexOf(" -> ")
            if (arrow < 0) return@forEachLine
            val obf = line.substring(arrow + 4)
            val left = line.substring(0, arrow).replace(Regex("^\\d+:\\d+:"), "")
            val paren = left.indexOf('(')
            val space = left.indexOf(' ')
            if (space < 0) return@forEachLine
            val type = left.substring(0, space)
            if (paren < 0) {
                members.getOrPut(cls) { mutableListOf() } += Triple("${left.substring(space + 1)}:${javaToDesc(type)}", obf, "f")
            } else {
                val name = left.substring(space + 1, paren)
                val args = left.substring(paren + 1, left.indexOf(')', paren)).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                members.getOrPut(cls) { mutableListOf() } += Triple("$name(${args.joinToString("") { javaToDesc(it) }})${javaToDesc(type)}", obf, "m")
            }
        }
        val toObf: (String) -> String = { internal -> classes[internal.replace('/', '.')]?.replace('.', '/') ?: internal }
        val out = LinkedHashMap<String, Ref>()
        for ((i, k) in keys.withIndex()) {
            val sig = if (k.method) "${k.name}${k.desc}" else "${k.name}:${k.desc}"
            val hit = members[k.owner.replace('/', '.')]?.firstOrNull { it.first == sig && (it.third == "m") == k.method } ?: continue
            val owner = toObf(k.owner)
            val desc = remapDesc(k.desc, toObf)
            val alts = if (!k.method) emptyList() else elsewhere[sig].orEmpty().filter { it.first != k.owner.replace('/', '.') }
                .map { (c, obf) -> Ref(toObf(c.replace('.', '/')), obf, desc) }
            out[MEMBERS[i]] = Ref(owner, hit.second, desc, alts)
        }
        return out
    }

    /**
     * Fabric intermediary (tiny v1 or v2, official → intermediary) applied to [official] refs.
     */
    fun intermediary(official: Map<String, Ref>, tiny: BufferedReader): Map<String, Ref> {
        val header = tiny.readLine() ?: return emptyMap()
        val cols = header.split('\t')
        val v2 = cols.firstOrNull() == "tiny"
        val nsCols = if (v2) cols.drop(3) else cols.drop(1)
        val from = nsCols.indexOf("official")
        val to = nsCols.indexOf("intermediary")
        if (from < 0 || to < 0) return emptyMap()
        val classes = HashMap<String, String>()
        val members = HashMap<String, String>() // "owner|name|desc" (official) → intermediary name
        var owner: String? = null
        tiny.forEachLine { line ->
            val p = line.split('\t')
            if (v2) {
                when {
                    p.size >= 1 + nsCols.size && p[0] == "c" -> { owner = p[1 + from]; classes[p[1 + from]] = p[1 + to] }
                    p.size >= 3 + nsCols.size && p[0] == "" && (p[1] == "m" || p[1] == "f") && owner != null ->
                        members["$owner|${p[3 + from]}|${p[2]}"] = p[3 + to]
                }
            } else {
                when (p.firstOrNull()) {
                    "CLASS" -> if (p.size > 1 + to) classes[p[1 + from]] = p[1 + to]
                    "METHOD", "FIELD" -> if (p.size > 3 + to) members["${p[1]}|${p[3 + from]}|${p[2]}"] = p[3 + to]
                }
            }
        }
        val map: (String) -> String = { classes[it] ?: it }
        // A member intermediary doesn't list keeps its official name (Fabric does the same at run time);
        // an owner class it doesn't list means these mappings are for another version: leave it out.
        return official.filterValues { it.owner in classes }.mapValues { (_, r) ->
            val name = members["${r.owner}|${r.name}|${r.desc}"]
                ?: r.alts.firstNotNullOfOrNull { a -> members["${a.owner}|${a.name}|${a.desc}"] }
                ?: r.name
            Ref(map(r.owner), name, remapDesc(r.desc, map))
        }
    }

    /**
     * Forge MCPConfig joined.tsrg (tsrg v1 or v2, obf → srg) applied to [official] refs. Forge
     * 1.17–1.20.x keeps Mojang's class names but SRG member names (m_91087_) at run time.
     */
    fun srg(official: Map<String, Ref>, tsrg: BufferedReader): Map<String, Ref> {
        val first = tsrg.readLine() ?: return emptyMap()
        val v2 = first.startsWith("tsrg2")
        val classes = HashMap<String, String>()
        val members = HashMap<String, String>() // "owner|name|desc-or-empty" → srg name
        var owner: String? = null
        fun handle(line: String) {
            if (line.isEmpty() || line.startsWith("#")) return
            if (line.startsWith("\t\t")) return // tsrg2 parameters
            if (line.startsWith("\t")) {
                val p = line.trim().split(' ')
                val o = owner ?: return
                when {
                    p.size >= 3 && p[1].startsWith("(") -> members["$o|${p[0]}|${p[1]}"] = p[2]
                    p.size >= 2 -> members["$o|${p[0]}|"] = p[1]
                }
            } else {
                val p = line.split(' ')
                if (p.size >= 2) { owner = p[0]; classes[p[0]] = p[1] }
            }
        }
        if (!v2) handle(first)
        tsrg.forEachLine(::handle)
        // MCPConfig 1.17+ names classes "net/minecraft/src/C_1234_", but Forge (1.17–1.20.4) runs
        // with Mojang's class names and SRG member names: use the Mojang name for those classes.
        val mojang = mojangClasses(official)
        val map: (String) -> String = { c -> classes[c]?.let { if (it.startsWith("net/minecraft/src/C_")) mojang[c] ?: it else it } ?: c }
        return official.mapValues { (_, r) ->
            val name = members["${r.owner}|${r.name}|${r.desc}"] ?: members["${r.owner}|${r.name}|"]
                ?: r.alts.firstNotNullOfOrNull { a -> members["${a.owner}|${a.name}|${a.desc}"] }
                ?: r.name
            Ref(map(r.owner), name, remapDesc(r.desc, map))
        }
    }

    /** Obfuscated → Mojang class names, read back from the logical keys (Mojang names) and their resolved refs. */
    internal fun mojangClasses(official: Map<String, Ref>): Map<String, String> {
        val out = HashMap<String, String>()
        val cls = Regex("L([^;]+);")
        for ((k, r) in official) {
            val key = runCatching { Key.parse(k) }.getOrNull() ?: continue
            if (key.name == r.name || r.owner == key.owner) continue // not resolved (or a 26.x identity)
            out.putIfAbsent(r.owner, key.owner)
            val a = cls.findAll(key.desc).map { it.groupValues[1] }.toList()
            val b = cls.findAll(r.desc).map { it.groupValues[1] }.toList()
            if (a.size == b.size) a.zip(b).forEach { (m, o) -> if (m != o) out.putIfAbsent(o, m) }
        }
        return out
    }

    /** names.properties content for the namespaces given. */
    fun properties(spaces: Map<String, Map<String, Ref>>): String = buildString {
        appendLine("# Runtime names for the Verdant options bridge (from Mojang/Fabric/Forge mapping files)")
        for ((ns, refs) in spaces) for ((k, r) in refs) appendLine("ns.$ns.${escape(k)}=${escape(r.toString())}")
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace(":", "\\:").replace("=", "\\=")

    /** Java source type ("int", "java.lang.Object", "int[]") → JVM descriptor with internal names. */
    internal fun javaToDesc(t: String): String {
        var base = t
        var dims = 0
        while (base.endsWith("[]")) { base = base.dropLast(2); dims++ }
        val d = when (base) {
            "void" -> "V"; "int" -> "I"; "double" -> "D"; "boolean" -> "Z"; "long" -> "J"
            "float" -> "F"; "byte" -> "B"; "char" -> "C"; "short" -> "S"
            else -> "L${base.replace('.', '/')};"
        }
        return "[".repeat(dims) + d
    }

    /** Maps every class in a descriptor through [map] (internal names). */
    internal fun remapDesc(desc: String, map: (String) -> String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < desc.length) {
            val c = desc[i]
            if (c == 'L') {
                val end = desc.indexOf(';', i)
                sb.append('L').append(map(desc.substring(i + 1, end))).append(';')
                i = end + 1
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}
