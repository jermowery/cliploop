// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

/**
 * Output decision produced by [FrameSamplingPlanner] for a sequentially decoded frame.
 *
 * @property repeatPreviousCount Number of sample timestamps covered by holding the previously
 *   rendered frame before rendering the current frame.
 * @property shouldRenderCurrent Whether the current decoded buffer should be rendered to an output
 *   bitmap.
 * @property emitCurrentCount Number of sample timestamps satisfied directly by the current rendered
 *   frame.
 */
data class FrameDecision(
    val repeatPreviousCount: Int,
    val shouldRenderCurrent: Boolean,
    val emitCurrentCount: Int,
)

/**
 * Maps monotonically ordered decoded presentation timestamps (`ptsUs`) onto requested sample
 * timestamps, allowing pre-roll and intermediate frames to be skipped without GPU readback while
 * holding frames cleanly across VFR gaps or EOS tails.
 */
class FrameSamplingPlanner(private val timestampsUs: List<Long>) {
    init {
        require(timestampsUs.isNotEmpty()) { "At least one timestamp is required" }
    }

    val totalFrames: Int = timestampsUs.size

    var emittedCount: Int = 0
        private set

    val isComplete: Boolean
        get() = emittedCount >= totalFrames

    val firstTimestampUs: Long
        get() = timestampsUs.first()

    val lastTimestampUs: Long
        get() = timestampsUs.last()

    private var hasRenderedFrame = false

    fun onDecodedFrame(ptsUs: Long): FrameDecision =
        when {
            isComplete || ptsUs < timestampsUs[emittedCount] ->
                FrameDecision(
                    repeatPreviousCount = 0,
                    shouldRenderCurrent = false,
                    emitCurrentCount = 0,
                )
            hasRenderedFrame -> {
                var repeatPrevious = 0
                while (emittedCount + 1 < totalFrames && timestampsUs[emittedCount + 1] <= ptsUs) {
                    repeatPrevious++
                    emittedCount++
                }
                emittedCount++
                FrameDecision(
                    repeatPreviousCount = repeatPrevious,
                    shouldRenderCurrent = true,
                    emitCurrentCount = 1,
                )
            }
            else -> {
                var emitCurrent = 0
                while (emittedCount < totalFrames && timestampsUs[emittedCount] <= ptsUs) {
                    emitCurrent++
                    emittedCount++
                }
                hasRenderedFrame = true
                FrameDecision(
                    repeatPreviousCount = 0,
                    shouldRenderCurrent = true,
                    emitCurrentCount = emitCurrent,
                )
            }
        }

    fun onEndOfStream(): Int {
        val remaining = if (!hasRenderedFrame || isComplete) 0 else totalFrames - emittedCount
        if (remaining > 0) {
            emittedCount = totalFrames
        }
        return remaining
    }
}
