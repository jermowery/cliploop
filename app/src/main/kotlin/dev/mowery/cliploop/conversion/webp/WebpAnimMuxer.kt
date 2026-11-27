// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webp

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Bitstream chunks extracted from a single-frame WebP RIFF container.
 * [rawChunks] contains one or more complete RIFF chunks (`ALPH` optional + `VP8 ` or `VP8L`),
 * each already padded to an even byte boundary per RIFF specification.
 */
class ExtractedWebpFrame(
    val rawChunks: ByteArray,
    val hasAlpha: Boolean,
)

/** A single frame to be muxed into an animated WebP container. */
class WebpAnimFrame(
    val bitstream: ExtractedWebpFrame,
    val durationMs: Int,
)

/**
 * Pure Kotlin RFC 9649 Animated WebP RIFF muxer.
 * Combines single-frame WebP bitstreams (`VP8 `, `VP8L`, or `VP8X` + `ALPH` + `VP8 `/`VP8L`)
 * into a standards-compliant animated WebP file (`VP8X` + `ANIM` + `ANMF...`).
 */
object WebpAnimMuxer {

    private val RIFF_MAGIC = byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte())
    private val WEBP_MAGIC = byteArrayOf('W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte())

    /**
     * Parses a single-frame WebP RIFF byte array and returns its frame payload chunks
     * (`ALPH` if present + `VP8 ` or `VP8L`) ready for insertion inside an `ANMF` chunk.
     */
    fun extractFrameBitstream(singleFrameWebp: ByteArray): ExtractedWebpFrame {
        require(singleFrameWebp.size >= 20) { "WebP data too short: ${singleFrameWebp.size} bytes" }
        require(matchesAscii(singleFrameWebp, 0, "RIFF") && matchesAscii(singleFrameWebp, 8, "WEBP")) {
            "Invalid WebP RIFF header"
        }

        val out = ByteArrayOutputStream(singleFrameWebp.size)
        var offset = 12
        var hasImageChunk = false
        var hasAlpha = false

        while (offset + 8 <= singleFrameWebp.size) {
            val fourCc = String(singleFrameWebp, offset, 4, Charsets.US_ASCII)
            val chunkSize = readInt32Le(singleFrameWebp, offset + 4)
            require(chunkSize >= 0) { "Negative RIFF chunk size in $fourCc" }

            val payloadStart = offset + 8
            val payloadEnd = payloadStart + chunkSize
            require(payloadEnd <= singleFrameWebp.size) {
                "Truncated RIFF chunk $fourCc: expected $payloadEnd <= ${singleFrameWebp.size}"
            }

            when (fourCc) {
                "VP8X" -> {
                    if (chunkSize >= 1) {
                        val flags = singleFrameWebp[payloadStart].toInt() and 0xFF
                        if ((flags and 0x10) != 0) hasAlpha = true
                    }
                }

                "ALPH" -> {
                    hasAlpha = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadStart, chunkSize)
                }

                "VP8 " -> {
                    hasImageChunk = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadStart, chunkSize)
                }

                "VP8L" -> {
                    hasAlpha = true
                    hasImageChunk = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadStart, chunkSize)
                }
            }

            val paddedSize = chunkSize + (chunkSize and 1)
            offset = payloadStart + paddedSize
        }

        require(hasImageChunk) { "No VP8 or VP8L bitstream chunk found in WebP frame" }
        return ExtractedWebpFrame(rawChunks = out.toByteArray(), hasAlpha = hasAlpha)
    }

    /**
     * Writes an RFC 9649 animated WebP container to [output].
     * [loopCount] `0` means infinite looping.
     */
    fun mux(
        canvasWidth: Int,
        canvasHeight: Int,
        loopCount: Int,
        frames: List<WebpAnimFrame>,
        output: OutputStream,
    ) {
        require(canvasWidth in 1..16_777_216 && canvasHeight in 1..16_777_216) {
            "Invalid WebP canvas size: ${canvasWidth}x$canvasHeight"
        }
        require(frames.isNotEmpty()) { "At least one frame is required for animated WebP" }
        require(loopCount >= 0) { "loopCount must be >= 0: $loopCount" }

        val hasAlpha = frames.any { it.bitstream.hasAlpha }
        val vp8xChunkTotal = 8 + 10
        val animChunkTotal = 8 + 6
        var anmfTotalBytes = 0L
        for (frame in frames) {
            val payloadSize = 16 + frame.bitstream.rawChunks.size
            val paddedPayload = payloadSize + (payloadSize and 1)
            anmfTotalBytes += 8L + paddedPayload.toLong()
        }

        val riffSize = 4L + vp8xChunkTotal + animChunkTotal + anmfTotalBytes
        require(riffSize <= Int.MAX_VALUE) { "Animated WebP exceeds RIFF 2 GiB limit" }

        output.write(RIFF_MAGIC)
        writeInt32Le(output, riffSize.toInt())
        output.write(WEBP_MAGIC)

        // VP8X extended header (10-byte payload)
        output.write("VP8X".toByteArray(Charsets.US_ASCII))
        writeInt32Le(output, 10)
        val vp8xFlags = 0x02 or (if (hasAlpha) 0x10 else 0x00) // Animation bit (+ Alpha bit if needed)
        output.write(vp8xFlags)
        output.write(0)
        output.write(0)
        output.write(0)
        writeInt24Le(output, canvasWidth - 1)
        writeInt24Le(output, canvasHeight - 1)

        // ANIM chunk (6-byte payload: 4-byte BGRA background + 2-byte loop count)
        output.write("ANIM".toByteArray(Charsets.US_ASCII))
        writeInt32Le(output, 6)
        writeInt32Le(output, 0) // Transparent/black canvas background
        writeInt16Le(output, loopCount.coerceIn(0, 65535))

        // ANMF chunks
        val anmfTag = "ANMF".toByteArray(Charsets.US_ASCII)
        for (frame in frames) {
            val payloadSize = 16 + frame.bitstream.rawChunks.size
            output.write(anmfTag)
            writeInt32Le(output, payloadSize)

            // Frame X/Y offset (divided by 2) = (0, 0)
            writeInt24Le(output, 0)
            writeInt24Le(output, 0)
            // Frame Width - 1, Height - 1
            writeInt24Le(output, canvasWidth - 1)
            writeInt24Le(output, canvasHeight - 1)
            // Frame Duration in ms (clamped to 24-bit positive)
            writeInt24Le(output, frame.durationMs.coerceIn(1, 0xFFFFFF))
            // Flags: bit 1 (0x02) = do not blend, bit 0 (0x00) = do not dispose
            output.write(0x02)

            output.write(frame.bitstream.rawChunks)
            if ((payloadSize and 1) != 0) {
                output.write(0)
            }
        }

        output.flush()
    }

    private fun writeRiffChunk(
        out: ByteArrayOutputStream,
        fourCc: String,
        source: ByteArray,
        payloadOffset: Int,
        payloadLength: Int,
    ) {
        out.write(fourCc.toByteArray(Charsets.US_ASCII))
        writeInt32Le(out, payloadLength)
        out.write(source, payloadOffset, payloadLength)
        if ((payloadLength and 1) != 0) {
            out.write(0)
        }
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, ascii: String): Boolean {
        if (offset + ascii.length > bytes.size) return false
        for (i in ascii.indices) {
            if (bytes[offset + i].toInt() != ascii[i].code) return false
        }
        return true
    }

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun writeInt16Le(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeInt24Le(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
    }

    private fun writeInt32Le(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
