// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.io.ByteSink
import dev.mowery.cliploop.conversion.io.writeAscii
import dev.mowery.cliploop.conversion.io.writeInt16Le

/**
 * Streaming GIF89a encoder writing frames sequentially to a [ByteSink] with per-frame Local Color
 * Tables and optional NETSCAPE2.0 looping.
 */
class GifEncoder(
    private val output: ByteSink,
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
        output.writeAscii("GIF89a")

        // Logical Screen Descriptor (no Global Color Table; each frame carries a 256-color LCT).
        output.writeInt16Le(canvasWidth)
        output.writeInt16Le(canvasHeight)
        output.writeByte(0x70) // GCT=0, Color Res=7 (8-bit), Sort=0, GCT size=0
        output.writeByte(0x00) // Background color index
        output.writeByte(0x00) // Pixel aspect ratio

        // NETSCAPE2.0 looping extension (omitted when playing once: loopCount == 1).
        if (loopCount != 1) {
            val netscapeRepeat = if (loopCount == 0) 0 else (loopCount - 1).coerceAtMost(65535)
            output.writeByte(0x21) // Extension introducer
            output.writeByte(0xFF) // Application extension label
            output.writeByte(0x0B) // Block size = 11
            output.writeAscii("NETSCAPE2.0")
            output.writeByte(0x03) // Sub-block size = 3
            output.writeByte(0x01) // Sub-block ID
            output.writeInt16Le(netscapeRepeat)
            output.writeByte(0x00) // Block terminator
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
        output.writeByte(0x21)
        output.writeByte(0xF9)
        output.writeByte(0x04) // Block size
        output.writeByte(0x04) // Disposal method = 1 (do not dispose), no transparency
        output.writeInt16Le(delayCentiseconds)
        output.writeByte(0x00) // Transparent color index (unused)
        output.writeByte(0x00) // Block terminator

        // Image Descriptor
        output.writeByte(0x2C)
        output.writeInt16Le(0) // Left
        output.writeInt16Le(0) // Top
        output.writeInt16Le(width)
        output.writeInt16Le(height)
        output.writeByte(0x87) // Local Color Table flag=1, size=7 (2^(7+1) = 256 colors)

        // Local Color Table (256 * 3 bytes)
        output.writeBytes(quantized.paletteRgb)

        // LZW compressed pixel indices
        LzwEncoder.encode(quantized.colorIndices, minCodeSize = 8, output = output)
    }

    /** Writes the GIF trailer (`0x3B`) and flushes the sink. */
    fun finish() {
        if (!finished) {
            finished = true
            output.writeByte(0x3B)
            output.flush()
        }
    }

    override fun close() {
        finish()
    }

    companion object {
        /**
         * Converts packed RGBA8888 bytes (`[R, G, B, A, ...]`) into `0xAARRGGBB` ints in [outArgb].
         */
        fun rgbaToArgb(
            rgba: ByteArray,
            outArgb: IntArray,
        ) {
            val pixelCount = outArgb.size
            require(rgba.size >= pixelCount * 4) {
                "RGBA buffer too small: ${rgba.size} < ${pixelCount * 4}"
            }
            var src = 0
            for (i in 0 until pixelCount) {
                val r = rgba[src++].toInt() and 0xFF
                val g = rgba[src++].toInt() and 0xFF
                val b = rgba[src++].toInt() and 0xFF
                val a = rgba[src++].toInt() and 0xFF
                outArgb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}
