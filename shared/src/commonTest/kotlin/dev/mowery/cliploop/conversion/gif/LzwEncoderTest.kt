// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.io.ByteArraySink
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LzwEncoderTest {

    private class LsbBitReader(private val bytes: ByteArray) {
        private var bitPos = 0

        fun hasBits(width: Int): Boolean = bitPos + width <= bytes.size * 8

        fun readCode(width: Int): Int {
            var code = 0
            for (b in 0 until width) {
                val bit = (bytes[bitPos ushr 3].toInt() ushr (bitPos and 7)) and 1
                code = code or (bit shl b)
                bitPos++
            }
            return code
        }
    }

    private fun unpackSubBlocks(encoded: ByteArray): ByteArray {
        val payload = ByteArraySink(encoded.size)
        var pos = 1
        while (pos < encoded.size) {
            val len = encoded[pos++].toInt() and 0xFF
            if (len == 0) break
            payload.writeBytes(encoded, pos, len)
            pos += len
        }
        return payload.toByteArray()
    }

    private fun decodeGifLzw(encoded: ByteArray): ByteArray {
        val minCodeSize = encoded[0].toInt() and 0xFF
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        val reader = LsbBitReader(unpackSubBlocks(encoded))
        val dict =
            Array<ByteArray?>(4096) { if (it < clearCode) byteArrayOf(it.toByte()) else null }

        var codeSize = minCodeSize + 1
        var nextCode = eoiCode + 1
        var prev: ByteArray? = null
        val out = ByteArraySink()

        while (reader.hasBits(codeSize)) {
            val code = reader.readCode(codeSize)
            if (code == eoiCode) break
            if (code == clearCode) {
                for (i in clearCode until 4096) dict[i] = null
                codeSize = minCodeSize + 1
                nextCode = eoiCode + 1
                prev = null
            } else {
                val p = prev
                val entry = dict[code] ?: (requireNotNull(p) + byteArrayOf(p[0]))
                out.writeBytes(entry)
                if (p != null && nextCode <= 4095) {
                    dict[nextCode++] = p + byteArrayOf(entry[0])
                    if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                }
                prev = entry
            }
        }
        return out.toByteArray()
    }

    @Test
    fun encode_writesMinCodeSizeAndTerminatorSubBlockAndRoundTrips() {
        val input = ByteArray(1024) { (it % 4).toByte() }
        val out = ByteArraySink()
        LzwEncoder.encode(input, minCodeSize = 8, output = out)
        val encoded = out.toByteArray()

        assertEquals(8, encoded[0].toInt() and 0xFF)
        assertEquals(0, encoded.last().toInt() and 0xFF)
        assertTrue(
            encoded.size < input.size,
            "Expected repetitive data to compress smaller than input",
        )
        assertContentEquals(input, decodeGifLzw(encoded))
    }

    @Test
    fun encode_handlesHighEntropyExceeding12BitDictionaryLosslessly() {
        // Large pseudo-random input forces multiple clear-code resets (> 4095 dictionary codes).
        val input = ByteArray(40_000) { i -> ((i * 73 + (i ushr 5) * 19) and 0xFF).toByte() }
        val out = ByteArraySink()
        LzwEncoder.encode(input, minCodeSize = 8, output = out)
        val encoded = out.toByteArray()

        assertEquals(8, encoded[0].toInt() and 0xFF)
        assertEquals(0, encoded.last().toInt() and 0xFF)
        var pos = 1
        while (pos < encoded.size) {
            val blockLen = encoded[pos].toInt() and 0xFF
            pos++
            if (blockLen == 0) break
            pos += blockLen
        }
        assertEquals(encoded.size, pos)
        assertContentEquals(input, decodeGifLzw(encoded))
    }

    @Test
    fun encode_roundTripsAcrossSmallerMinCodeSizesAndEmptyInput() {
        val smallPaletteInput = ByteArray(2_000) { i -> ((i * 7 + (i ushr 3)) and 0x0F).toByte() }
        val out4 = ByteArraySink()
        LzwEncoder.encode(smallPaletteInput, minCodeSize = 4, output = out4)
        assertContentEquals(smallPaletteInput, decodeGifLzw(out4.toByteArray()))

        val tinyPaletteInput = ByteArray(600) { i -> (i and 0x03).toByte() }
        val out2 = ByteArraySink()
        LzwEncoder.encode(tinyPaletteInput, minCodeSize = 2, output = out2)
        assertContentEquals(tinyPaletteInput, decodeGifLzw(out2.toByteArray()))

        val emptyOut = ByteArraySink()
        LzwEncoder.encode(ByteArray(0), minCodeSize = 8, output = emptyOut)
        assertContentEquals(ByteArray(0), decodeGifLzw(emptyOut.toByteArray()))
    }
}
