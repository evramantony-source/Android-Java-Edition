package dev.verdant.engine.launch

import java.io.File

/** Checks JVM arguments that optional launcher features add (LaunchRequest.extraJvmArgs). */
object ExtraJvmArgs {
    /**
     * Keeps [extra] except a `-javaagent:<jar>[=args]` whose jar isn't a readable file, and anything
     * that isn't a JVM option; each one dropped is reported through [log]. Pure, for tests.
     */
    fun checked(extra: List<String>, exists: (File) -> Boolean = { it.isFile && it.canRead() }, log: (String) -> Unit = {}): List<String> =
        extra.filter { a ->
            when {
                !a.startsWith("-") -> { log("Extra JVM argument ignored (not an option): $a"); false }
                a.startsWith("-javaagent:") -> {
                    val jar = File(a.removePrefix("-javaagent:").substringBefore('='))
                    exists(jar).also { ok -> log(if (ok) "Extra Java agent: ${jar.name}" else "Extra Java agent left out (missing jar): ${jar.absolutePath}") }
                }
                else -> true
            }
        }
}
