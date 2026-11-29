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

    @Test
    fun yuv420ToScaledArgb_handlesCropAndAllFourRotationsCorrectly() {
        // 4x4 buffer with 2x2 valid crop at (2, 2): top-left is bright, bottom-right is dark.
        val yStride = 6
        val uvStride = 4
        val yPlane = ByteArray(yStride * 4)
        // Populate 2x2 crop starting at (cropLeft=2, cropTop=2):
        // (2,2)=200 (TL), (3,2)=160 (TR), (2,3)=100 (BL), (3,3)=40 (BR)
        yPlane[2 * yStride + 2] = 200.toByte()
        yPlane[2 * yStride + 3] = 160.toByte()
        yPlane[3 * yStride + 2] = 100.toByte()
        yPlane[3 * yStride + 3] = 40.toByte()

        val uPlane = ByteArray(uvStride * 2) { 128.toByte() }
        val vPlane = ByteArray(uvStride * 2) { 128.toByte() }

        fun topLeftLuma(rotation: Int): Int {
            val planes =
                Yuv420Planes(
                    y = yPlane,
                    u = uPlane,
                    v = vPlane,
                    yRowStride = yStride,
                    uvRowStride = uvStride,
                    uvPixelStride = 1,
                    geometry = YuvGeometry(2, 2, 2, 2, rotation),
                )
            val out = IntArray(4)
            YuvConverter.yuv420ToScaledArgb(
                planes,
                targetWidth = 2,
                targetHeight = 2,
                outArgb = out,
            )
            return out[0] and 0xFF
        }

        val l0 = topLeftLuma(0) // comes from (2,2) -> 200
        val l90 = topLeftLuma(90) // comes from (2,3) -> 100
        val l180 = topLeftLuma(180) // comes from (3,3) -> 40
        val l270 = topLeftLuma(270) // comes from (3,2) -> 160

        assertTrue(
            "rot 0 expected > rot 270 > rot 90 > rot 180",
            l0 > l270 && l270 > l90 && l90 > l180,
        )
    }

    @Test
    fun scaleRotateYuv420_scalesAndRotatesDirectlyIntoTargetBuffers() {
        val y = ByteArray(4 * 4) { idx -> (40 + idx * 10).toByte() }
        val u = ByteArray(4 * 2) { 90.toByte() }
        val v = ByteArray(4 * 2) { 210.toByte() }
        val planes =
            Yuv420Planes(
                y = y,
                u = u,
                v = v,
                yRowStride = 4,
                uvRowStride = 4,
                uvPixelStride = 2,
                geometry = YuvGeometry(0, 0, 4, 4, rotationDegrees = 90),
            )
        val outY = ByteBuffer.allocate(2 * 2)
        val outU = ByteBuffer.allocate(1)
        val outV = ByteBuffer.allocate(1)

        YuvConverter.scaleRotateYuv420(
            planes = planes,
            targetWidth = 2,
            targetHeight = 2,
            target =
                YuvOutputTarget(
                    outY,
                    outU,
                    outV,
                    yRowStride = 2,
                    uvRowStride = 1,
                    uvPixelStride = 1,
                ),
        )

        assertEquals(90, outU.get(0).toInt() and 0xFF)
        assertEquals(210, outV.get(0).toInt() and 0xFF)
        // Bottom-left of source rotated 90 deg CW lands at top-left.
        assertTrue((outY.get(0).toInt() and 0xFF) > (outY.get(1).toInt() and 0xFF))
    }

    @Test
    fun yuv420ToScaledArgb_fast2x2MatchesGeneralPathAcrossSpecsAndEvenCrops() {
        val w = 8
        val h = 8
        val y = ByteArray(w * h) { i -> (32 + (i * 3) % 180).toByte() }
        val u = ByteArray((w / 2) * (h / 2) * 2) { i -> (90 + (i * 5) % 80).toByte() }
        val v = ByteArray((w / 2) * (h / 2) * 2) { i -> (110 + (i * 7) % 80).toByte() }
        val fastOut = IntArray(4 * 4)
        val generalOut = IntArray(4 * 4)

        val fastPlanes =
            Yuv420Planes(
                y = y,
                u = u,
                v = v,
                yRowStride = w,
                uvRowStride = w,
                uvPixelStride = 2,
                geometry = YuvGeometry(2, 2, 4, 4, rotationDegrees = 0),
                colorSpec = YuvColorSpec(isBt709 = true, isFullRange = false),
            )
        // 360 degrees bypasses nothing mathematically, whereas scaled size with 180->180 or
        // copying cropped region into a 4x4 odd-offset planes buffer uses the general loop.
        val oddY = ByteArray(10 * 10)
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                oddY[(row + 1) * 10 + (col + 1)] = y[(row + 2) * w + (col + 2)]
            }
        }
        val oddU = ByteArray(5 * 5)
        val oddV = ByteArray(5 * 5)
        for (row in 0 until 2) {
            for (col in 0 until 2) {
                val srcUv = ((row + 1) * (w / 2) + (col + 1)) * 2
                oddU[row * 5 + col] = u[srcUv]
                oddV[row * 5 + col] = v[srcUv]
            }
        }
        val generalPlanes =
            Yuv420Planes(
                y = oddY,
                u = oddU,
                v = oddV,
                yRowStride = 10,
                uvRowStride = 5,
                uvPixelStride = 1,
                geometry = YuvGeometry(1, 1, 4, 4, rotationDegrees = 0),
                colorSpec = YuvColorSpec(isBt709 = true, isFullRange = false),
            )

        YuvConverter.yuv420ToScaledArgb(fastPlanes, 4, 4, fastOut)
        YuvConverter.yuv420ToScaledArgb(generalPlanes, 4, 4, generalOut)

        // Compare top-left pixels in each 2x2 chroma cell where odd crop origin aligns cleanly.
        assertEquals(generalOut[0], fastOut[0])
        assertEquals(generalOut[2], fastOut[2])
        assertEquals(generalOut[8], fastOut[8])
        assertEquals(generalOut[10], fastOut[10])
    }
}
