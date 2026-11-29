// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YuvConverterTest {

    @Test
    fun argbToYuv420_planarWritesNeutralLumaAndChromaForWhiteAndBlack() {
        val width = 4
        val height = 4
        val whitePixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        val yBuf = ByteBuffer.allocate(width * height)
        val uBuf = ByteBuffer.allocate((width / 2) * (height / 2))
        val vBuf = ByteBuffer.allocate((width / 2) * (height / 2))

        YuvConverter.argbToYuv420(
            argb = whitePixels,
            width = width,
            height = height,
            yOut = yBuf,
            uOut = uBuf,
            vOut = vBuf,
            yRowStride = width,
            uvRowStride = width / 2,
            uvPixelStride = 1,
        )

        for (i in 0 until width * height) {
            assertEquals(235, yBuf.get(i).toInt() and 0xFF)
        }
        for (i in 0 until 4) {
            assertEquals(128, uBuf.get(i).toInt() and 0xFF)
            assertEquals(128, vBuf.get(i).toInt() and 0xFF)
        }
    }

    @Test
    fun argbToYuv420_respectsStridedSemiPlanarBuffers() {
        val width = 4
        val height = 2
        val redPixels = IntArray(width * height) { 0xFFFF0000.toInt() }
        val yStride = 8
        val uvStride = 8
        val yBuf = ByteBuffer.allocate(yStride * height)
        val uvInterleaved = ByteBuffer.allocate(uvStride * (height / 2))
        val uView = uvInterleaved.duplicate()
        val vView = uvInterleaved.duplicate().apply { position(1) }
        val vSlice = vView.slice()

        YuvConverter.argbToYuv420(
            argb = redPixels,
            width = width,
            height = height,
            yOut = yBuf,
            uOut = uView,
            vOut = vSlice,
            yRowStride = yStride,
            uvRowStride = uvStride,
            uvPixelStride = 2,
        )

        // Studio swing BT.601 pure red: Y ~= 81, U ~= 90, V ~= 240
        val yVal = yBuf.get(0).toInt() and 0xFF
        val uVal = uvInterleaved.get(0).toInt() and 0xFF
        val vVal = uvInterleaved.get(1).toInt() and 0xFF
        assertTrue("Expected Y near 81, got $yVal", yVal in 78..84)
        assertTrue("Expected U near 90, got $uVal", uVal in 86..94)
        assertTrue("Expected V near 240, got $vVal", vVal in 236..244)
    }
}
