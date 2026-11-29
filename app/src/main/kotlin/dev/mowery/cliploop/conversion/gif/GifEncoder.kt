// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.OutputStream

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
        writeShortLe(canvasWidth)
        writeShortLe(canvasHeight)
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
            writeShortLe(netscapeRepeat)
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

        val quantized = MedianCutQuantizer.quantize(argb, width, height, dither)
        // Players commonly clamp delays < 2 centiseconds (20 ms) to 100 ms; keep >= 2.
        val delayCentiseconds = (delayMs / 10).coerceIn(2, 65535)

        // Graphic Control Extension
        output.write(0x21)
        output.write(0xF9)
        output.write(0x04) // Block size
        output.write(0x04) // Disposal method = 1 (do not dispose), no transparency
        writeShortLe(delayCentiseconds)
        output.write(0x00) // Transparent color index (unused)
        output.write(0x00) // Block terminator

        // Image Descriptor
        output.write(0x2C)
        writeShortLe(0) // Left
        writeShortLe(0) // Top
        writeShortLe(width)
        writeShortLe(height)
        output.write(0x87) // Local Color Table flag=1, size=7 (2^(7+1) = 256 colors)

        // Local Color Table (256 * 3 bytes)
        output.write(quantized.paletteRgb)

        // LZW compressed pixel indices
        LzwEncoder.encode(quantized.colorIndices, minCodeSize = 8, output = output)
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

    private fun writeShortLe(value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }
}
