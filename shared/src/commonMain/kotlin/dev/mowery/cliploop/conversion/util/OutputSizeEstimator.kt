// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoDescriptor
import dev.mowery.cliploop.model.WebmCodec
import kotlin.math.roundToLong

/**
 * Approximate output dimensions, frame count, duration, file size, and performance advisory before
 * encoding.
 */
data class OutputEstimate(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val durationMs: Long,
    val estimatedBytes: Long,
    val hasPlaybackPerformanceWarning: Boolean = false,
)

/**
 * Computes approximate output file sizes across GIF, Animated WebP, and WebM based on selected
 * [ConversionSettings] and source [VideoDescriptor].
 */
object OutputSizeEstimator {

    private const val MIN_ESTIMATED_BYTES = 1_024L
    private const val GIF_WARN_MAX_DIMENSION = 480
    private const val GIF_WARN_MAX_FPS = 15
    private const val WEBP_WARN_MAX_DIMENSION = 720
    private const val WEBP_WARN_MAX_FPS = 20
    private const val WEBM_WARN_MAX_DIMENSION = 1080
    private const val WEBM_WARN_MAX_FPS = 30
    private const val HIGH_QUALITY_WARN_THRESHOLD = 90

    fun estimate(
        metadata: VideoDescriptor,
        settings: ConversionSettings,
    ): OutputEstimate {
        val valid = settings.validated(metadata.durationMs)
        val (outW, outH) =
            GeometryUtils.computeScaledDimensions(
                sourceWidth = metadata.width,
                sourceHeight = metadata.height,
                rotationDegrees = metadata.rotationDegrees,
                maxDimensionPx = valid.maxDimensionPx,
                alignment = 2,
            )
        val timestamps =
            GeometryUtils.computeSampleTimestampsUs(
                startMs = valid.startMs,
                endMs = valid.endMs,
                fps = valid.fps,
            )
        val frameCount = timestamps.size
        val durationMs = (valid.endMs - valid.startMs).coerceAtLeast(100L)
        val estimatedBytes =
            estimateBytesForFormat(
                    metadata = metadata,
                    settings = valid,
                    dimensions = outW to outH,
                    frameCount = frameCount,
                    durationMs = durationMs,
                )
                .coerceAtLeast(MIN_ESTIMATED_BYTES)

        return OutputEstimate(
            width = outW,
            height = outH,
            frameCount = frameCount,
            durationMs = durationMs,
            estimatedBytes = estimatedBytes,
            hasPlaybackPerformanceWarning = hasPlaybackPerformanceWarning(valid, outW, outH),
        )
    }

    private fun hasPlaybackPerformanceWarning(
        settings: ConversionSettings,
        width: Int,
        height: Int,
    ): Boolean {
        val maxDim = maxOf(width, height)
        return when (settings.format) {
            OutputFormat.GIF -> maxDim > GIF_WARN_MAX_DIMENSION || settings.fps > GIF_WARN_MAX_FPS

            OutputFormat.WEBP -> {
                val highResOrFps =
                    maxDim > WEBP_WARN_MAX_DIMENSION || settings.fps > WEBP_WARN_MAX_FPS
                val highQuality =
                    settings.losslessWebp || settings.quality >= HIGH_QUALITY_WARN_THRESHOLD
                highResOrFps || highQuality
            }

            OutputFormat.WEBM ->
                maxDim > WEBM_WARN_MAX_DIMENSION ||
                    settings.fps > WEBM_WARN_MAX_FPS ||
                    settings.quality >= HIGH_QUALITY_WARN_THRESHOLD
        }
    }

    private fun estimateBytesForFormat(
        metadata: VideoDescriptor,
        settings: ConversionSettings,
        dimensions: Pair<Int, Int>,
        frameCount: Int,
        durationMs: Long,
    ): Long {
        val (width, height) = dimensions
        val pixelsPerFrame = width.toDouble() * height.toDouble()
        return when (settings.format) {
            OutputFormat.GIF -> {
                val bytesPerPixel = if (settings.dither) 0.24 else 0.16
                64L + (frameCount * (pixelsPerFrame * bytesPerPixel + 800.0)).roundToLong()
            }

            OutputFormat.WEBP -> {
                val bytesPerPixel =
                    if (settings.losslessWebp) {
                        0.42
                    } else {
                        val q = settings.quality.coerceIn(1, 100) / 100.0
                        0.015 + 0.095 * q * q
                    }
                64L + (frameCount * (pixelsPerFrame * bytesPerPixel + 32.0)).roundToLong()
            }

            OutputFormat.WEBM -> {
                val videoBps =
                    GeometryUtils.estimateWebmBitrateBps(
                            width,
                            height,
                            settings.fps,
                            settings.quality,
                        )
                        .toDouble()
                val codecFactor = if (settings.webmCodec == WebmCodec.VP9) 0.80 else 0.90
                val audioBps = if (settings.includeAudio && metadata.hasAudio) 64_000.0 else 0.0
                val durationSec = durationMs / 1000.0
                4_096L +
                    (((videoBps * codecFactor + audioBps) / 8.0) * durationSec * 1.02).roundToLong()
            }
        }
    }
}
