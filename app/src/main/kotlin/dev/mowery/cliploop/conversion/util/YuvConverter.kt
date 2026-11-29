// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import java.nio.ByteBuffer

/**
 * Pure Kotlin ARGB_8888 to YUV 4:2:0 (planar I420 or semi-planar NV12/NV21) converter
 * using BT.601 studio-swing coefficients.
 */
object YuvConverter {

    /**
     * Writes [argb] pixels (`width * height`) into [yOut], [uOut], and [vOut] buffers
     * according to their row and pixel strides.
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

        for (y in 0 until height) {
            val rowOffset = y * width
            val yPlaneRow = y * yRowStride
            val uvRow = (y shr 1) * uvRowStride

            for (x in 0 until width) {
                val pixel = argb[rowOffset + x]
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF

                val luma = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
                yOut.put(yPlaneRow + x, luma.toByte())

                if ((y and 1) == 0 && (x and 1) == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val uvOffset = uvRow + (x shr 1) * uvPixelStride
                    uOut.put(uvOffset, u.toByte())
                    vOut.put(uvOffset, v.toByte())
                }
            }
        }
    }
}
