// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** Reusable per-worker buffers for [GifEncoder.encodeFrameBytes]. */
class GifFrameScratch(
    val quantizer: QuantizerScratch = QuantizerScratch(),
    val lzw: LzwScratch = LzwScratch(),
    val frameBuffer: ByteArrayOutputStream = ByteArrayOutputStream(64 * 1024),
)

/**
 * Streaming GIF89a encoder writing frames sequentially to an [OutputStream] with per-frame Local
 * Color Tables and optional NETSCAPE2.0 looping.
 */
class GifEncoder(
    private val output: OutputStream,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    loopCount: Int = 0,
) : AutoCloseable {
    private var finished = false

    init {
        require(canvasWidth in 1..65535 && canvasHeight in 1..65535) {
            "Invalid GIF canvas dimensions: ${canvasWidth}x$canvasHeight"
        }
        require(loopCount >= 0) { "loopCount must be >= 0: $loopCount" }

        // Header: "GIF89a"
        output.write(
            byteArrayOf(
                'G'.code.toByte(),
                'I'.code.toByte(),
                'F'.code.toByte(),
                '8'.code.toByte(),
                '9'.code.toByte(),
                'a'.code.toByte(),
            )
        )

        // Logical Screen Descriptor (no Global Color Table; each frame carries a 256-color LCT).
        writeShortLe(output, canvasWidth)
        writeShortLe(output, canvasHeight)
        output.write(0x70) // GCT=0, Color Res=7 (8-bit), Sort=0, GCT size=0
        output.write(0x00) // Background color index
        output.write(0x00) // Pixel aspect ratio

        // NETSCAPE2.0 looping extension (omitted when playing once: loopCount == 1).
        if (loopCount != 1) {
            val netscapeRepeat = if (loopCount == 0) 0 else (loopCount - 1).coerceAtMost(65535)
            output.write(0x21) // Extension introducer
            output.write(0xFF) // Application extension label
            output.write(0x0B) // Block size = 11
            output.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            output.write(0x03) // Sub-block size = 3
            output.write(0x01) // Sub-block ID
            writeShortLe(output, netscapeRepeat)
            output.write(0x00) // Block terminator
        }
    }

    /** Quantizes and writes a single opaque ARGB frame with [delayMs] duration. */
    fun addFrame(
        argb: IntArray,
        width: Int,
        height: Int,
        delayMs: Int,
        dither: Boolean = true,
    ) {
        check(!finished) { "GifEncoder is already finished" }
        require(width == canvasWidth && height == canvasHeight) {
            "Frame size ${width}x$height does not match canvas ${canvasWidth}x$canvasHeight"
        }

        val frameBytes = encodeFrameBytes(argb, width, height, delayMs, dither)
        writeEncodedFrame(frameBytes)
    }

    /**
     * Appends an already quantized and LZW-compressed GIF frame block produced by
     * [encodeFrameBytes].
     */
    fun writeEncodedFrame(frameBytes: ByteArray) {
        check(!finished) { "GifEncoder is already finished" }
        output.write(frameBytes)
    }

    /** Writes the GIF trailer (`0x3B`) and flushes the stream. */
    fun finish() {
        if (!finished) {
            finished = true
            output.write(0x3B)
            output.flush()
        }
    }

    override fun close() {
        finish()
    }

    companion object {
        /**
         * Encodes a single opaque ARGB frame (GCE + Image Descriptor + LCT + LZW sub-blocks) into a
         * self-contained byte array safe for parallel per-frame execution.
         */
        fun encodeFrameBytes(
            argb: IntArray,
            width: Int,
            height: Int,
            delayMs: Int,
            dither: Boolean = true,
            scratch: GifFrameScratch = GifFrameScratch(),
        ): ByteArray {
            val quantized =
                MedianCutQuantizer.quantize(argb, width, height, dither, scratch.quantizer)
            // Players commonly clamp delays < 2 centiseconds (20 ms) to 100 ms; keep >= 2.
            val delayCentiseconds = (delayMs / 10).coerceIn(2, 65535)
            val buf = scratch.frameBuffer
            buf.reset()

            // Graphic Control Extension
            buf.write(0x21)
            buf.write(0xF9)
            buf.write(0x04) // Block size
            buf.write(0x04) // Disposal method = 1 (do not dispose), no transparency
            writeShortLe(buf, delayCentiseconds)
            buf.write(0x00) // Transparent color index (unused)
            buf.write(0x00) // Block terminator

            // Image Descriptor
            buf.write(0x2C)
            writeShortLe(buf, 0) // Left
            writeShortLe(buf, 0) // Top
            writeShortLe(buf, width)
            writeShortLe(buf, height)
            buf.write(0x87) // Local Color Table flag=1, size=7 (2^(7+1) = 256 colors)

            // Local Color Table (256 * 3 bytes)
            buf.write(quantized.paletteRgb)

            // LZW compressed pixel indices
            LzwEncoder.encode(
                quantized.colorIndices,
                minCodeSize = 8,
                output = buf,
                scratch = scratch.lzw,
            )
            return buf.toByteArray()
        }

        private fun writeShortLe(
            output: OutputStream,
            value: Int,
        ) {
            output.write(value and 0xFF)
            output.write((value ushr 8) and 0xFF)
        }
    }
}
