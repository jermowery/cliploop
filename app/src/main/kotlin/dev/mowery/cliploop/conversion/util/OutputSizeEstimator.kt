// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.model.WebmCodec
import kotlin.math.roundToLong

/** Approximate output dimensions, frame count, duration, and file size before encoding. */
data class OutputEstimate(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val durationMs: Long,
    val estimatedBytes: Long,
)

/**
 * Computes approximate output file sizes across GIF, Animated WebP, and WebM based on selected
 * [ConversionSettings] and source [VideoMetadata].
 */
object OutputSizeEstimator {

    private const val MIN_ESTIMATED_BYTES = 1_024L

    fun estimate(
        metadata: VideoMetadata,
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
                    width = outW,
                    height = outH,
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
        )
    }

    private fun estimateBytesForFormat(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        width: Int,
        height: Int,
        frameCount: Int,
        durationMs: Long,
    ): Long {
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
