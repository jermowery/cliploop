// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webp

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.io.writeAscii
import dev.mowery.cliploop.conversion.io.writeInt32Le
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebpAnimMuxerTest {

    private fun buildSingleFrameWebp(chunks: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArraySink()
        body.writeAscii("WEBP")
        for ((tag, payload) in chunks) {
            body.writeAscii(tag)
            body.writeInt32Le(payload.size)
            body.writeBytes(payload)
            if ((payload.size and 1) != 0) body.writeByte(0)
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArraySink()
        out.writeAscii("RIFF")
        out.writeInt32Le(bodyBytes.size)
        out.writeBytes(bodyBytes)
        return out.toByteArray()
    }

    private fun readInt32Le(
        b: ByteArray,
        off: Int,
    ): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    @Test
    fun extractAndMux_lossyVp8WithOddChunkPayload_producesValidRiffStructure() {
        // Odd-length VP8 payload (5 bytes) tests RIFF even-byte padding.
        val vp8Payload = byteArrayOf(0x30, 0x01, 0x00, 0x9D.toByte(), 0x01)
        val singleFrame = buildSingleFrameWebp(listOf("VP8 " to vp8Payload))

        val extracted = WebpAnimMuxer.extractFrameBitstream(singleFrame)
        assertFalse(extracted.hasAlpha)
        assertEquals(8 + 5 + 1, extracted.rawChunks.size) // padded to even

        val out = ByteArraySink()
        WebpAnimMuxer.mux(
            canvasWidth = 320,
            canvasHeight = 240,
            loopCount = 0,
            frames =
                listOf(
                    WebpAnimFrame(extracted, durationMs = 67),
                    WebpAnimFrame(extracted, durationMs = 67),
                ),
            output = out,
        )
        val animBytes = out.toByteArray()

        assertEquals("RIFF", animBytes.decodeToString(0, 4))
        assertEquals(animBytes.size - 8, readInt32Le(animBytes, 4))
        assertEquals("WEBP", animBytes.decodeToString(8, 12))
        assertEquals("VP8X", animBytes.decodeToString(12, 16))
        assertEquals(10, readInt32Le(animBytes, 16))
        assertEquals(0x02, animBytes[20].toInt() and 0xFF) // Animation bit only

        // Canvas dimensions stored as (dim - 1) 24-bit LE
        val wMinus1 =
            (animBytes[24].toInt() and 0xFF) or
                ((animBytes[25].toInt() and 0xFF) shl 8) or
                ((animBytes[26].toInt() and 0xFF) shl 16)
        val hMinus1 =
            (animBytes[27].toInt() and 0xFF) or
                ((animBytes[28].toInt() and 0xFF) shl 8) or
                ((animBytes[29].toInt() and 0xFF) shl 16)
        assertEquals(319, wMinus1)
        assertEquals(239, hMinus1)

        assertEquals("ANIM", animBytes.decodeToString(30, 34))
        assertEquals("ANMF", animBytes.decodeToString(44, 48))
        // Check ANMF duration (67 ms) and no-blend flag (0x02)
        val anmfDuration =
            (animBytes[64].toInt() and 0xFF) or
                ((animBytes[65].toInt() and 0xFF) shl 8) or
                ((animBytes[66].toInt() and 0xFF) shl 16)
        assertEquals(67, anmfDuration)
        assertEquals(0x02, animBytes[67].toInt() and 0xFF)
        assertContentEquals(
            extracted.rawChunks,
            animBytes.copyOfRange(68, 68 + extracted.rawChunks.size),
        )
    }

    @Test
    fun extractAndMux_losslessVp8lWithVp8x_setsAlphaFlag() {
        val vp8xPayload = ByteArray(10).apply { this[0] = 0x10 }
        val vp8lPayload = byteArrayOf(0x2F, 0x01, 0x02, 0x03)
        val singleFrame = buildSingleFrameWebp(listOf("VP8X" to vp8xPayload, "VP8L" to vp8lPayload))

        val extracted = WebpAnimMuxer.extractFrameBitstream(singleFrame)
        assertTrue(extracted.hasAlpha)

        val out = ByteArraySink()
        WebpAnimMuxer.mux(
            64,
            64,
            loopCount = 2,
            frames = listOf(WebpAnimFrame(extracted, 100)),
            output = out,
        )
        val anim = out.toByteArray()
        assertEquals(0x12, anim[20].toInt() and 0xFF) // Animation (0x02) + Alpha (0x10)
    }

    @Test
    fun extractFrameBitstream_rejectsNonWebpData() {
        assertFailsWith<IllegalArgumentException> {
            WebpAnimMuxer.extractFrameBitstream("NOT_A_WEBP_FILE_AT_ALL".encodeToByteArray())
        }
    }

    @Test
    fun extractFrameBitstream_rejectsIntMaxValueChunkSizeWithoutOverflow() {
        val crafted = ByteArraySink(20)
        crafted.writeAscii("RIFF")
        crafted.writeInt32Le(12)
        crafted.writeAscii("WEBP")
        crafted.writeAscii("VP8 ")
        crafted.writeInt32Le(Int.MAX_VALUE)

        assertFailsWith<IllegalArgumentException> {
            WebpAnimMuxer.extractFrameBitstream(crafted.toByteArray())
        }
    }
}
