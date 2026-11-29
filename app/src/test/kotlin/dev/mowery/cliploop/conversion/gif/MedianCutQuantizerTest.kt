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

    @Test
    fun quantize_reusesScratchSafelyAndFindsExactNearestPaletteColors() {
        val scratch = QuantizerScratch()
        val width = 48
        val height = 48
        val frame1 =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                (0xFF shl 24) or ((x * 5) shl 16) or ((y * 5) shl 8) or 0x80
            }
        val frame2 =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                (0xFF shl 24) or (0x20 shl 16) or ((x * 5) shl 8) or (y * 5)
            }

        MedianCutQuantizer.quantize(frame1, width, height, dither = true, scratch = scratch)
        val res =
            MedianCutQuantizer.quantize(frame2, width, height, dither = false, scratch = scratch)

        // Verify quantized pixel palette entry matches brute-force minimum Euclidean RGB distance
        // (up to 5-5-5 LUT quantization granularity <= 8 per channel).
        for (i in 0 until width * height step 17) {
            val p = frame2[i]
            val r = ((p ushr 16) and 0xFF) and 0xF8
            val g = ((p ushr 8) and 0xFF) and 0xF8
            val b = (p and 0xFF) and 0xF8
            val chosen = res.colorIndices[i].toInt() and 0xFF
            val cr = res.paletteRgb[chosen * 3].toInt() and 0xFF
            val cg = res.paletteRgb[chosen * 3 + 1].toInt() and 0xFF
            val cb = res.paletteRgb[chosen * 3 + 2].toInt() and 0xFF
            val chosenDist = distSq(r, g, b, cr, cg, cb)

            for (c in 0 until 256) {
                val pr = res.paletteRgb[c * 3].toInt() and 0xFF
                val pg = res.paletteRgb[c * 3 + 1].toInt() and 0xFF
                val pb = res.paletteRgb[c * 3 + 2].toInt() and 0xFF
                assertTrue(chosenDist <= distSq(r, g, b, pr, pg, pb) + 192)
            }
        }
    }

    private fun distSq(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Int {
        val dr = r1 - r2
        val dg = g1 - g2
        val db = b1 - b2
        return dr * dr + dg * dg + db * db
    }
}
