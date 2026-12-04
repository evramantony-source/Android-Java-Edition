package dev.verdant.ui.components

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.verdant.ui.R

/** "12 h 5 min", "8 min", or "Never played". */
@Composable
fun playTime(ms: Long): String {
    val min = ms / 60_000
    return when {
        ms <= 0 -> stringResource(R.string.never_played)
        min < 1 -> stringResource(R.string.under_a_minute)
        min < 60 -> stringResource(R.string.minutes, min)
        else -> stringResource(R.string.hours_minutes, min / 60, min % 60)
    }
}

/** Localised "2 days ago" from the system. */
fun relativeTime(time: Long): String =
    if (time <= 0) "" else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** "1.2M", "34K": short counts for downloads and followers. */
fun compactNumber(n: Long): String =
    android.icu.text.CompactDecimalFormat.getInstance(java.util.Locale.getDefault(), android.icu.text.CompactDecimalFormat.CompactStyle.SHORT).format(n)
