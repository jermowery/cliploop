// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.OutputStream

/** Reusable per-worker LZW scratch state using epoch invalidation instead of table clearing. */
class LzwScratch {
    internal val hashKeys = IntArray(LzwEncoder.TABLE_SIZE)
    internal val hashCodes = IntArray(LzwEncoder.TABLE_SIZE)
    internal val hashEpoch = IntArray(LzwEncoder.TABLE_SIZE)
    internal val subBlock = ByteArray(256)
    internal var epoch = 1

    internal fun nextEpoch(): Int {
        if (epoch == Int.MAX_VALUE) {
            hashEpoch.fill(0)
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
    internal const val TABLE_SIZE = 8192 // Power-of-two open-addressing table (> 4096)

    private class BitSubBlockWriter(
        private val output: OutputStream,
        private val subBlock: ByteArray,
    ) {
        private var subBlockLen = 0
        private var bitAccum = 0L
        private var bitCount = 0

        fun emit(
            code: Int,
            bits: Int,
        ) {
            bitAccum = bitAccum or (code.toLong() shl bitCount)
            bitCount += bits
            while (bitCount >= 8) {
                subBlock[subBlockLen++] = (bitAccum and 0xFFL).toByte()
                bitAccum = bitAccum ushr 8
                bitCount -= 8
                if (subBlockLen == 255) {
                    output.write(255)
                    output.write(subBlock, 0, 255)
                    subBlockLen = 0
                }
            }
        }

        fun finish() {
            if (bitCount > 0) {
                subBlock[subBlockLen++] = (bitAccum and 0xFFL).toByte()
            }
            if (subBlockLen > 0) {
                output.write(subBlockLen)
                output.write(subBlock, 0, subBlockLen)
                subBlockLen = 0
            }
            output.write(0) // Block terminator
        }
    }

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
        require(minCodeSize in 2..8) { "Invalid GIF LZW minCodeSize: $minCodeSize" }
        output.write(minCodeSize)

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        val writer = BitSubBlockWriter(output, scratch.subBlock)

        writer.emit(clearCode, minCodeSize + 1)
        val finalCodeSize =
            if (indices.isNotEmpty()) {
                compressIndices(indices, minCodeSize, clearCode, eoiCode, writer, scratch)
            } else {
                minCodeSize + 1
            }

        writer.emit(eoiCode, finalCodeSize)
        writer.finish()
    }

    private fun compressIndices(
        indices: ByteArray,
        minCodeSize: Int,
        clearCode: Int,
        eoiCode: Int,
        writer: BitSubBlockWriter,
        scratch: LzwScratch,
    ): Int {
        var nextCode = eoiCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        val hashKeys = scratch.hashKeys
        val hashCodes = scratch.hashCodes
        val hashEpoch = scratch.hashEpoch
        var curEpoch = scratch.nextEpoch()
        val maskBits = (1 shl minCodeSize) - 1
        var prefix = (indices[0].toInt() and 0xFF) and maskBits
        val tableMask = TABLE_SIZE - 1

        for (i in 1 until indices.size) {
            val pixel = (indices[i].toInt() and 0xFF) and maskBits
            val key = (prefix shl 8) or pixel
            var slot = ((key * 2654435761L).toInt() ushr 19) and tableMask
            while (hashEpoch[slot] == curEpoch && hashKeys[slot] != key) {
                slot = (slot + 1) and tableMask
            }

            if (hashEpoch[slot] == curEpoch) {
                prefix = hashCodes[slot]
                continue
            }

            writer.emit(prefix, codeSize)
            if (nextCode <= MAX_CODE) {
                hashEpoch[slot] = curEpoch
                hashKeys[slot] = key
                hashCodes[slot] = nextCode
                if (nextCode > codeMask && codeSize < 12) {
                    codeSize++
                    codeMask = (1 shl codeSize) - 1
                }
                nextCode++
            } else {
                writer.emit(clearCode, codeSize)
                curEpoch = scratch.nextEpoch()
                nextCode = eoiCode + 1
                codeSize = minCodeSize + 1
                codeMask = (1 shl codeSize) - 1
            }
            prefix = pixel
        }

        writer.emit(prefix, codeSize)
        return codeSize
    }
}
