package dev.verdant.core.install.loader

import java.io.File

/**
 * A Java program to run outside the game, such as a Forge installer processor. [javaMajor] is
 * the lowest Java version to try. If the program fails, the runner retries it on newer
 * runtimes, as upstream does.
 */
data class JavaJob(
    val args: List<String>,
    val javaMajor: Int,
    val workDir: File,
    /** Shown in the notification while it runs. */
    val title: String,
)

data class JavaResult(val exitCode: Int, val runtime: String, val logTail: List<String>) {
    val ok get() = exitCode == 0
}

/** Runs [JavaJob]s in a separate process (the engine's `:jvm` process). */
interface JavaRunner {
    suspend fun run(job: JavaJob, onLog: (String) -> Unit = {}): JavaResult
}
