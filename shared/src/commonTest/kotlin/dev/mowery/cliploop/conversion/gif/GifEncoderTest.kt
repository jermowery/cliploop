// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.util.GeometryUtils
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GifEncoderTest {

    @Test
    fun gifEncoder_producesValidMultiFrameGif89aByteStream() {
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

        val out = ByteArraySink()
        val encoder = GifEncoder(out, width, height, loopCount = 0)
        encoder.addFrame(frame1, width, height, delayMs = 80, dither = true)
        encoder.addFrame(frame2, width, height, delayMs = 80, dither = false)
        encoder.addFrame(frame3, width, height, delayMs = 120, dither = false)
        encoder.finish()

        val bytes = out.toByteArray()
        assertEquals("GIF89a", bytes.decodeToString(0, 6))
        assertEquals(width, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        assertEquals(height, (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8))
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        assertTrue(bytes.decodeToString().contains("NETSCAPE2.0"))

        val gceDelays = extractGceDelaysCs(bytes)
        assertEquals(listOf(8, 8, 12), gceDelays)
    }

    @Test
    fun gifEncoder_omitsNetscapeExtensionWhenLoopCountIsOne() {
        val out = ByteArraySink()
        val encoder = GifEncoder(out, 4, 4, loopCount = 1)
        encoder.addFrame(IntArray(16) { 0xFFFF0000.toInt() }, 4, 4, delayMs = 50, dither = false)
        encoder.finish()

        val text = out.toByteArray().decodeToString()
        assertFalse(text.contains("NETSCAPE2.0"))
    }

    @Test
    fun gifEncoder_encodesCumulativeGceDelaysMatchingClipDuration() {
        val width = 4
        val height = 4
        val durationMs = 1_000L
        val delaysMs = GeometryUtils.computeGifFrameDelaysMs(durationMs, frameCount = 15)
        val frame = IntArray(width * height) { 0xFF336699.toInt() }
        val out = ByteArraySink()
        GifEncoder(out, width, height, loopCount = 0).use { encoder ->
            delaysMs.forEach { delayMs ->
                encoder.addFrame(frame, width, height, delayMs = delayMs, dither = false)
            }
        }

        val parsedDelaysCs = extractGceDelaysCs(out.toByteArray())
        assertEquals(delaysMs.map { it / 10 }, parsedDelaysCs)
        assertEquals(100, parsedDelaysCs.sum())
    }

    @Test
    fun rgbaToArgb_packsRgbaBytesIntoArgbInts() {
        val rgba =
            byteArrayOf(
                0x11.toByte(),
                0x22.toByte(),
                0x33.toByte(),
                0xFF.toByte(),
                0xAA.toByte(),
                0xBB.toByte(),
                0xCC.toByte(),
                0x80.toByte(),
            )
        val argb = IntArray(2)
        GifEncoder.rgbaToArgb(rgba, argb)

        assertContentEquals(intArrayOf(0xFF112233.toInt(), 0x80AABBCC.toInt()), argb)
    }

    private fun extractGceDelaysCs(bytes: ByteArray): List<Int> {
        val delays = mutableListOf<Int>()
        var pos = 13 // Header (6) + LSD (7)
        while (pos < bytes.size) {
            when (bytes[pos].toInt() and 0xFF) {
                0x21 -> {
                    if ((bytes[pos + 1].toInt() and 0xFF) == 0xF9) {
                        val cs =
                            (bytes[pos + 4].toInt() and 0xFF) or
                                ((bytes[pos + 5].toInt() and 0xFF) shl 8)
                        delays.add(cs)
                    }
                    pos = skipSubBlocks(bytes, pos + 2)
                }
                0x2C -> {
                    val packed = bytes[pos + 9].toInt() and 0xFF
                    val hasLct = (packed and 0x80) != 0
                    val lctSize = if (hasLct) 3 * (1 shl ((packed and 0x07) + 1)) else 0
                    pos = skipSubBlocks(bytes, pos + 10 + lctSize + 1)
                }
                0x3B -> break
                else -> error("Unexpected GIF block introducer at $pos: ${bytes[pos]}")
            }
        }
        return delays
    }

    private fun skipSubBlocks(
        bytes: ByteArray,
        startPos: Int,
    ): Int {
        var pos = startPos
        while (pos < bytes.size) {
            val subLen = bytes[pos].toInt() and 0xFF
            pos++
            if (subLen == 0) break
            pos += subLen
        }
        return pos
    }
}
