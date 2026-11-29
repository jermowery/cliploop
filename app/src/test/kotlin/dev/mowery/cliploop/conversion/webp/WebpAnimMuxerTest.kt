// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webp

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebpAnimMuxerTest {

    private fun buildSingleFrameWebp(chunks: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        for ((tag, payload) in chunks) {
            body.write(tag.toByteArray(Charsets.US_ASCII))
            body.write(int32Le(payload.size))
            body.write(payload)
            if ((payload.size and 1) != 0) body.write(0)
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(int32Le(bodyBytes.size))
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun int32Le(v: Int): ByteArray =
        byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte(),
        )

    private fun readInt32Le(b: ByteArray, off: Int): Int =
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

        val out = ByteArrayOutputStream()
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

        assertEquals("RIFF", String(animBytes, 0, 4, Charsets.US_ASCII))
        assertEquals(animBytes.size - 8, readInt32Le(animBytes, 4))
        assertEquals("WEBP", String(animBytes, 8, 4, Charsets.US_ASCII))
        assertEquals("VP8X", String(animBytes, 12, 4, Charsets.US_ASCII))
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

        assertEquals("ANIM", String(animBytes, 30, 4, Charsets.US_ASCII))
        assertEquals("ANMF", String(animBytes, 44, 4, Charsets.US_ASCII))
        // Check ANMF duration (67 ms) and no-blend flag (0x02)
        val anmfDuration =
            (animBytes[64].toInt() and 0xFF) or
                ((animBytes[65].toInt() and 0xFF) shl 8) or
                ((animBytes[66].toInt() and 0xFF) shl 16)
        assertEquals(67, anmfDuration)
        assertEquals(0x02, animBytes[67].toInt() and 0xFF)
        assertArrayEquals(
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

        val out = ByteArrayOutputStream()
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

    @Test(expected = IllegalArgumentException::class)
    fun extractFrameBitstream_rejectsNonWebpData() {
        WebpAnimMuxer.extractFrameBitstream("NOT_A_WEBP_FILE_AT_ALL".toByteArray())
    }
}
