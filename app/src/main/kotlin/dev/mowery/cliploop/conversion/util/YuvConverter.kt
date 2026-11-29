// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import java.nio.ByteBuffer

/** Crop rectangle and display rotation metadata for decoded YUV 4:2:0 planes. */
data class YuvGeometry(
    val cropLeft: Int,
    val cropTop: Int,
    val cropWidth: Int,
    val cropHeight: Int,
    val rotationDegrees: Int,
)

/** Color primaries and range hint for YUV-to-ARGB conversion. */
data class YuvColorSpec(
    val isBt709: Boolean = false,
    val isFullRange: Boolean = false,
)

/** CPU-backed copy of decoded `YUV_420_888` planes with crop/rotation metadata. */
class Yuv420Planes(
    val y: ByteArray,
    val u: ByteArray,
    val v: ByteArray,
    val yRowStride: Int,
    val uvRowStride: Int,
    val uvPixelStride: Int,
    val geometry: YuvGeometry,
    val colorSpec: YuvColorSpec = YuvColorSpec(),
)

/** Destination `ByteBuffer` planes for encoded YUV 4:2:0 frames. */
class YuvOutputTarget(
    val yOut: ByteBuffer,
    val uOut: ByteBuffer,
    val vOut: ByteBuffer,
    val yRowStride: Int,
    val uvRowStride: Int,
    val uvPixelStride: Int,
)

/**
 * Pure Kotlin ARGB <-> YUV 4:2:0 (planar I420 or semi-planar NV12/NV21) converter, scaler, and
 * rotator using integer fixed-point BT.601 / BT.709 math, branchless clamp LUTs, and row-buffered
 * bulk transfers.
 */
object YuvConverter {

    internal const val CLAMP_OFFSET = 384
    internal const val CLAMP_BIAS_SHIFTED = 128 + (CLAMP_OFFSET shl 8)
    private const val CLAMP_TABLE_SIZE = 1024

    private val Y_LUT_LIMITED =
        IntArray(256) { y ->
            val adj = y - 16
            if (adj <= 0) 0 else adj * 298
        }
    private val Y_LUT_FULL = IntArray(256) { y -> y * 256 }

    internal val CLAMP_U8 = IntArray(CLAMP_TABLE_SIZE) { i -> (i - CLAMP_OFFSET).coerceIn(0, 255) }
    private val CLAMP_ARGB_R =
        IntArray(CLAMP_TABLE_SIZE) { i -> (0xFF shl 24) or (CLAMP_U8[i] shl 16) }
    private val CLAMP_ARGB_G = IntArray(CLAMP_TABLE_SIZE) { i -> CLAMP_U8[i] shl 8 }
    private val CLAMP_ARGB_B = IntArray(CLAMP_TABLE_SIZE) { i -> CLAMP_U8[i] }

    internal val CLAMP_5R = IntArray(CLAMP_TABLE_SIZE) { i -> (CLAMP_U8[i] ushr 3) shl 10 }
    internal val CLAMP_5G = IntArray(CLAMP_TABLE_SIZE) { i -> (CLAMP_U8[i] ushr 3) shl 5 }
    internal val CLAMP_5B = IntArray(CLAMP_TABLE_SIZE) { i -> CLAMP_U8[i] ushr 3 }

    internal class YuvCoefficients(
        val yLut: IntArray,
        val rV: Int,
        val gU: Int,
        val gV: Int,
        val bU: Int,
    )

    internal data class CoordMapping(
        val transposed: Boolean,
        val rowAxis: IntArray,
        val colAxis: IntArray,
    )

    private class ArgbRowScratch(width: Int) {
        val yRow = ByteArray(width)
        val halfW = (width + 1) ushr 1
        val uRow = ByteArray(halfW)
        val vRow = ByteArray(halfW)
    }

