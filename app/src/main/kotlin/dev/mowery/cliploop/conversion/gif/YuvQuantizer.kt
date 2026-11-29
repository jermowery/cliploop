// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.util.Yuv420Planes
import dev.mowery.cliploop.conversion.util.YuvConverter

/**
 * Fused 1-pass `YUV_420_888` color sampler and palette index mapper backing
 * [MedianCutQuantizer.quantizeYuv420Into].
 */
internal object YuvQuantizer {

    private val BAYER_4X4_SHIFTED =
        IntArray(MedianCutQuantizer.BAYER_4X4.size) { i -> MedianCutQuantizer.BAYER_4X4[i] shl 8 }

    internal fun buildYuvColorEntries(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        scratch: QuantizerScratch,
    ): Int {
        val sideStep = histogramSideStep(targetWidth * targetHeight)
        return if (YuvConverter.canUseFast2x2(planes.geometry, targetWidth, targetHeight)) {
            sampleYuvFastHistogram(planes, targetWidth, targetHeight, sideStep, scratch)
        } else {
            sampleYuvMappedHistogram(planes, targetWidth, targetHeight, sideStep, scratch)
        }
    }

    internal fun mapYuvPixels(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        dither: Boolean,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ) {
        if (YuvConverter.canUseFast2x2(planes.geometry, targetWidth, targetHeight)) {
            if (dither) {
                mapYuvFast2x2Bayer(planes, targetWidth, targetHeight, paletteCount, scratch)
            } else {
                mapYuvFast2x2Flat(planes, targetWidth, targetHeight, paletteCount, scratch)
            }
            return
        }

        mapYuvGeneral(planes, targetWidth, targetHeight, dither, paletteCount, scratch)
    }

    private fun histogramSideStep(totalPixels: Int): Int =
        when {
            totalPixels >= 4_000_000 -> 6
            totalPixels >= 1_500_000 -> 4
            totalPixels >= 500_000 -> 3
            totalPixels > MedianCutQuantizer.TARGET_HISTOGRAM_SAMPLES -> 2
            else -> 1
        }

