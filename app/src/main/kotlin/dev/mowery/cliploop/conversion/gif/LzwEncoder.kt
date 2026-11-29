// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.OutputStream

/** Unsynchronized growable byte buffer eliminating `ByteArrayOutputStream` monitor overhead. */
internal class FastByteBuffer(initialCapacity: Int = 128 * 1024) {
    var data = ByteArray(initialCapacity)
        private set

    var size = 0

    fun reset() {
        size = 0
    }

    fun ensureAdditional(additional: Int) {
        ensureCapacity(size + additional)
    }

    fun ensureCapacity(needed: Int) {
        if (needed > data.size) {
            data = data.copyOf(maxOf(data.size * 2, needed))
        }
    }

    fun writeByte(value: Int) {
        ensureAdditional(1)
        data[size++] = value.toByte()
    }

    fun writeShortLe(value: Int) {
        ensureAdditional(2)
        data[size++] = (value and 0xFF).toByte()
        data[size++] = ((value ushr 8) and 0xFF).toByte()
    }

    fun writeBytes(src: ByteArray) {
        ensureAdditional(src.size)
        System.arraycopy(src, 0, data, size, src.size)
        size += src.size
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

/** Unsynchronized bit-packer and GIF 255-byte sub-block writer reused via [LzwScratch]. */
internal class LzwBitWriter {
    private var out: FastByteBuffer? = null
    private var buf = EMPTY_BYTES
    private var pos = 0
    private var blockLenPos = 0
    private var blockEndPos = 0
    private var bitAccum = 0L
    private var bitCount = 0

    fun start(
        target: FastByteBuffer,
        clearCode: Int,
        initialBits: Int,
    ) {
        out = target
        target.ensureAdditional(264)
        buf = target.data
        pos = target.size
        blockLenPos = pos++
        blockEndPos = blockLenPos + 256
        bitAccum = clearCode.toLong()
        bitCount = initialBits
    }

    fun emit(
        code: Int,
        bits: Int,
    ) {
        val target = out ?: error("LzwBitWriter not started")
        var localAccum = bitAccum or (code.toLong() shl bitCount)
        var localCount = bitCount + bits
        var localPos = pos
        var localBuf = buf
        while (localCount >= 8) {
            localBuf[localPos++] = localAccum.toByte()
            localAccum = localAccum ushr 8
            localCount -= 8
            if (localPos == blockEndPos) {
                localBuf[blockLenPos] = 255.toByte()
                target.size = localPos
                target.ensureAdditional(264)
                localBuf = target.data
                buf = localBuf
                blockLenPos = localPos++
                blockEndPos = blockLenPos + 256
            }
        }
        pos = localPos
        bitAccum = localAccum
        bitCount = localCount
    }

    fun finish(
        prefix: Int,
        eoiCode: Int,
        codeSize: Int,
    ) {
        val target = out ?: error("LzwBitWriter not started")
        emit(prefix, codeSize)
        emit(eoiCode, codeSize)
        var localPos = pos
        val localBuf = buf
        if (bitCount > 0) {
            localBuf[localPos++] = bitAccum.toByte()
        }
        val rem = localPos - blockLenPos - 1
        if (rem > 0) {
            localBuf[blockLenPos] = rem.toByte()
        } else {
            localPos = blockLenPos
        }
        localBuf[localPos++] = 0
        target.size = localPos
        out = null
        buf = EMPTY_BYTES
    }

    private companion object {
        private val EMPTY_BYTES = ByteArray(0)
    }
}

/** Reusable per-worker LZW scratch state using epoch invalidation instead of table clearing. */
class LzwScratch {
    internal val table = LongArray(LzwEncoder.TABLE_SIZE)
    internal val streamBuffer = FastByteBuffer(64 * 1024)
    internal val bitWriter = LzwBitWriter()
    internal var epoch = 1

    internal fun nextEpoch(): Int {
        if (epoch >= Int.MAX_VALUE - 1) {
            table.fill(0L)
            epoch = 1
        } else {
            epoch++
        }
        return epoch
    }
}

/**
 * Spec-compliant GIF89a variable-length LZW compressor writing LSB-first bit-packed 255-byte
 * sub-blocks.
 */
object LzwEncoder {

    private const val MAX_CODE = 4095
    internal const val TABLE_SIZE = 16_384 // Power-of-two open-addressing table (<= 25% load)
    private const val HASH_MULTIPLIER = 0x9E3779B1.toInt()
    private const val HASH_SHIFT = 18
    private const val UPPER_52_MASK = 0xFFFL.inv()
    private const val CODE_MASK_12 = 0xFFFL

    /**
     * Compresses [indices] using LZW with [minCodeSize] (typically 8 for 256-color palettes) and
     * writes the LZW minimum code size byte followed by sub-blocks and terminator to [output].
     */
    fun encode(
        indices: ByteArray,
        minCodeSize: Int = 8,
        output: OutputStream,
    ) = encode(indices, minCodeSize, output, LzwScratch())

    /**
     * Compresses [indices] reusing [scratch] across calls (single-threaded per scratch instance).
     */
    fun encode(
        indices: ByteArray,
        minCodeSize: Int = 8,
        output: OutputStream,
        scratch: LzwScratch,
    ) {
        val buf = scratch.streamBuffer
        buf.reset()
        encodeToBuffer(
            indices = indices,
            pixelCount = indices.size,
            minCodeSize = minCodeSize,
            out = buf,
            scratch = scratch,
        )
        output.write(buf.data, 0, buf.size)
    }

    /**
     * Compresses [pixelCount] bytes from [indices] directly into [out] without stream
     * synchronization or intermediate copy overhead.
     */
    internal fun encodeToBuffer(
        indices: ByteArray,
        pixelCount: Int,
        minCodeSize: Int = 8,
        out: FastByteBuffer,
        scratch: LzwScratch,
    ) {
        require(minCodeSize in 2..8) { "Invalid GIF LZW minCodeSize: $minCodeSize" }
        require(pixelCount in 0..indices.size) { "Invalid pixelCount: $pixelCount" }

        out.ensureAdditional(264)
        out.data[out.size++] = minCodeSize.toByte()

        if (pixelCount == 0) {
            writeEmptyFrameStream(minCodeSize, out)
            return
        }

        compressBody(indices, pixelCount, minCodeSize, out, scratch)
    }

    private fun writeEmptyFrameStream(minCodeSize: Int, out: FastByteBuffer) {
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        val bits = minCodeSize + 1
        var accum = clearCode.toLong() or (eoiCode.toLong() shl bits)
        var count = bits * 2
        val blockLenPos = out.size++
        while (count > 0) {
            out.data[out.size++] = accum.toByte()
            accum = accum ushr 8
            count -= 8
        }
        out.data[blockLenPos] = (out.size - blockLenPos - 1).toByte()
        out.data[out.size++] = 0
    }

    private fun compressBody(
        indices: ByteArray,
        pixelCount: Int,
        minCodeSize: Int,
        out: FastByteBuffer,
        scratch: LzwScratch,
    ) {
        val clearCode = 1 shl minCodeSize
        val pixelMask = clearCode - 1
        val table = scratch.table
        val writer = scratch.bitWriter
        writer.start(out, clearCode, minCodeSize + 1)

        var nextCode = clearCode + 2
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        var epochBase = scratch.nextEpoch().toLong() shl 32
        var prefix = (indices[0].toInt() and 0xFF) and pixelMask

        for (i in 1 until pixelCount) {
            val pixel = (indices[i].toInt() and 0xFF) and pixelMask
            val key = (prefix shl 8) or pixel
            val target = epochBase or (key.toLong() shl 12)
            var slot = (key * HASH_MULTIPLIER) ushr HASH_SHIFT
            var entry = table[slot]
            while (entry >= epochBase && (entry and UPPER_52_MASK) != target) {
                slot = (slot + 1) and (TABLE_SIZE - 1)
                entry = table[slot]
            }
            if (entry >= epochBase) {
                prefix = (entry and CODE_MASK_12).toInt()
                continue
            }

            writer.emit(prefix, codeSize)
            if (nextCode <= MAX_CODE) {
                table[slot] = target or nextCode.toLong()
                if (nextCode > codeMask && codeSize < 12) {
                    codeSize++
                    codeMask = (1 shl codeSize) - 1
                }
                nextCode++
            } else {
                writer.emit(clearCode, codeSize)
                epochBase = scratch.nextEpoch().toLong() shl 32
                nextCode = clearCode + 2
                codeSize = minCodeSize + 1
                codeMask = (1 shl codeSize) - 1
            }
            prefix = pixel
        }

        writer.finish(prefix, clearCode + 1, codeSize)
    }
}
