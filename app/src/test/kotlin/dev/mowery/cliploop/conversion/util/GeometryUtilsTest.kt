// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryUtilsTest {

    @Test
    fun effectiveDimensions_swapsFor90And270Rotation() {
        assertEquals(1920 to 1080, GeometryUtils.effectiveDimensions(1920, 1080, 0))
        assertEquals(1080 to 1920, GeometryUtils.effectiveDimensions(1920, 1080, 90))
        assertEquals(1920 to 1080, GeometryUtils.effectiveDimensions(1920, 1080, 180))
        assertEquals(1080 to 1920, GeometryUtils.effectiveDimensions(1920, 1080, 270))
    }

    @Test
    fun computeScaledDimensions_preservesAspectRatioAndNeverUpscales() {
        assertEquals(
            640 to 480,
            GeometryUtils.computeScaledDimensions(
                640,
                480,
                0,
                maxDimensionPx = 1080,
                alignment = 2,
            ),
        )
        assertEquals(
            480 to 270,
            GeometryUtils.computeScaledDimensions(
                1920,
                1080,
                0,
                maxDimensionPx = 480,
                alignment = 2,
            ),
        )
        assertEquals(
            270 to 480,
            GeometryUtils.computeScaledDimensions(
                1920,
                1080,
                90,
                maxDimensionPx = 480,
                alignment = 2,
            ),
        )
    }

    @Test
    fun computeScaledDimensions_alignsOddDimensionsToEven() {
        val (w, h) =
            GeometryUtils.computeScaledDimensions(
                1001,
                501,
                0,
                maxDimensionPx = null,
                alignment = 2,
            )
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
        assertEquals(1000 to 500, w to h)
    }

    @Test
    fun computeSampleTimestampsUs_spansTrimWindowMonotonically() {
        val stamps =
            GeometryUtils.computeSampleTimestampsUs(startMs = 1_000L, endMs = 3_000L, fps = 10)
        assertEquals(20, stamps.size)
        assertEquals(1_000_000L, stamps.first())
        assertTrue(stamps.last() <= 3_000_000L)
        for (i in 1 until stamps.size) {
            assertTrue(stamps[i] > stamps[i - 1])
        }
    }

    @Test
    fun computeSampleTimestampsUs_returnsSingleFrameWhenDurationZero() {
        val stamps = GeometryUtils.computeSampleTimestampsUs(startMs = 500L, endMs = 500L, fps = 12)
        assertEquals(listOf(500_000L), stamps)
    }

    @Test
    fun estimateWebmBitrateBps_clampsAndScalesWithQuality() {
        val low = GeometryUtils.estimateWebmBitrateBps(320, 240, 15, quality = 10)
        val high = GeometryUtils.estimateWebmBitrateBps(1920, 1080, 60, quality = 100)
        assertTrue(low >= 250_000)
        assertTrue(high <= 8_000_000)
        assertTrue(high > low)
    }

    @Test
    fun computeGifFrameDelaysMs_preservesTotalClipDurationAcrossFpsRates() {
        val durationMs = 5_000L
        for (fps in listOf(12, 15, 24, 30)) {
            val frameCount = GeometryUtils.computeSampleTimestampsUs(0L, durationMs, fps).size
            val delays = GeometryUtils.computeGifFrameDelaysMs(durationMs, frameCount)
            assertEquals(frameCount, delays.size)
            assertTrue(delays.all { it >= 20 && it % 10 == 0 })
            assertTrue(
                "Total delay ${delays.sum()} ms drifted from $durationMs ms at $fps fps",
                abs(delays.sum() - durationMs) <= 10L,
            )
        }
    }
}
