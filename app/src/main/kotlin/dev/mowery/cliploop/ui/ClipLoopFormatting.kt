// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.core.net.toUri
import dev.mowery.cliploop.R

private data class DurationParts(
    val minutes: Long,
    val seconds: Long,
    val tenths: Long,
)

private fun decomposeDuration(ms: Long): DurationParts {
    val totalTenths = ms.coerceAtLeast(0L) / 100L
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return DurationParts(minutes = minutes, seconds = seconds, tenths = tenths)
}

internal fun formatDuration(
    resources: Resources,
    ms: Long,
): String {
    val parts = decomposeDuration(ms)
    return resources.getString(R.string.duration_short, parts.minutes, parts.seconds, parts.tenths)
}

internal fun formatSpokenDuration(
    resources: Resources,
    ms: Long,
): String {
    val parts = decomposeDuration(ms)
    val secondsText =
        resources.getString(R.string.duration_spoken_seconds, parts.seconds, parts.tenths)
    return if (parts.minutes > 0L) {
        val minutesText =
            resources.getQuantityString(
                R.plurals.duration_spoken_minutes,
                parts.minutes.toInt(),
                parts.minutes.toInt(),
            )
        resources.getString(
            R.string.duration_spoken_minutes_and_seconds,
            minutesText,
            secondsText,
        )
    } else {
        secondsText
    }
}

internal fun formatBytes(
    resources: Resources,
    bytes: Long,
): String {
    return when {
        bytes < 1024L -> resources.getString(R.string.size_bytes, bytes)
        bytes < 1024L * 1024L -> resources.getString(R.string.size_kilobytes, bytes / 1024.0)
        else -> resources.getString(R.string.size_megabytes, bytes / (1024.0 * 1024.0))
    }
}

internal fun openExternalUrl(
    context: Context,
    url: String,
) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }
}