    /**
     * Writes [argb] pixels (`width * height`) into [yOut], [uOut], and [vOut] buffers according to
     * their row and pixel strides using BT.601 studio-swing coefficients.
     */
    fun argbToYuv420(
        argb: IntArray,
        width: Int,
        height: Int,
        yOut: ByteBuffer,
        uOut: ByteBuffer,
        vOut: ByteBuffer,
        yRowStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive: ${width}x$height" }
        val expectedPixels = width.toLong() * height.toLong()
        require(argb.size.toLong() >= expectedPixels) {
            "ARGB array too small: ${argb.size} < $expectedPixels"
        }

        val scratch = ArgbRowScratch(width)
        val target = YuvOutputTarget(yOut, uOut, vOut, yRowStride, uvRowStride, uvPixelStride)
        val isPlanarUv = uvPixelStride == 1

        for (y in 0 until height) {
            val emitChroma = (y and 1) == 0
            val uvRow = (y shr 1) * uvRowStride
            convertArgbRow(argb, y * width, width, emitChroma, target, scratch)
            putRow(yOut, y * yRowStride, scratch.yRow, width)
            if (emitChroma && isPlanarUv) {
                putRow(uOut, uvRow, scratch.uRow, scratch.halfW)
                putRow(vOut, uvRow, scratch.vRow, scratch.halfW)
            } else if (emitChroma) {
                writeSemiPlanarUvRow(uvRow, target, scratch)
            }
        }
    }

    /** Scales and rotates decoded [planes] into [outArgb] (`targetWidth * targetHeight` pixels). */
    fun yuv420ToScaledArgb(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        outArgb: IntArray,
    ) {
        require(targetWidth > 0 && targetHeight > 0) {
            "Target dimensions must be positive: ${targetWidth}x$targetHeight"
        }
        require(outArgb.size.toLong() >= targetWidth.toLong() * targetHeight.toLong()) {
            "Output ARGB buffer too small for ${targetWidth}x$targetHeight"
        }

        val coeffs = coefficientsFor(planes.colorSpec)
        if (canUseFast2x2(planes.geometry, targetWidth, targetHeight)) {
            yuv420ToArgbFast2x2(planes, coeffs, targetWidth, targetHeight, outArgb)
            return
        }

        val mapping = buildCoordMapping(planes.geometry, targetWidth, targetHeight)
        for (dy in 0 until targetHeight) {
            if (!mapping.transposed) {
                convertYuvRowDirect(planes, mapping, coeffs, dy, targetWidth, outArgb)
            } else {
                convertYuvRowTransposed(planes, mapping, coeffs, dy, targetWidth, outArgb)
            }
        }
    }

    /**
     * Directly scales and rotates decoded [planes] into encoder [target] (`YUV_420_888`) without
     * intermediate RGB or `Bitmap` conversion.
     */
    fun scaleRotateYuv420(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        target: YuvOutputTarget,
    ) {
        require(targetWidth > 0 && targetHeight > 0) {
            "Target dimensions must be positive: ${targetWidth}x$targetHeight"
        }
        val mapping = buildCoordMapping(planes.geometry, targetWidth, targetHeight)
        val scratch = ArgbRowScratch(targetWidth)
        val isPlanarOut = target.uvPixelStride == 1

        for (dy in 0 until targetHeight) {
            val rowCoord = mapping.rowAxis[dy]
            copyYRow(planes, mapping, rowCoord, targetWidth, scratch.yRow)
            putRow(target.yOut, dy * target.yRowStride, scratch.yRow, targetWidth)

            if ((dy and 1) == 0) {
                sampleUvRow(planes, mapping, rowCoord, targetWidth, scratch)
                val uvOutRow = (dy shr 1) * target.uvRowStride
                if (isPlanarOut) {
                    putRow(target.uOut, uvOutRow, scratch.uRow, scratch.halfW)
                    putRow(target.vOut, uvOutRow, scratch.vRow, scratch.halfW)
                } else {
                    writeSemiPlanarUvRow(uvOutRow, target, scratch)
                }
            }
        }
    }

