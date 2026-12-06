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

        val blackPixels = IntArray(width * height) { 0xFF000000.toInt() }
        YuvConverter.argbToYuv420(
            argb = blackPixels,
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
            assertEquals(16, yBuf.get(i).toInt() and 0xFF)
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

        // Studio swing BT.601 pure red: Y ~= 81, U ~= 90, V ~= 240 across all rows/columns.
        for (y in 0 until height) {
            for (x in 0 until width) {
                val yVal = yBuf.get(y * yStride + x).toInt() and 0xFF
                assertTrue("Expected Y near 81 at ($x,$y), got $yVal", yVal in 78..84)
            }
            for (padX in width until yStride) {
                assertEquals(0, yBuf.get(y * yStride + padX).toInt() and 0xFF)
            }
        }
        for (cx in 0 until width / 2) {
            val uVal = uvInterleaved.get(cx * 2).toInt() and 0xFF
            val vVal = uvInterleaved.get(cx * 2 + 1).toInt() and 0xFF
            assertTrue("Expected U near 90 at col $cx, got $uVal", uVal in 86..94)
            assertTrue("Expected V near 240 at col $cx, got $vVal", vVal in 236..244)
        }
        for (padByte in width until uvStride) {
            assertEquals(0, uvInterleaved.get(padByte).toInt() and 0xFF)
        }
    }
}