    private fun sampleYuvFastHistogram(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        sideStep: Int,
        scratch: QuantizerScratch,
    ): Int {
        val coeffs = YuvConverter.coefficientsFor(planes.colorSpec)
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val clamp = YuvConverter.CLAMP_U8
        var touched = 0

        for (dy in 0 until targetHeight step sideStep) {
            val sy = planes.geometry.cropTop + dy
            val yRow = sy * planes.yRowStride + planes.geometry.cropLeft
            val uvRow =
                (sy ushr 1) * planes.uvRowStride +
                    (planes.geometry.cropLeft ushr 1) * planes.uvPixelStride
            for (dx in 0 until targetWidth step sideStep) {
                val uvIdx = uvRow + (dx ushr 1) * planes.uvPixelStride
                val yTerm = yLut[yData[yRow + dx].toInt() and 0xFF]
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                val r = clamp[(yTerm + coeffs.rV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                val g =
                    clamp[
                        (yTerm - coeffs.gU * uAdj - coeffs.gV * vAdj +
                            YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                val b = clamp[(yTerm + coeffs.bU * uAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                touched = MedianCutQuantizer.accumulateColor(r, g, b, touched, scratch)
            }
        }
        return MedianCutQuantizer.compactHistogram(touched, scratch)
    }

    private fun sampleYuvMappedHistogram(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        sideStep: Int,
        scratch: QuantizerScratch,
    ): Int {
        val mapping = YuvConverter.buildCoordMapping(planes.geometry, targetWidth, targetHeight)
        val coeffs = YuvConverter.coefficientsFor(planes.colorSpec)
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val clamp = YuvConverter.CLAMP_U8
        var touched = 0

        for (dy in 0 until targetHeight step sideStep) {
            val rowCoord = mapping.rowAxis[dy]
            for (dx in 0 until targetWidth step sideStep) {
                val colCoord = mapping.colAxis[dx]
                val yIdx =
                    if (!mapping.transposed) {
                        rowCoord * planes.yRowStride + colCoord
                    } else {
                        colCoord * planes.yRowStride + rowCoord
                    }
                val uvIdx =
                    if (!mapping.transposed) {
                        (rowCoord shr 1) * planes.uvRowStride +
                            (colCoord shr 1) * planes.uvPixelStride
                    } else {
                        (colCoord shr 1) * planes.uvRowStride +
                            (rowCoord shr 1) * planes.uvPixelStride
                    }
                val yTerm = yLut[yData[yIdx].toInt() and 0xFF]
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                val r = clamp[(yTerm + coeffs.rV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                val g =
                    clamp[
                        (yTerm - coeffs.gU * uAdj - coeffs.gV * vAdj +
                            YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                val b = clamp[(yTerm + coeffs.bU * uAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                touched = MedianCutQuantizer.accumulateColor(r, g, b, touched, scratch)
            }
        }
        return MedianCutQuantizer.compactHistogram(touched, scratch)
    }

    private fun mapYuvFast2x2Bayer(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ) {
        val coeffs = YuvConverter.coefficientsFor(planes.colorSpec)
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val c5R = YuvConverter.CLAMP_5R
        val c5G = YuvConverter.CLAMP_5G
        val c5B = YuvConverter.CLAMP_5B
        val lutCache = scratch.lutCache
        val outIndices = scratch.reusableIndices
        val bayer = BAYER_4X4_SHIFTED

        for (dy in 0 until targetHeight step 2) {
            val sy = planes.geometry.cropTop + dy
            val yRow0 = sy * planes.yRowStride + planes.geometry.cropLeft
            val yRow1 = yRow0 + planes.yRowStride
            var uvIdx =
                (sy ushr 1) * planes.uvRowStride +
                    (planes.geometry.cropLeft ushr 1) * planes.uvPixelStride
            val dst0 = dy * targetWidth
            val dst1 = dst0 + targetWidth
            val bRow0 = (dy and 3) shl 2
            val bRow1 = ((dy + 1) and 3) shl 2

            for (dx in 0 until targetWidth step 2) {
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                uvIdx += planes.uvPixelStride

                val rC = coeffs.rV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED
                val gC = -coeffs.gU * uAdj - coeffs.gV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED
                val bC = coeffs.bU * uAdj + YuvConverter.CLAMP_BIAS_SHIFTED
                val bx = dx and 3

                val y00 = yLut[yData[yRow0 + dx].toInt() and 0xFF] + bayer[bRow0 + bx]
                val k00 = c5R[(y00 + rC) shr 8] or c5G[(y00 + gC) shr 8] or c5B[(y00 + bC) shr 8]
                var i00 = lutCache[k00].toInt()
                if (i00 < 0) i00 = MedianCutQuantizer.cacheNearest555(k00, paletteCount, scratch)
                outIndices[dst0 + dx] = i00.toByte()

                val y01 = yLut[yData[yRow0 + dx + 1].toInt() and 0xFF] + bayer[bRow0 + bx + 1]
                val k01 = c5R[(y01 + rC) shr 8] or c5G[(y01 + gC) shr 8] or c5B[(y01 + bC) shr 8]
                var i01 = lutCache[k01].toInt()
                if (i01 < 0) i01 = MedianCutQuantizer.cacheNearest555(k01, paletteCount, scratch)
                outIndices[dst0 + dx + 1] = i01.toByte()

                val y10 = yLut[yData[yRow1 + dx].toInt() and 0xFF] + bayer[bRow1 + bx]
                val k10 = c5R[(y10 + rC) shr 8] or c5G[(y10 + gC) shr 8] or c5B[(y10 + bC) shr 8]
                var i10 = lutCache[k10].toInt()
                if (i10 < 0) i10 = MedianCutQuantizer.cacheNearest555(k10, paletteCount, scratch)
                outIndices[dst1 + dx] = i10.toByte()

                val y11 = yLut[yData[yRow1 + dx + 1].toInt() and 0xFF] + bayer[bRow1 + bx + 1]
                val k11 = c5R[(y11 + rC) shr 8] or c5G[(y11 + gC) shr 8] or c5B[(y11 + bC) shr 8]
                var i11 = lutCache[k11].toInt()
                if (i11 < 0) i11 = MedianCutQuantizer.cacheNearest555(k11, paletteCount, scratch)
                outIndices[dst1 + dx + 1] = i11.toByte()
            }
        }
    }

    private fun mapYuvFast2x2Flat(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ) {
        val coeffs = YuvConverter.coefficientsFor(planes.colorSpec)
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val c5R = YuvConverter.CLAMP_5R
        val c5G = YuvConverter.CLAMP_5G
        val c5B = YuvConverter.CLAMP_5B
        val lutCache = scratch.lutCache
        val outIndices = scratch.reusableIndices

        for (dy in 0 until targetHeight step 2) {
            val sy = planes.geometry.cropTop + dy
            val yRow0 = sy * planes.yRowStride + planes.geometry.cropLeft
            val yRow1 = yRow0 + planes.yRowStride
            var uvIdx =
                (sy ushr 1) * planes.uvRowStride +
                    (planes.geometry.cropLeft ushr 1) * planes.uvPixelStride
            val dst0 = dy * targetWidth
            val dst1 = dst0 + targetWidth

            for (dx in 0 until targetWidth step 2) {
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                uvIdx += planes.uvPixelStride

                val rC = coeffs.rV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED
                val gC = -coeffs.gU * uAdj - coeffs.gV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED
                val bC = coeffs.bU * uAdj + YuvConverter.CLAMP_BIAS_SHIFTED

                val y00 = yLut[yData[yRow0 + dx].toInt() and 0xFF]
                val k00 = c5R[(y00 + rC) shr 8] or c5G[(y00 + gC) shr 8] or c5B[(y00 + bC) shr 8]
                var i00 = lutCache[k00].toInt()
                if (i00 < 0) i00 = MedianCutQuantizer.cacheNearest555(k00, paletteCount, scratch)
                outIndices[dst0 + dx] = i00.toByte()

                val y01 = yLut[yData[yRow0 + dx + 1].toInt() and 0xFF]
                val k01 = c5R[(y01 + rC) shr 8] or c5G[(y01 + gC) shr 8] or c5B[(y01 + bC) shr 8]
                var i01 = lutCache[k01].toInt()
                if (i01 < 0) i01 = MedianCutQuantizer.cacheNearest555(k01, paletteCount, scratch)
                outIndices[dst0 + dx + 1] = i01.toByte()

                val y10 = yLut[yData[yRow1 + dx].toInt() and 0xFF]
                val k10 = c5R[(y10 + rC) shr 8] or c5G[(y10 + gC) shr 8] or c5B[(y10 + bC) shr 8]
                var i10 = lutCache[k10].toInt()
                if (i10 < 0) i10 = MedianCutQuantizer.cacheNearest555(k10, paletteCount, scratch)
                outIndices[dst1 + dx] = i10.toByte()

                val y11 = yLut[yData[yRow1 + dx + 1].toInt() and 0xFF]
                val k11 = c5R[(y11 + rC) shr 8] or c5G[(y11 + gC) shr 8] or c5B[(y11 + bC) shr 8]
                var i11 = lutCache[k11].toInt()
                if (i11 < 0) i11 = MedianCutQuantizer.cacheNearest555(k11, paletteCount, scratch)
                outIndices[dst1 + dx + 1] = i11.toByte()
            }
        }
    }

    private fun mapYuvGeneral(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        dither: Boolean,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ) {
        val mapping = YuvConverter.buildCoordMapping(planes.geometry, targetWidth, targetHeight)
        val coeffs = YuvConverter.coefficientsFor(planes.colorSpec)
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yStride = planes.yRowStride
        val uvStride = planes.uvRowStride
        val uvPx = planes.uvPixelStride
        val yLut = coeffs.yLut
        val c5R = YuvConverter.CLAMP_5R
        val c5G = YuvConverter.CLAMP_5G
        val c5B = YuvConverter.CLAMP_5B
        val lutCache = scratch.lutCache
        val outIndices = scratch.reusableIndices
        val bayer = BAYER_4X4_SHIFTED

        for (dy in 0 until targetHeight) {
            val rowCoord = mapping.rowAxis[dy]
            val dstRow = dy * targetWidth
            val bRow = (dy and 3) shl 2
            val directYBase = rowCoord * yStride
            val directUvBase = (rowCoord shr 1) * uvStride
            val transUvCol = (rowCoord shr 1) * uvPx

            for (dx in 0 until targetWidth) {
                val colCoord = mapping.colAxis[dx]
                val yIdx =
                    if (!mapping.transposed) {
                        directYBase + colCoord
                    } else {
                        colCoord * yStride + rowCoord
                    }
                val uvIdx =
                    if (!mapping.transposed) {
                        directUvBase + (colCoord shr 1) * uvPx
                    } else {
                        (colCoord shr 1) * uvStride + transUvCol
                    }
                val bayerOffset = if (dither) bayer[bRow + (dx and 3)] else 0
                val yTerm = yLut[yData[yIdx].toInt() and 0xFF] + bayerOffset
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                val key =
                    c5R[(yTerm + coeffs.rV * vAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8] or
                        c5G[
                            (yTerm - coeffs.gU * uAdj - coeffs.gV * vAdj +
                                YuvConverter.CLAMP_BIAS_SHIFTED) shr 8] or
                        c5B[(yTerm + coeffs.bU * uAdj + YuvConverter.CLAMP_BIAS_SHIFTED) shr 8]
                var idx = lutCache[key].toInt()
                if (idx < 0) idx = MedianCutQuantizer.cacheNearest555(key, paletteCount, scratch)
                outIndices[dstRow + dx] = idx.toByte()
            }
        }
    }
}