    private fun convertArgbRow(
        argb: IntArray,
        rowOffset: Int,
        width: Int,
        emitChroma: Boolean,
        target: YuvOutputTarget,
        scratch: ArgbRowScratch,
    ) {
        val yRow = scratch.yRow
        val uRow = scratch.uRow
        val vRow = scratch.vRow
        for (x in 0 until width) {
            val pixel = argb[rowOffset + x]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            yRow[x] = clamp255(((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            if (emitChroma && (x and 1) == 0) {
                val hx = x shr 1
                uRow[hx] = clamp255(((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                vRow[hx] = clamp255(((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
            }
        }
        // Keep target referenced explicitly when not emitting directly.
        if (target.uvPixelStride < 0) error("Invalid uvPixelStride: ${target.uvPixelStride}")
    }

    private fun writeSemiPlanarUvRow(
        uvRowOffset: Int,
        target: YuvOutputTarget,
        scratch: ArgbRowScratch,
    ) {
        val pxStride = target.uvPixelStride
        val halfW = scratch.halfW
        for (hx in 0 until halfW) {
            val outIdx = uvRowOffset + hx * pxStride
            target.uOut.put(outIdx, scratch.uRow[hx])
            target.vOut.put(outIdx, scratch.vRow[hx])
        }
    }

    private fun yuv420ToArgbFast2x2(
        planes: Yuv420Planes,
        coeffs: YuvCoefficients,
        targetWidth: Int,
        targetHeight: Int,
        outArgb: IntArray,
    ) {
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yStride = planes.yRowStride
        val uvStride = planes.uvRowStride
        val uvPx = planes.uvPixelStride
        val cropL = planes.geometry.cropLeft
        val cropT = planes.geometry.cropTop
        val yLut = coeffs.yLut
        val rV = coeffs.rV
        val gU = coeffs.gU
        val gV = coeffs.gV
        val bU = coeffs.bU
        val cR = CLAMP_ARGB_R
        val cG = CLAMP_ARGB_G
        val cB = CLAMP_ARGB_B

        for (dy in 0 until targetHeight step 2) {
            val sy = cropT + dy
            val yRow0 = sy * yStride + cropL
            val yRow1 = yRow0 + yStride
            var uvIdx = (sy ushr 1) * uvStride + (cropL ushr 1) * uvPx
            val dst0 = dy * targetWidth
            val dst1 = dst0 + targetWidth

            for (dx in 0 until targetWidth step 2) {
                val uAdj = (uData[uvIdx].toInt() and 0xFF) - 128
                val vAdj = (vData[uvIdx].toInt() and 0xFF) - 128
                uvIdx += uvPx

                val rC = rV * vAdj + CLAMP_BIAS_SHIFTED
                val gC = -gU * uAdj - gV * vAdj + CLAMP_BIAS_SHIFTED
                val bC = bU * uAdj + CLAMP_BIAS_SHIFTED

                val y00 = yLut[yData[yRow0 + dx].toInt() and 0xFF]
                outArgb[dst0 + dx] =
                    cR[(y00 + rC) shr 8] or cG[(y00 + gC) shr 8] or cB[(y00 + bC) shr 8]

                val y01 = yLut[yData[yRow0 + dx + 1].toInt() and 0xFF]
                outArgb[dst0 + dx + 1] =
                    cR[(y01 + rC) shr 8] or cG[(y01 + gC) shr 8] or cB[(y01 + bC) shr 8]

                val y10 = yLut[yData[yRow1 + dx].toInt() and 0xFF]
                outArgb[dst1 + dx] =
                    cR[(y10 + rC) shr 8] or cG[(y10 + gC) shr 8] or cB[(y10 + bC) shr 8]

                val y11 = yLut[yData[yRow1 + dx + 1].toInt() and 0xFF]
                outArgb[dst1 + dx + 1] =
                    cR[(y11 + rC) shr 8] or cG[(y11 + gC) shr 8] or cB[(y11 + bC) shr 8]
            }
        }
    }

    private fun convertYuvRowDirect(
        planes: Yuv420Planes,
        mapping: CoordMapping,
        coeffs: YuvCoefficients,
        dy: Int,
        targetWidth: Int,
        outArgb: IntArray,
    ) {
        val sy = mapping.rowAxis[dy]
        val yBase = sy * planes.yRowStride
        val uvBase = (sy shr 1) * planes.uvRowStride
        val uvPx = planes.uvPixelStride
        val dstRow = dy * targetWidth
        val colAxis = mapping.colAxis
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val rV = coeffs.rV
        val gU = coeffs.gU
        val gV = coeffs.gV
        val bU = coeffs.bU
        val cR = CLAMP_ARGB_R
        val cG = CLAMP_ARGB_G
        val cB = CLAMP_ARGB_B

        for (dx in 0 until targetWidth) {
            val sx = colAxis[dx]
            val uvOffset = uvBase + (sx shr 1) * uvPx
            val yTerm = yLut[yData[yBase + sx].toInt() and 0xFF]
            val uAdj = (uData[uvOffset].toInt() and 0xFF) - 128
            val vAdj = (vData[uvOffset].toInt() and 0xFF) - 128
            outArgb[dstRow + dx] =
                cR[(yTerm + rV * vAdj + CLAMP_BIAS_SHIFTED) shr 8] or
                    cG[(yTerm - gU * uAdj - gV * vAdj + CLAMP_BIAS_SHIFTED) shr 8] or
                    cB[(yTerm + bU * uAdj + CLAMP_BIAS_SHIFTED) shr 8]
        }
    }

    private fun convertYuvRowTransposed(
        planes: Yuv420Planes,
        mapping: CoordMapping,
        coeffs: YuvCoefficients,
        dy: Int,
        targetWidth: Int,
        outArgb: IntArray,
    ) {
        val sx = mapping.rowAxis[dy]
        val uvColOffset = (sx shr 1) * planes.uvPixelStride
        val dstRow = dy * targetWidth
        val colAxis = mapping.colAxis
        val yStride = planes.yRowStride
        val uvStride = planes.uvRowStride
        val yData = planes.y
        val uData = planes.u
        val vData = planes.v
        val yLut = coeffs.yLut
        val rV = coeffs.rV
        val gU = coeffs.gU
        val gV = coeffs.gV
        val bU = coeffs.bU
        val cR = CLAMP_ARGB_R
        val cG = CLAMP_ARGB_G
        val cB = CLAMP_ARGB_B

        for (dx in 0 until targetWidth) {
            val sy = colAxis[dx]
            val uvOffset = (sy shr 1) * uvStride + uvColOffset
            val yTerm = yLut[yData[sy * yStride + sx].toInt() and 0xFF]
            val uAdj = (uData[uvOffset].toInt() and 0xFF) - 128
            val vAdj = (vData[uvOffset].toInt() and 0xFF) - 128
            outArgb[dstRow + dx] =
                cR[(yTerm + rV * vAdj + CLAMP_BIAS_SHIFTED) shr 8] or
                    cG[(yTerm - gU * uAdj - gV * vAdj + CLAMP_BIAS_SHIFTED) shr 8] or
                    cB[(yTerm + bU * uAdj + CLAMP_BIAS_SHIFTED) shr 8]
        }
    }

    private fun copyYRow(
        planes: Yuv420Planes,
        mapping: CoordMapping,
        rowCoord: Int,
        targetWidth: Int,
        yRowBuf: ByteArray,
    ) {
        val yData = planes.y
        val yStride = planes.yRowStride
        val colAxis = mapping.colAxis
        if (!mapping.transposed) {
            val yBase = rowCoord * yStride
            for (dx in 0 until targetWidth) {
                yRowBuf[dx] = yData[yBase + colAxis[dx]]
            }
        } else {
            for (dx in 0 until targetWidth) {
                yRowBuf[dx] = yData[colAxis[dx] * yStride + rowCoord]
            }
        }
    }

    private fun sampleUvRow(
        planes: Yuv420Planes,
        mapping: CoordMapping,
        rowCoord: Int,
        targetWidth: Int,
        scratch: ArgbRowScratch,
    ) {
        val uData = planes.u
        val vData = planes.v
        val uvStride = planes.uvRowStride
        val uvPx = planes.uvPixelStride
        val colAxis = mapping.colAxis
        val transposed = mapping.transposed
        val directUvBase = (rowCoord shr 1) * uvStride
        val transUvCol = (rowCoord shr 1) * uvPx
        val uRow = scratch.uRow
        val vRow = scratch.vRow

        for (dx in 0 until targetWidth step 2) {
            val srcUvIdx =
                if (!transposed) {
                    directUvBase + (colAxis[dx] shr 1) * uvPx
                } else {
                    (colAxis[dx] shr 1) * uvStride + transUvCol
                }
            val hx = dx shr 1
            uRow[hx] = uData[srcUvIdx]
            vRow[hx] = vData[srcUvIdx]
        }
    }

    private fun putRow(
        buffer: ByteBuffer,
        offset: Int,
        row: ByteArray,
        length: Int,
    ) {
        buffer.position(offset)
        buffer.put(row, 0, length)
    }

    internal fun canUseFast2x2(
        geometry: YuvGeometry,
        targetWidth: Int,
        targetHeight: Int,
    ): Boolean {
        val rot = ((geometry.rotationDegrees % 360) + 360) % 360
        val evenAligned =
            ((geometry.cropLeft or geometry.cropTop or targetWidth or targetHeight) and 1) == 0
        val sameSize = geometry.cropWidth == targetWidth && geometry.cropHeight == targetHeight
        return rot == 0 && evenAligned && sameSize
    }

    internal fun buildCoordMapping(
        geometry: YuvGeometry,
        targetWidth: Int,
        targetHeight: Int,
    ): CoordMapping {
        val w = geometry.cropWidth
        val h = geometry.cropHeight
        val left = geometry.cropLeft
        val top = geometry.cropTop
        val rot = ((geometry.rotationDegrees % 360) + 360) % 360

        return when (rot) {
            90 ->
                CoordMapping(
                    transposed = true,
                    rowAxis = IntArray(targetHeight) { dy -> left + (dy * w) / targetHeight },
                    colAxis =
                        IntArray(targetWidth) { dx ->
                            top + ((targetWidth - 1 - dx) * h) / targetWidth
                        },
                )

            180 ->
                CoordMapping(
                    transposed = false,
                    rowAxis =
                        IntArray(targetHeight) { dy ->
                            top + ((targetHeight - 1 - dy) * h) / targetHeight
                        },
                    colAxis =
                        IntArray(targetWidth) { dx ->
                            left + ((targetWidth - 1 - dx) * w) / targetWidth
                        },
                )

            270 ->
                CoordMapping(
                    transposed = true,
                    rowAxis =
                        IntArray(targetHeight) { dy ->
                            left + ((targetHeight - 1 - dy) * w) / targetHeight
                        },
                    colAxis = IntArray(targetWidth) { dx -> top + (dx * h) / targetWidth },
                )

            else ->
                CoordMapping(
                    transposed = false,
                    rowAxis = IntArray(targetHeight) { dy -> top + (dy * h) / targetHeight },
                    colAxis = IntArray(targetWidth) { dx -> left + (dx * w) / targetWidth },
                )
        }
    }

    internal fun yLutFor(spec: YuvColorSpec): IntArray =
        if (spec.isFullRange) Y_LUT_FULL else Y_LUT_LIMITED

    internal fun coefficientsFor(spec: YuvColorSpec): YuvCoefficients =
        when {
            spec.isBt709 && spec.isFullRange -> YuvCoefficients(Y_LUT_FULL, 403, 48, 120, 475)
            spec.isBt709 -> YuvCoefficients(Y_LUT_LIMITED, 459, 55, 136, 541)
            spec.isFullRange -> YuvCoefficients(Y_LUT_FULL, 359, 88, 183, 454)
            else -> YuvCoefficients(Y_LUT_LIMITED, 409, 100, 208, 516)
        }

    private fun clamp255(value: Int): Int =
        when {
            value < 0 -> 0
            value > 255 -> 255
            else -> value
        }
}
