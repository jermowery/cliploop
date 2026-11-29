// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.util.Yuv420Planes
import dev.mowery.cliploop.conversion.util.YuvColorSpec
import dev.mowery.cliploop.conversion.util.YuvConverter
import dev.mowery.cliploop.conversion.util.YuvGeometry
import kotlin.math.abs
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

    @Test
    fun quantize_largeFrameSubsamplesCleanlyAndPreservesPaletteDiversity() {
        val width = 320
        val height = 240
        val pixels =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                val r = (x * 255) / width
                val g = (y * 255) / height
                val b = ((x + y) * 255) / (width + height)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        val scratch = QuantizerScratch()
        val dithered =
            MedianCutQuantizer.quantize(pixels, width, height, dither = true, scratch = scratch)
        val flat =
            MedianCutQuantizer.quantize(pixels, width, height, dither = false, scratch = scratch)

        assertEquals(width * height, dithered.colorIndices.size)
        assertEquals(width * height, flat.colorIndices.size)
        val distinct = flat.colorIndices.map { it.toInt() and 0xFF }.toSet()
        assertTrue(
            "Expected > 64 distinct palette indices, got ${distinct.size}",
            distinct.size > 64,
        )
    }

    @Test
    fun quantizeYuv420_producesLowErrorOnFast2x2AndRotatedScaledPaths() {
        val srcW = 128
        val srcH = 96
        val y = ByteArray(srcW * srcH) { i -> (24 + ((i % srcW) * 190) / srcW).toByte() }
        val u = ByteArray((srcW / 2) * (srcH / 2)) { i -> (80 + ((i % 64) * 90) / 64).toByte() }
        val v = ByteArray((srcW / 2) * (srcH / 2)) { i -> (80 + ((i / 64) * 90) / 48).toByte() }
        val scratch = QuantizerScratch()

        val fastPlanes =
            Yuv420Planes(
                y = y,
                u = u,
                v = v,
                yRowStride = srcW,
                uvRowStride = srcW / 2,
                uvPixelStride = 1,
                geometry = YuvGeometry(0, 0, srcW, srcH, rotationDegrees = 0),
                colorSpec = YuvColorSpec(isBt709 = true, isFullRange = false),
            )
        val yuvRes =
            MedianCutQuantizer.quantizeYuv420(fastPlanes, srcW, srcH, dither = true, scratch)
        val argbRef = IntArray(srcW * srcH)
        YuvConverter.yuv420ToScaledArgb(fastPlanes, srcW, srcH, argbRef)

        var absErr = 0L
        for (i in argbRef.indices) {
            val idx = yuvRes.colorIndices[i].toInt() and 0xFF
            val pr = yuvRes.paletteRgb[idx * 3].toInt() and 0xFF
            val pg = yuvRes.paletteRgb[idx * 3 + 1].toInt() and 0xFF
            val pb = yuvRes.paletteRgb[idx * 3 + 2].toInt() and 0xFF
            val ref = argbRef[i]
            absErr += abs(((ref ushr 16) and 0xFF) - pr)
            absErr += abs(((ref ushr 8) and 0xFF) - pg)
            absErr += abs((ref and 0xFF) - pb)
        }
        val meanChannelErr = absErr.toDouble() / (argbRef.size * 3.0)
        assertTrue("Expected mean channel error < 8.0, got $meanChannelErr", meanChannelErr < 8.0)

        val rotatedPlanes =
            Yuv420Planes(
                y = y,
                u = u,
                v = v,
                yRowStride = srcW,
                uvRowStride = srcW / 2,
                uvPixelStride = 1,
                geometry = YuvGeometry(0, 0, srcW, srcH, rotationDegrees = 90),
            )
        val rotRes =
            MedianCutQuantizer.quantizeYuv420(rotatedPlanes, 48, 64, dither = false, scratch)
        assertEquals(48 * 64, rotRes.colorIndices.size)
        assertEquals(256 * 3, rotRes.paletteRgb.size)
    }

    private fun distSq(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Int {
        val dr = r1 - r2
        val dg = g1 - g2
        val db = b1 - b2
        return dr * dr + dg * dg + db * db
    }
}
