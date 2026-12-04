package dev.verdant.core.install

/**
 * Library handling shared by the installer and the launch classpath.
 * Replacement table and filters are ported from Zalith Launcher 2
 * (game/version/download/_LibraryReplacement.kt, GPL-3.0) so the files we download are
 * exactly the files the engine puts on the classpath.
 */
object Libraries {
    data class Replacement(val name: String, val path: String, val sha1: String, val url: String, val size: Long)

    /** LWJGL comes from the engine's patched component; jinput/twitch natives are desktop only. */
    fun isFiltered(name: String) =
        name.contains("org.lwjgl") || name.contains("jinput-platform") || name.contains("twitch-platform")

    fun replacementFor(name: String): Replacement? {
        val parts = name.split(":").getOrNull(2)?.split(".") ?: return null
        val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return when {
            name.startsWith("net.java.dev.jna:jna:") ->
                if (major >= 5 && minor >= 13) null else Replacement(
                    "net.java.dev.jna:jna:5.13.0", "net/java/dev/jna/jna/5.13.0/jna-5.13.0.jar",
                    "1200e7ebeedbe0d10062093f32925a912020e747",
                    "https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.jar", 1879325L
                )
            name.startsWith("com.github.oshi:oshi-core:") ->
                if (major != 6 || minor != 2) null else Replacement(
                    "com.github.oshi:oshi-core:6.3.0", "com/github/oshi/oshi-core/6.3.0/oshi-core-6.3.0.jar",
                    "9e98cf55be371cafdb9c70c35d04ec2a8c2b42ac",
                    "https://repo1.maven.org/maven2/com/github/oshi/oshi-core/6.3.0/oshi-core-6.3.0.jar", 957945L
                )
            name.startsWith("org.ow2.asm:asm-all:") ->
                if (major >= 5) null else Replacement(
                    "org.ow2.asm:asm-all:5.0.4", "org/ow2/asm/asm-all/5.0.4/asm-all-5.0.4.jar",
                    "e6244859997b3d4237a552669279780876228909",
                    "https://repo1.maven.org/maven2/org/ow2/asm/asm-all/5.0.4/asm-all-5.0.4.jar", 241810L
                )
            else -> null
        }
    }

    /** Maven coordinate → relative path. */
    fun pathOf(name: String, classifierOverride: String? = null): String {
        val p = name.split(":")
        require(p.size >= 3) { "Invalid library name: $name" }
        var artifact = p[1]; var version = p[2]
        var ext = "jar"
        var classifier = classifierOverride ?: p.getOrNull(3)
        if (version.contains('@')) { ext = version.substringAfter('@'); version = version.substringBefore('@') }
        if (classifier?.contains('@') == true) { ext = classifier.substringAfter('@'); classifier = classifier.substringBefore('@') }
        val cls = classifier?.let { "-$it" } ?: ""
        return "${p[0].replace('.', '/')}/$artifact/$version/$artifact-$version$cls.$ext"
    }

    /** Mojang rule evaluation for "linux" (Android runs the Linux code paths). */
    fun rulesAllow(rules: List<VersionJson.Rule>?): Boolean {
        if (rules.isNullOrEmpty()) return true
        var allowed = false
        for (rule in rules) {
            if (rule.features != null) continue
            val matches = rule.os?.name?.let { it == "linux" } ?: true
            if (matches) allowed = rule.action == "allow"
        }
        return allowed
    }
}
