// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import android.net.Uri
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.model.WebmCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OutputSizeEstimatorTest {

    private fun sampleMetadata(
        durationMs: Long = 4_000L,
        width: Int = 1280,
        height: Int = 720,
        rotationDegrees: Int = 0,
        hasAudio: Boolean = true,
    ) =
        VideoMetadata(
            uri = Uri.parse("content://media/video/1"),
            displayName = "sample.mp4",
            durationMs = durationMs,
            width = width,
            height = height,
            rotationDegrees = rotationDegrees,
            frameRate = 30f,
            hasAudio = hasAudio,
            fileSizeBytes = 2_000_000L,
        )

    @Test
    fun gifEstimate_scalesWithResolutionFpsTrimAndDither() {
        val meta = sampleMetadata()
        val base = ConversionSettings.defaultsFor(OutputFormat.GIF, meta.durationMs, meta.hasAudio)

        val estOriginal = OutputSizeEstimator.estimate(meta, base.copy(maxDimensionPx = null))
        val est480 = OutputSizeEstimator.estimate(meta, base)
        val est360 = OutputSizeEstimator.estimate(meta, base.copy(maxDimensionPx = 360))
        assertTrue(estOriginal.estimatedBytes > est480.estimatedBytes)
        assertTrue(est480.estimatedBytes > est360.estimatedBytes)

        val estHighFps = OutputSizeEstimator.estimate(meta, base.copy(fps = 24))
        val estLowFps = OutputSizeEstimator.estimate(meta, base.copy(fps = 6))
        assertTrue(estHighFps.estimatedBytes > estLowFps.estimatedBytes)

        val estTrimmed =
            OutputSizeEstimator.estimate(meta, base.copy(startMs = 1_000L, endMs = 2_000L))
        assertTrue(est480.estimatedBytes > estTrimmed.estimatedBytes)

        val estNoDither = OutputSizeEstimator.estimate(meta, base.copy(dither = false))
        assertTrue(est480.estimatedBytes > estNoDither.estimatedBytes)
    }

    @Test
    fun webpEstimate_scalesWithQualityAndLosslessMode() {
        val meta = sampleMetadata()
        val base = ConversionSettings.defaultsFor(OutputFormat.WEBP, meta.durationMs, meta.hasAudio)

        val estLowQ = OutputSizeEstimator.estimate(meta, base.copy(quality = 30))
        val estHighQ = OutputSizeEstimator.estimate(meta, base.copy(quality = 95))
        val estLossless = OutputSizeEstimator.estimate(meta, base.copy(losslessWebp = true))

        assertTrue(estHighQ.estimatedBytes > estLowQ.estimatedBytes)
        assertTrue(estLossless.estimatedBytes > estHighQ.estimatedBytes)
    }

    @Test
    fun webmEstimate_reflectsCodecQualityAndAudio() {
        val meta = sampleMetadata(hasAudio = true)
        val base = ConversionSettings.defaultsFor(OutputFormat.WEBM, meta.durationMs, meta.hasAudio)

        val estVp8Audio =
            OutputSizeEstimator.estimate(
                meta,
                base.copy(webmCodec = WebmCodec.VP8, includeAudio = true),
            )
        val estVp9Audio =
            OutputSizeEstimator.estimate(
                meta,
                base.copy(webmCodec = WebmCodec.VP9, includeAudio = true),
            )
        val estVp8NoAudio =
            OutputSizeEstimator.estimate(
                meta,
                base.copy(webmCodec = WebmCodec.VP8, includeAudio = false),
            )
        val estHighQ =
            OutputSizeEstimator.estimate(
                meta,
                base.copy(webmCodec = WebmCodec.VP8, quality = 95),
            )
        val estLowQ =
            OutputSizeEstimator.estimate(
                meta,
                base.copy(webmCodec = WebmCodec.VP8, quality = 25),
            )

        assertTrue(estVp8Audio.estimatedBytes > estVp9Audio.estimatedBytes)
        assertTrue(estVp8Audio.estimatedBytes > estVp8NoAudio.estimatedBytes)
        assertTrue(estHighQ.estimatedBytes > estLowQ.estimatedBytes)
    }

    @Test
    fun estimate_handlesZeroDurationAndRespectsMinimumBytes() {
        val meta = sampleMetadata(durationMs = 0L, width = 640, height = 360, rotationDegrees = 90)
        val settings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, durationMs = 0L, hasAudio = false)
                .copy(maxDimensionPx = null)

        val est = OutputSizeEstimator.estimate(meta, settings)
        assertEquals(360, est.width)
        assertEquals(640, est.height)
        assertEquals(1, est.frameCount)
        assertTrue(est.estimatedBytes >= 1_024L)
    }

    @Test
    fun defaultSettings_doNotTriggerPlaybackPerformanceWarning() {
        val meta = sampleMetadata(width = 1920, height = 1080, hasAudio = true)

        val gifEstimate =
            OutputSizeEstimator.estimate(
                meta,
                ConversionSettings.defaultsFor(OutputFormat.GIF, meta.durationMs, meta.hasAudio),
            )
        val webpEstimate =
            OutputSizeEstimator.estimate(
                meta,
                ConversionSettings.defaultsFor(OutputFormat.WEBP, meta.durationMs, meta.hasAudio),
            )
        val webmEstimate =
            OutputSizeEstimator.estimate(
                meta,
                ConversionSettings.defaultsFor(OutputFormat.WEBM, meta.durationMs, meta.hasAudio),
            )

        assertFalse(gifEstimate.hasPlaybackPerformanceWarning)
        assertFalse(webpEstimate.hasPlaybackPerformanceWarning)
        assertFalse(webmEstimate.hasPlaybackPerformanceWarning)
    }

    @Test
    fun gifHighResolutionOrHighFps_triggersPlaybackPerformanceWarning() {
        val meta = sampleMetadata(width = 1920, height = 1080)
        val defaults = ConversionSettings.defaultsFor(OutputFormat.GIF, meta.durationMs, false)

        val highRes = OutputSizeEstimator.estimate(meta, defaults.copy(maxDimensionPx = 720))
        val highFps = OutputSizeEstimator.estimate(meta, defaults.copy(fps = 24))

        assertTrue(highRes.hasPlaybackPerformanceWarning)
        assertTrue(highFps.hasPlaybackPerformanceWarning)
    }

    @Test
    fun gifOriginalOnSmallSource_doesNotTriggerPlaybackPerformanceWarning() {
        val smallMeta = sampleMetadata(width = 320, height = 240)
        val originalSmallGif =
            ConversionSettings.defaultsFor(OutputFormat.GIF, smallMeta.durationMs, false)
                .copy(maxDimensionPx = null, fps = 12)

        val estimate = OutputSizeEstimator.estimate(smallMeta, originalSmallGif)

        assertFalse(estimate.hasPlaybackPerformanceWarning)
    }

    @Test
    fun webpLosslessHighQualityOrHighRes_triggersPlaybackPerformanceWarning() {
        val meta = sampleMetadata(width = 1920, height = 1080)
        val defaults = ConversionSettings.defaultsFor(OutputFormat.WEBP, meta.durationMs, false)

        val lossless = OutputSizeEstimator.estimate(meta, defaults.copy(losslessWebp = true))
        val highQuality = OutputSizeEstimator.estimate(meta, defaults.copy(quality = 90))
        val highRes = OutputSizeEstimator.estimate(meta, defaults.copy(maxDimensionPx = 1080))

        assertTrue(lossless.hasPlaybackPerformanceWarning)
        assertTrue(highQuality.hasPlaybackPerformanceWarning)
        assertTrue(highRes.hasPlaybackPerformanceWarning)
    }

    @Test
    fun webmHighFpsOrHighQuality_triggersPlaybackPerformanceWarning() {
        val meta = sampleMetadata(width = 1920, height = 1080, hasAudio = true)
        val defaults = ConversionSettings.defaultsFor(OutputFormat.WEBM, meta.durationMs, true)

        val highFps = OutputSizeEstimator.estimate(meta, defaults.copy(fps = 60))
        val highQuality = OutputSizeEstimator.estimate(meta, defaults.copy(quality = 90))

        assertTrue(highFps.hasPlaybackPerformanceWarning)
        assertTrue(highQuality.hasPlaybackPerformanceWarning)
    }
}
