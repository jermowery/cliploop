// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.io.asByteSink
import dev.mowery.cliploop.conversion.util.GeometryUtils
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GifEncoderJvmTest {

    private fun assertRgbSamplesClose(
        expectedPixels: IntArray,
        decoded: BufferedImage,
        width: Int,
        maxChannelDiff: Int,
    ) {
        for ((px, py) in listOf(0 to 0, 12 to 8, 30 to 20, 47 to 35)) {
            val exp = expectedPixels[py * width + px]
            val act = decoded.getRGB(px, py)
            assertTrue(
                abs(((exp ushr 16) and 0xFF) - ((act ushr 16) and 0xFF)) <= maxChannelDiff,
                "Red mismatch at ($px,$py)",
            )
            assertTrue(
                abs(((exp ushr 8) and 0xFF) - ((act ushr 8) and 0xFF)) <= maxChannelDiff,
                "Green mismatch at ($px,$py)",
            )
            assertTrue(
                abs((exp and 0xFF) - (act and 0xFF)) <= maxChannelDiff,
                "Blue mismatch at ($px,$py)",
            )
        }
    }

    @Test
    fun gifEncoder_producesValidMultiFrameGifDecodableByImageIO() {
        val width = 48
        val height = 36
        val frame1 =
            IntArray(width * height) { i ->
                (0xFF shl 24) or (((i % width) * 5) shl 16) or (((i / width) * 7) shl 8) or 0x40
            }
        val frame2 =
            IntArray(width * height) { i ->
                (0xFF shl 24) or (0x20 shl 16) or (((i % width) * 5) shl 8) or ((i / width) * 7)
            }
        val frame3 = IntArray(width * height) { 0xFF10A0F0.toInt() }

        val out = ByteArrayOutputStream()
        val encoder = GifEncoder(out.asByteSink(), width, height, loopCount = 0)
        encoder.addFrame(frame1, width, height, delayMs = 80, dither = true)
        encoder.addFrame(frame2, width, height, delayMs = 80, dither = false)
        encoder.addFrame(frame3, width, height, delayMs = 120, dither = false)
        encoder.finish()

        val readers = ImageIO.getImageReadersByFormatName("gif")
        assertTrue(readers.hasNext())
        val reader = readers.next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(out.toByteArray())).use { stream ->
                reader.input = stream
                assertEquals(3, reader.getNumImages(true))
                val img0 = reader.read(0)
                val img1 = reader.read(1)
                val img2 = reader.read(2)
                assertEquals(width, img0.width)
                assertEquals(height, img0.height)
                assertRgbSamplesClose(frame1, img0, width, maxChannelDiff = 32)
                assertRgbSamplesClose(frame2, img1, width, maxChannelDiff = 24)
                assertEquals(0x10A0F0, img2.getRGB(width / 2, height / 2) and 0x00FFFFFF)
            }
        } finally {
            reader.dispose()
        }
    }

    @Test
    fun gifEncoder_imageIoReadsCumulativeGceDelaysMatchingClipDuration() {
        val width = 4
        val height = 4
        val delaysMs = GeometryUtils.computeGifFrameDelaysMs(1_000L, frameCount = 15)
        val frame = IntArray(width * height) { 0xFF336699.toInt() }
        val out = ByteArrayOutputStream()
        GifEncoder(out.asByteSink(), width, height, loopCount = 0).use { encoder ->
            delaysMs.forEach { delayMs ->
                encoder.addFrame(frame, width, height, delayMs = delayMs, dither = false)
            }
        }

        val reader = ImageIO.getImageReadersByFormatName("gif").next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(out.toByteArray())).use { stream ->
                reader.input = stream
                assertEquals(delaysMs.size, reader.getNumImages(true))
                var totalCs = 0
                for (i in delaysMs.indices) {
                    val meta = reader.getImageMetadata(i)
                    val root = meta.getAsTree(meta.nativeMetadataFormatName) as IIOMetadataNode
                    val nodes = root.getElementsByTagName("GraphicControlExtension")
                    val gce = nodes.item(0) as IIOMetadataNode
                    val cs = gce.getAttribute("delayTime").toInt()
                    assertEquals(delaysMs[i] / 10, cs)
                    totalCs += cs
                }
                assertEquals(100, totalCs)
            }
        } finally {
            reader.dispose()
        }
    }
}
