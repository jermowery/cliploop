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

private data class RemainingTimeParts(
    val minutes: Long,
    val seconds: Long,
)

private fun decomposeDuration(ms: Long): DurationParts {
    val totalTenths = ms.coerceAtLeast(0L) / 100L
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return DurationParts(minutes = minutes, seconds = seconds, tenths = tenths)
}

private fun decomposeRemainingSeconds(remainingMs: Long): RemainingTimeParts {
    val totalSeconds = (remainingMs.coerceAtLeast(0L) + 500L) / 1_000L
    return RemainingTimeParts(
        minutes = totalSeconds / 60L,
        seconds = totalSeconds % 60L,
    )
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

internal fun formatRemainingTime(
    resources: Resources,
    remainingMs: Long,
): String {
    if (remainingMs < 1_000L) {
        return resources.getString(R.string.eta_less_than_second)
    }
    val parts = decomposeRemainingSeconds(remainingMs)
    return when {
        parts.minutes == 0L -> resources.getString(R.string.eta_seconds, parts.seconds)
        parts.seconds == 0L -> resources.getString(R.string.eta_minutes, parts.minutes)
        else -> resources.getString(R.string.eta_minutes_seconds, parts.minutes, parts.seconds)
    }
}

internal fun formatSpokenRemainingTime(
    resources: Resources,
    remainingMs: Long,
): String {
    if (remainingMs < 1_000L) {
        return resources.getString(R.string.cd_eta_less_than_second)
    }
    val parts = decomposeRemainingSeconds(remainingMs)
    val durationText =
        when {
            parts.minutes == 0L ->
                resources.getQuantityString(
                    R.plurals.eta_spoken_seconds,
                    parts.seconds.toInt(),
                    parts.seconds.toInt(),
                )
            parts.seconds == 0L ->
                resources.getQuantityString(
                    R.plurals.duration_spoken_minutes,
                    parts.minutes.toInt(),
                    parts.minutes.toInt(),
                )
            else -> {
                val minutesText =
                    resources.getQuantityString(
                        R.plurals.duration_spoken_minutes,
                        parts.minutes.toInt(),
                        parts.minutes.toInt(),
                    )
                val secondsText =
                    resources.getQuantityString(
                        R.plurals.eta_spoken_seconds,
                        parts.seconds.toInt(),
                        parts.seconds.toInt(),
                    )
                resources.getString(
                    R.string.duration_spoken_minutes_and_seconds,
                    minutesText,
                    secondsText,
                )
            }
        }
    return resources.getString(R.string.cd_eta_remaining, durationText)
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
