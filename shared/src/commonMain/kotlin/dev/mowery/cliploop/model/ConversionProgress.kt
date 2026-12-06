// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

/** Live progress reported during conversion. */
data class ConversionProgress(
    val currentFrame: Int,
    val totalFrames: Int,
    val statusText: String,
    val estimatedRemainingMs: Long? = null,
) {
    /** Normalized completion fraction in `0f..1f`. */
    val fraction: Float
        get() =
            if (totalFrames <= 0) 0f
            else (currentFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
}
