// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {

    @Test
    fun gifEncoder_producesValidMultiFrameGifDecodableByImageIO() {
        val width = 48
        val height = 36
        val frame1 =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                (0xFF shl 24) or ((x * 5) shl 16) or ((y * 7) shl 8) or 0x40
            }
        val frame2 =
            IntArray(width * height) { i ->
                val x = i % width
                val y = i / width
                (0xFF shl 24) or (0x20 shl 16) or ((x * 5) shl 8) or (y * 7)
            }
        val frame3 = IntArray(width * height) { 0xFF10A0F0.toInt() }

        val out = ByteArrayOutputStream()
        val encoder = GifEncoder(out, width, height, loopCount = 0)
        encoder.addFrame(frame1, width, height, delayMs = 80, dither = true)
        encoder.addFrame(frame2, width, height, delayMs = 80, dither = false)
        encoder.addFrame(frame3, width, height, delayMs = 120, dither = false)
        encoder.finish()

        val bytes = out.toByteArray()
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))

        val readers = ImageIO.getImageReadersByFormatName("gif")
        assertTrue(readers.hasNext())
        val reader = readers.next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
                reader.input = stream
                assertEquals(3, reader.getNumImages(true))

                val img0 = reader.read(0)
                val img1 = reader.read(1)
                val img2 = reader.read(2)
                assertEquals(width, img0.width)
                assertEquals(height, img0.height)
                assertEquals(width, img1.width)
                assertEquals(width, img2.width)

                // Verify solid frame 3 color accuracy within exact 24-bit RGB.
                val centerRgb = img2.getRGB(width / 2, height / 2) and 0x00FFFFFF
                assertEquals(0x10A0F0, centerRgb)
            }
        } finally {
            reader.dispose()
        }
    }

    @Test
    fun gifEncoder_omitsNetscapeExtensionWhenLoopCountIsOne() {
        val out = ByteArrayOutputStream()
        val encoder = GifEncoder(out, 4, 4, loopCount = 1)
        encoder.addFrame(IntArray(16) { 0xFFFF0000.toInt() }, 4, 4, delayMs = 50, dither = false)
        encoder.finish()

        val text = String(out.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(!text.contains("NETSCAPE2.0"))
    }

    @Test
    fun encodeFrameBytesAndWriteEncodedFrame_producesDecodableGif() {
        val width = 32
        val height = 24
        val scratch = GifFrameScratch()
        val f0 =
            GifEncoder.encodeFrameBytes(
                argb = IntArray(width * height) { 0xFFCC3311.toInt() },
                width = width,
                height = height,
                delayMs = 50,
                dither = false,
                scratch = scratch,
            )
        val f1 =
            GifEncoder.encodeFrameBytes(
                argb = IntArray(width * height) { 0xFF1133CC.toInt() },
                width = width,
                height = height,
                delayMs = 50,
                dither = true,
                scratch = scratch,
            )

        val out = ByteArrayOutputStream()
        GifEncoder(out, width, height, loopCount = 0).use { encoder ->
            encoder.writeEncodedFrame(f0)
            encoder.writeEncodedFrame(f1)
        }

        val reader = ImageIO.getImageReadersByFormatName("gif").next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(out.toByteArray())).use { stream ->
                reader.input = stream
                assertEquals(2, reader.getNumImages(true))
                assertEquals(0xCC3311, reader.read(0).getRGB(4, 4) and 0x00FFFFFF)
            }
        } finally {
            reader.dispose()
        }
    }
}
