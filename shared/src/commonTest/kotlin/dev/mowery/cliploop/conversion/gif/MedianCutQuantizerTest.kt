// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MedianCutQuantizerTest {

    private fun gradientPixels(
        width: Int,
        height: Int,
    ): IntArray =
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = (x * 4).coerceAtMost(255)
            val g = (y * 4).coerceAtMost(255)
            val b = ((x + y) * 2).coerceAtMost(255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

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
    fun quantize_reducesHighColorGradientWithinBoundedRgbError() {
        val width = 64
        val height = 64
        val pixels = gradientPixels(width, height)
        val noDither = MedianCutQuantizer.quantize(pixels, width, height, dither = false)

        assertEquals(256 * 3, noDither.paletteRgb.size)
        assertEquals(width * height, noDither.colorIndices.size)
        val distinctIndices = noDither.colorIndices.map { it.toInt() and 0xFF }.toSet()
        assertTrue(
            distinctIndices.size > 32,
            "Expected diverse palette usage, got ${distinctIndices.size}",
        )

        var totalChannelError = 0L
        var maxChannelError = 0
        for (i in pixels.indices) {
            val idx = noDither.colorIndices[i].toInt() and 0xFF
            val er =
                abs(
                    ((pixels[i] ushr 16) and 0xFF) - (noDither.paletteRgb[idx * 3].toInt() and 0xFF)
                )
            val eg =
                abs(
                    ((pixels[i] ushr 8) and 0xFF) -
                        (noDither.paletteRgb[idx * 3 + 1].toInt() and 0xFF)
                )
            val eb = abs((pixels[i] and 0xFF) - (noDither.paletteRgb[idx * 3 + 2].toInt() and 0xFF))
            totalChannelError += (er + eg + eb).toLong()
            maxChannelError = maxOf(maxChannelError, er, eg, eb)
        }
        val meanChannelError = totalChannelError.toDouble() / (pixels.size * 3.0)
        assertTrue(meanChannelError <= 8.0, "Mean channel error too high: $meanChannelError")
        assertTrue(maxChannelError <= 32, "Max channel error too high: $maxChannelError")
    }

    @Test
    fun quantize_ditheringPreservesLocalBlockMeanAcrossGradient() {
        val width = 64
        val height = 64
        val pixels = gradientPixels(width, height)
        val dithered = MedianCutQuantizer.quantize(pixels, width, height, dither = true)

        assertEquals(width * height, dithered.colorIndices.size)
        var maxBlockAvgError = 0.0
        for (by in 0 until height step 8) {
            for (bx in 0 until width step 8) {
                val err = blockMeanChannelError(pixels, dithered, width, bx, by)
                if (err > maxBlockAvgError) maxBlockAvgError = err
            }
        }
        assertTrue(
            maxBlockAvgError <= 8.0,
            "Dithered local block mean drifted too far: $maxBlockAvgError",
        )
    }

    private fun blockMeanChannelError(
        pixels: IntArray,
        quantized: QuantizedFrame,
        width: Int,
        bx: Int,
        by: Int,
    ): Double {
        var srcR = 0.0
        var srcG = 0.0
        var srcB = 0.0
        var ditR = 0.0
        var ditG = 0.0
        var ditB = 0.0
        for (dy in 0 until 8) {
            for (dx in 0 until 8) {
                val pos = (by + dy) * width + (bx + dx)
                val p = pixels[pos]
                srcR += (p ushr 16) and 0xFF
                srcG += (p ushr 8) and 0xFF
                srcB += p and 0xFF
                val idx = quantized.colorIndices[pos].toInt() and 0xFF
                ditR += quantized.paletteRgb[idx * 3].toInt() and 0xFF
                ditG += quantized.paletteRgb[idx * 3 + 1].toInt() and 0xFF
                ditB += quantized.paletteRgb[idx * 3 + 2].toInt() and 0xFF
            }
        }
        return maxOf(abs(srcR - ditR) / 64.0, abs(srcG - ditG) / 64.0, abs(srcB - ditB) / 64.0)
    }
}
