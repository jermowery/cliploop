// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webp

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.io.ByteSink
import dev.mowery.cliploop.conversion.io.writeAscii
import dev.mowery.cliploop.conversion.io.writeInt16Le
import dev.mowery.cliploop.conversion.io.writeInt24Le
import dev.mowery.cliploop.conversion.io.writeInt32Le

/**
 * Bitstream chunks extracted from a single-frame WebP RIFF container. [rawChunks] contains one or
 * more complete RIFF chunks (`ALPH` optional + `VP8 ` or `VP8L`), each already padded to an even
 * byte boundary per RIFF specification.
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
 * Pure Kotlin RFC 9649 Animated WebP RIFF muxer. Combines single-frame WebP bitstreams (`VP8 `,
 * `VP8L`, or `VP8X` + `ALPH` + `VP8 `/`VP8L`) into a standards-compliant animated WebP file
 * (`VP8X` + `ANIM` + `ANMF...`).
 */
object WebpAnimMuxer {

    /**
     * Parses a single-frame WebP RIFF byte array and returns its frame payload chunks (`ALPH` if
     * present + `VP8 ` or `VP8L`) ready for insertion inside an `ANMF` chunk.
     */
    fun extractFrameBitstream(singleFrameWebp: ByteArray): ExtractedWebpFrame {
        require(singleFrameWebp.size >= 20) { "WebP data too short: ${singleFrameWebp.size} bytes" }
        require(
            matchesAscii(singleFrameWebp, 0, "RIFF") && matchesAscii(singleFrameWebp, 8, "WEBP")
        ) {
            "Invalid WebP RIFF header"
        }

        val out = ByteArraySink(singleFrameWebp.size)
        val totalSize = singleFrameWebp.size.toLong()
        var offset = 12L
        var hasImageChunk = false
        var hasAlpha = false

        while (offset + 8L <= totalSize) {
            val headerOffset = offset.toInt()
            val fourCc = readAscii(singleFrameWebp, headerOffset, 4)
            val chunkSize = readInt32Le(singleFrameWebp, headerOffset + 4)
            require(chunkSize >= 0) { "Negative RIFF chunk size in $fourCc" }

            val payloadStart = offset + 8L
            val payloadEnd = payloadStart + chunkSize.toLong()
            require(payloadEnd <= totalSize) {
                "Truncated RIFF chunk $fourCc: expected $payloadEnd <= $totalSize"
            }
            val payloadOffset = payloadStart.toInt()

            when (fourCc) {
                "VP8X" -> {
                    if (chunkSize >= 1) {
                        val flags = singleFrameWebp[payloadOffset].toInt() and 0xFF
                        if ((flags and 0x10) != 0) hasAlpha = true
                    }
                }

                "ALPH" -> {
                    hasAlpha = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadOffset, chunkSize)
                }

                "VP8 " -> {
                    hasImageChunk = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadOffset, chunkSize)
                }

                "VP8L" -> {
                    hasAlpha = true
                    hasImageChunk = true
                    writeRiffChunk(out, fourCc, singleFrameWebp, payloadOffset, chunkSize)
                }
            }

            val paddedSize = chunkSize.toLong() + (chunkSize.toLong() and 1L)
            offset = payloadStart + paddedSize
        }

        require(hasImageChunk) { "No VP8 or VP8L bitstream chunk found in WebP frame" }
        return ExtractedWebpFrame(rawChunks = out.toByteArray(), hasAlpha = hasAlpha)
    }

    /**
     * Writes an RFC 9649 animated WebP container to [output]. [loopCount] `0` means infinite
     * looping.
     */
    fun mux(
        canvasWidth: Int,
        canvasHeight: Int,
        loopCount: Int,
        frames: List<WebpAnimFrame>,
        output: ByteSink,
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

        output.writeAscii("RIFF")
        output.writeInt32Le(riffSize.toInt())
        output.writeAscii("WEBP")

        // VP8X extended header (10-byte payload)
        output.writeAscii("VP8X")
        output.writeInt32Le(10)
        val vp8xFlags =
            0x02 or (if (hasAlpha) 0x10 else 0x00) // Animation bit (+ Alpha bit if needed)
        output.writeByte(vp8xFlags)
        output.writeByte(0)
        output.writeByte(0)
        output.writeByte(0)
        output.writeInt24Le(canvasWidth - 1)
        output.writeInt24Le(canvasHeight - 1)

        // ANIM chunk (6-byte payload: 4-byte BGRA background + 2-byte loop count)
        output.writeAscii("ANIM")
        output.writeInt32Le(6)
        output.writeInt32Le(0) // Transparent/black canvas background
        output.writeInt16Le(loopCount.coerceIn(0, 65535))

        // ANMF chunks
        for (frame in frames) {
            val payloadSize = 16 + frame.bitstream.rawChunks.size
            output.writeAscii("ANMF")
            output.writeInt32Le(payloadSize)

            // Frame X/Y offset (divided by 2) = (0, 0)
            output.writeInt24Le(0)
            output.writeInt24Le(0)
            // Frame Width - 1, Height - 1
            output.writeInt24Le(canvasWidth - 1)
            output.writeInt24Le(canvasHeight - 1)
            // Frame Duration in ms (clamped to 24-bit positive)
            output.writeInt24Le(frame.durationMs.coerceIn(1, 0xFFFFFF))
            // Flags: bit 1 (0x02) = do not blend, bit 0 (0x00) = do not dispose
            output.writeByte(0x02)

            output.writeBytes(frame.bitstream.rawChunks)
            if ((payloadSize and 1) != 0) {
                output.writeByte(0)
            }
        }

        output.flush()
    }

    private fun writeRiffChunk(
        out: ByteArraySink,
        fourCc: String,
        source: ByteArray,
        payloadOffset: Int,
        payloadLength: Int,
    ) {
        out.writeAscii(fourCc)
        out.writeInt32Le(payloadLength)
        out.writeBytes(source, payloadOffset, payloadLength)
        if ((payloadLength and 1) != 0) {
            out.writeByte(0)
        }
    }

    private fun readAscii(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            chars[i] = (bytes[offset + i].toInt() and 0xFF).toChar()
        }
        return chars.concatToString()
    }

    private fun matchesAscii(
        bytes: ByteArray,
        offset: Int,
        ascii: String,
    ): Boolean =
        offset + ascii.length <= bytes.size &&
            ascii.indices.all { i -> bytes[offset + i].toInt() == ascii[i].code }

    private fun readInt32Le(
        bytes: ByteArray,
        offset: Int,
    ): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
