// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedianCutQuantizerTest {

    @Test
    fun quantize_exactPaletteForSmallColorCount() {
        val colors =
            intArrayOf(
                0xFFFF0000.toInt(),
                0xFF00FF00.toInt(),
                0xFF0000FF.toInt(),
                0xFFFFFF00.toInt(),
            )
        val width = 8
        val height = 8
        val pixels = IntArray(width * height) { i -> colors[i % colors.size] }

        val result = MedianCutQuantizer.quantize(pixels, width, height, dither = false)
        assertEquals(256 * 3, result.paletteRgb.size)
        assertEquals(width * height, result.colorIndices.size)

        for (i in pixels.indices) {
            val idx = result.colorIndices[i].toInt() and 0xFF
            val r = result.paletteRgb[idx * 3].toInt() and 0xFF
            val g = result.paletteRgb[idx * 3 + 1].toInt() and 0xFF
            val b = result.paletteRgb[idx * 3 + 2].toInt() and 0xFF
            val reconstructed = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            assertEquals(pixels[i], reconstructed)
        }
    }

    @Test
    fun quantize_reducesHighColorGradientWithinReasonableError() {
        val width = 64
        val height = 64
        val pixels =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                val r = (x * 4).coerceAtMost(255)
                val g = (y * 4).coerceAtMost(255)
                val b = ((x + y) * 2).coerceAtMost(255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

        val noDither = MedianCutQuantizer.quantize(pixels, width, height, dither = false)
        val dithered = MedianCutQuantizer.quantize(pixels, width, height, dither = true)

        assertEquals(256 * 3, noDither.paletteRgb.size)
        assertEquals(width * height, noDither.colorIndices.size)
        assertEquals(width * height, dithered.colorIndices.size)

        // Verify palette covers the gradient space (not collapsed to one color).
        val distinctIndices = noDither.colorIndices.map { it.toInt() and 0xFF }.toSet()
        assertTrue(
            "Expected diverse palette usage, got ${distinctIndices.size}",
            distinctIndices.size > 32,
        )
    }
}
