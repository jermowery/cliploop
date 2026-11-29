// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LzwEncoderTest {

    @Test
    fun encode_writesMinCodeSizeAndTerminatorSubBlock() {
        val input = ByteArray(1024) { (it % 4).toByte() }
        val out = ByteArrayOutputStream()
        LzwEncoder.encode(input, minCodeSize = 8, output = out)
        val encoded = out.toByteArray()

        assertEquals(8, encoded[0].toInt() and 0xFF)
        assertEquals(0, encoded.last().toInt() and 0xFF)
        assertTrue(
            "Expected repetitive data to compress smaller than input",
            encoded.size < input.size,
        )
    }

    @Test
    fun encode_handlesHighEntropyExceeding12BitDictionary() {
        // Large pseudo-random input forces multiple clear-code resets (> 4095 dictionary codes).
        val input = ByteArray(40_000) { i -> ((i * 73 + (i ushr 5) * 19) and 0xFF).toByte() }
        val out = ByteArrayOutputStream()
        LzwEncoder.encode(input, minCodeSize = 8, output = out)
        val encoded = out.toByteArray()

        assertEquals(8, encoded[0].toInt() and 0xFF)
        assertEquals(0, encoded.last().toInt() and 0xFF)
        // Walk sub-block framing to ensure exact sub-block structure up to terminator.
        var pos = 1
        while (pos < encoded.size) {
            val blockLen = encoded[pos].toInt() and 0xFF
            pos++
            if (blockLen == 0) break
            pos += blockLen
        }
        assertEquals(encoded.size, pos)
    }

    @Test
    fun encodeToBuffer_reusesScratchMatchesStreamOutputAndHandlesEdgeSizes() {
        val scratch = LzwScratch()
        val fastBuf = FastByteBuffer(64)
        val inputSmall = ByteArray(600) { (it % 3).toByte() }

        LzwEncoder.encodeToBuffer(inputSmall, inputSmall.size, minCodeSize = 2, fastBuf, scratch)
        val streamOut = ByteArrayOutputStream()
        LzwEncoder.encode(inputSmall, minCodeSize = 2, output = streamOut)
        assertArrayEquals(streamOut.toByteArray(), fastBuf.toByteArray())

        fastBuf.reset()
        LzwEncoder.encodeToBuffer(ByteArray(0), pixelCount = 0, minCodeSize = 8, fastBuf, scratch)
        val emptyBytes = fastBuf.toByteArray()
        assertEquals(8, emptyBytes[0].toInt() and 0xFF)
        assertEquals(0, emptyBytes.last().toInt() and 0xFF)
        assertTrue(emptyBytes.size >= 5)
    }
}
