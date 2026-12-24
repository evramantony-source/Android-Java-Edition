package dev.verdant.core.launch

import java.io.File

/** One log shown on the crash screen: its file name and its last lines. */
data class LogPart(val name: String, val lines: List<String>)

/**
 * What the crash screen shows and what [CrashSignatures] reads. [error] is the exception that ended
 * the game, taken from the crash report or from the game's own output.
 */
data class CrashEvidence(val text: String, val error: List<String>, val parts: List<LogPart>)

/**
 * Collects the logs of the launch that just failed. The game's output (standard output and standard
 * error, `logs/launcher_latest.log`) counts as much as `logs/latest.log`: a loader that fails before
 * the game starts prints its exception only there.
 */
object CrashLogs {
    /** Logs of one launch end within this time of each other; older ones are from an earlier launch. */
    private const val SAME_LAUNCH_MS = 2 * 60_000L
    private const val MAX_BYTES = 256 * 1024
    private const val TAIL_LINES = 120

    fun collect(gameDir: File, read: (File, Int) -> String): CrashEvidence {
        val launcher = File(gameDir, "logs/launcher_latest.log").takeIf { it.isFile && it.length() > 0 }
        val latest = File(gameDir, "logs/latest.log").takeIf { it.isFile && it.length() > 0 }
        val report = File(gameDir, "crash-reports").listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
        val end = listOfNotNull(launcher, latest).maxOfOrNull { it.lastModified() }
        fun thisLaunch(f: File) = end == null || f.lastModified() >= end - SAME_LAUNCH_MS
        val used = listOfNotNull(report, launcher, latest).filter(::thisLaunch)
        val texts = used.associateWith { f -> runCatching { read(f, MAX_BYTES) }.getOrDefault("") }.filterValues { it.isNotBlank() }
        val error = texts.values.firstNotNullOfOrNull { t -> exception(t).ifEmpty { null } }.orEmpty()
        // The game's output holds everything latest.log has and more, so it comes first.
        val parts = listOfNotNull(launcher, latest, report).mapNotNull { f -> texts[f]?.let { LogPart(f.name, it.trimEnd().lines().takeLast(TAIL_LINES)) } }
        return CrashEvidence(texts.values.joinToString("\n"), error, parts)
    }

    private val HEAD = Regex("""^(?:Exception in thread "[^"]*" |Caused by: )?(?:[a-z][\w$]*\.)+[A-Z][\w$]*(?:Exception|Error|Throwable)\b.*""")
    private val FRAME = Regex("""^\s+(?:at |\.\.\. \d+ more|Suppressed: ).*""")

    /**
     * The last stack trace in [text], root cause first: the final "Caused by" with its first frames,
     * then the exception it was wrapped in. Empty when there is none.
     */
    fun exception(text: String): List<String> {
        val lines = text.lines()
        val last = lines.indices.lastOrNull { i -> HEAD.matches(lines[i]) && i + 1 < lines.size && FRAME.matches(lines[i + 1]) } ?: return emptyList()
        val cause = listOf(lines[last]) + lines.drop(last + 1).takeWhile { FRAME.matches(it) }.take(8)
        if (!lines[last].startsWith("Caused by: ")) return cause
        // Walk back over the frames to the exception this one caused.
        var i = last - 1
        while (i >= 0 && (FRAME.matches(lines[i]) || lines[i].startsWith("Caused by: "))) i--
        val outer = lines.getOrNull(i)?.takeIf { HEAD.matches(it) }
        return listOf(cause.first().removePrefix("Caused by: ")) + cause.drop(1) + listOfNotNull(outer?.let { "Reported as: $it" })
    }
}
