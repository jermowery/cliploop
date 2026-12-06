// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Pure geometry, sampling, and bitrate calculations for video conversions. */
object GeometryUtils {

    private const val MAX_TIMESTAMP_MS = Long.MAX_VALUE / 1_000L
    private const val MAX_SAMPLE_FRAMES = 1_000_000L

    /** Returns `(width, height)` after applying [rotationDegrees] (90/270 swaps axes). */
    fun effectiveDimensions(
        width: Int,
        height: Int,
        rotationDegrees: Int,
    ): Pair<Int, Int> {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            height to width
        } else {
            width to height
        }
    }

    /**
     * Computes scaled output dimensions that preserve aspect ratio, never upscale, and align both
     * axes to multiples of [alignment] (minimum [alignment]).
     */
    fun computeScaledDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        rotationDegrees: Int,
        maxDimensionPx: Int?,
        alignment: Int = 2,
    ): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive: ${sourceWidth}x$sourceHeight"
        }
        require(alignment >= 1) { "Alignment must be >= 1: $alignment" }

        val (orientedW, orientedH) = effectiveDimensions(sourceWidth, sourceHeight, rotationDegrees)
        val longestSide = max(orientedW, orientedH)

        val scale =
            if (maxDimensionPx != null && maxDimensionPx > 0 && longestSide > maxDimensionPx) {
                maxDimensionPx.toDouble() / longestSide.toDouble()
            } else {
                1.0
            }

        val rawW = (orientedW * scale).roundToInt()
        val rawH = (orientedH * scale).roundToInt()

        return alignDown(rawW, alignment) to alignDown(rawH, alignment)
    }

    private fun alignDown(
        value: Int,
        alignment: Int,
    ): Int {
        val aligned = (value / alignment) * alignment
        return max(alignment, aligned)
    }

    /** Generates monotonic sample timestamps in microseconds across `[startMs, endMs]` at [fps]. */
    fun computeSampleTimestampsUs(
        startMs: Long,
        endMs: Long,
        fps: Int,
    ): List<Long> {
        require(fps > 0) { "fps must be positive: $fps" }
        val safeStartMs = startMs.coerceAtLeast(0L)
        val safeEndMs = endMs.coerceAtLeast(safeStartMs)
        require(safeEndMs <= MAX_TIMESTAMP_MS) { "Timestamp exceeds safe range: $safeEndMs ms" }
        val durationMs = safeEndMs - safeStartMs
        if (durationMs <= 0L) {
            return listOf(safeStartMs * 1_000L)
        }

        val stepUs = 1_000_000.0 / fps.toDouble()
        val rawFrameCount =
            ((durationMs.toDouble() * fps.toDouble()) / 1000.0).roundToLong().coerceAtLeast(1L)
        require(rawFrameCount <= MAX_SAMPLE_FRAMES) {
            "Sample frame count exceeds limit ($MAX_SAMPLE_FRAMES): $rawFrameCount"
        }
        val frameCount = rawFrameCount.toInt()
        val startUs = safeStartMs * 1_000L
        val endUs = safeEndMs * 1_000L

        return List(frameCount) { index ->
            (startUs + (index * stepUs).roundToLong()).coerceAtMost(endUs)
        }
    }

    /**
     * Distributes [durationMs] across [frameCount] GIF frames in 10 ms centisecond units (minimum
     * 20 ms per frame so players do not clamp delays to 100 ms) so total playback duration matches
     * the original clip without cumulative rounding drift.
     */
    fun computeGifFrameDelaysMs(
        durationMs: Long,
        frameCount: Int,
    ): IntArray {
        require(frameCount > 0) { "frameCount must be positive: $frameCount" }
        val safeDurationMs = durationMs.coerceAtLeast(20L)
        var emittedCs = 0
        return IntArray(frameCount) { index ->
            val targetEndCs =
                (((index + 1).toDouble() * safeDurationMs) / (frameCount.toDouble() * 10.0))
                    .roundToInt()
            val delayCs = (targetEndCs - emittedCs).coerceAtLeast(2)
            emittedCs += delayCs
            delayCs * 10
        }
    }

    /**
     * Returns the single-frame WebP display duration in milliseconds for [fps] (clamped >= 16 ms).
     */
    fun computeWebpFrameDurationMs(fps: Int): Int {
        require(fps > 0) { "fps must be positive: $fps" }
        return (1000.0 / fps.toDouble()).roundToInt().coerceAtLeast(16)
    }

    /**
     * Estimates target WebM video bitrate in bits per second based on resolution, [fps], and
     * [quality] (1..100).
     */
    fun estimateWebmBitrateBps(
        width: Int,
        height: Int,
        fps: Int,
        quality: Int,
    ): Int {
        val pixelsPerSec = width.toDouble() * height.toDouble() * fps.coerceAtLeast(1).toDouble()
        // Baseline ~0.07 bpp at quality=50, scaling from ~0.03 bpp (quality=1) to ~0.16 bpp
        // (quality=100).
        val q = quality.coerceIn(1, 100) / 100.0
        val bitsPerPixel = 0.03 + (0.13 * q * q + 0.04 * q)
        val rawBitrate = (pixelsPerSec * bitsPerPixel).roundToInt()
        return rawBitrate.coerceIn(250_000, 8_000_000)
    }
}
