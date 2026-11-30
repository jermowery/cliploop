// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import kotlin.math.roundToLong

/**
 * Estimates remaining conversion duration in milliseconds from live frame progress. Anchors on the
 * first completed frame so initial setup time does not skew the steady-state per-frame estimate.
 */
internal class ConversionEtaEstimator {

    private var anchorFrame: Int = -1
    private var anchorElapsedRealtimeMs: Long = -1L

    fun update(
        currentFrame: Int,
        totalFrames: Int,
        elapsedRealtimeMs: Long,
    ): Long? {
        val inProgress = totalFrames > 0 && currentFrame > 0 && currentFrame < totalFrames
        return when {
            !inProgress -> null
            anchorFrame < 0 -> {
                anchorFrame = currentFrame
                anchorElapsedRealtimeMs = elapsedRealtimeMs
                null
            }
            else -> computeRemainingMs(currentFrame, totalFrames, elapsedRealtimeMs)
        }
    }

    private fun computeRemainingMs(
        currentFrame: Int,
        totalFrames: Int,
        elapsedRealtimeMs: Long,
    ): Long? {
        val framesDone = currentFrame - anchorFrame
        val elapsedMs = elapsedRealtimeMs - anchorElapsedRealtimeMs
        val readyAfterMultiFrame = framesDone >= 2 && elapsedMs > 0L
        val readyAfterSlowFrame = framesDone >= 1 && elapsedMs >= MIN_SINGLE_FRAME_ELAPSED_MS
        return if (readyAfterMultiFrame || readyAfterSlowFrame) {
            val msPerFrame = elapsedMs.toDouble() / framesDone.toDouble()
            val remainingFrames = totalFrames - currentFrame
            (msPerFrame * remainingFrames).roundToLong().coerceAtLeast(0L)
        } else {
            null
        }
    }

    private companion object {
        private const val MIN_SINGLE_FRAME_ELAPSED_MS = 500L
    }
}
