package dev.verdant.core.install

data class InstallProgress(
    val stage: String,
    val done: Int = 0,
    val total: Int = 0,
    val bytes: Long = 0,
) {
    val fraction: Float get() = if (total <= 0) 0f else done.toFloat() / total
}

fun interface ProgressListener { fun onProgress(p: InstallProgress) }
