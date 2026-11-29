// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversionSettingsTest {

    @Test
    fun defaultsFor_setsTailoredValuesPerFormat() {
        val gif =
            ConversionSettings.defaultsFor(OutputFormat.GIF, durationMs = 5_000L, hasAudio = true)
        assertEquals(12, gif.fps)
        assertNull(gif.maxDimensionPx)
        assertEquals(0, gif.loopCount)

        val webp =
            ConversionSettings.defaultsFor(OutputFormat.WEBP, durationMs = 5_000L, hasAudio = true)
        assertEquals(15, webp.fps)
        assertNull(webp.maxDimensionPx)

        val webmWithAudio =
            ConversionSettings.defaultsFor(OutputFormat.WEBM, durationMs = 5_000L, hasAudio = true)
        assertEquals(24, webmWithAudio.fps)
        assertNull(webmWithAudio.maxDimensionPx)
        assertTrue(webmWithAudio.includeAudio)

        val webmNoAudio =
            ConversionSettings.defaultsFor(OutputFormat.WEBM, durationMs = 5_000L, hasAudio = false)
        assertNull(webmNoAudio.maxDimensionPx)
        assertFalse(webmNoAudio.includeAudio)
    }

    @Test
    fun validated_clampsOutOfRangeValues() {
        val raw =
            ConversionSettings(
                format = OutputFormat.GIF,
                fps = 120,
                maxDimensionPx = 10,
                quality = 200,
                loopCount = -5,
                startMs = 4_950L,
                endMs = 1_000L,
            )
        val clamped = raw.validated(durationMs = 5_000L)
        assertEquals(30, clamped.fps)
        assertEquals(64, clamped.maxDimensionPx)
        assertEquals(100, clamped.quality)
        assertEquals(0, clamped.loopCount)
        assertEquals(4_950L, clamped.startMs)
        assertEquals(5_000L, clamped.endMs)
    }
}
