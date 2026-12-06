// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.io.ByteSink

/**
 * Spec-compliant GIF89a variable-length LZW compressor writing LSB-first bit-packed 255-byte
 * sub-blocks.
 */
object LzwEncoder {

    private const val MAX_CODE = 4095
    private const val TABLE_SIZE = 8192 // Power-of-two open-addressing table (> 4096)

    private class BitSubBlockWriter(private val output: ByteSink) {
        private val subBlock = ByteArray(256)
        private var subBlockLen = 0
        private var bitAccum = 0
        private var bitCount = 0

        fun emit(
            code: Int,
            bits: Int,
        ) {
            bitAccum = bitAccum or (code shl bitCount)
            bitCount += bits
            while (bitCount >= 8) {
                subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
                bitAccum = bitAccum ushr 8
                bitCount -= 8
                if (subBlockLen == 255) {
                    flushSubBlock()
                }
            }
        }

        fun finish() {
            if (bitCount > 0) {
                subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
            }
            flushSubBlock()
            output.writeByte(0) // Block terminator
        }

        private fun flushSubBlock() {
            if (subBlockLen > 0) {
                output.writeByte(subBlockLen)
                output.writeBytes(subBlock, 0, subBlockLen)
                subBlockLen = 0
            }
        }
    }

    /**
     * Compresses [indices] using LZW with [minCodeSize] (typically 8 for 256-color palettes) and
     * writes the LZW minimum code size byte followed by sub-blocks and terminator to [output].
     */
    fun encode(
        indices: ByteArray,
        minCodeSize: Int = 8,
        output: ByteSink,
    ) {
        require(minCodeSize in 2..8) { "Invalid GIF LZW minCodeSize: $minCodeSize" }
        output.writeByte(minCodeSize)

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        val writer = BitSubBlockWriter(output)

        writer.emit(clearCode, minCodeSize + 1)
        val finalCodeSize =
            if (indices.isNotEmpty()) {
                compressIndices(indices, minCodeSize, clearCode, eoiCode, writer)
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
    ): Int {
        var nextCode = eoiCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        val hashKeys = IntArray(TABLE_SIZE) { -1 }
        val hashCodes = IntArray(TABLE_SIZE)
        val maskBits = (1 shl minCodeSize) - 1
        var prefix = (indices[0].toInt() and 0xFF) and maskBits

        for (i in 1 until indices.size) {
            val pixel = (indices[i].toInt() and 0xFF) and maskBits
            val key = (prefix shl 8) or pixel
            val slot = findSlot(hashKeys, key)

            if (hashKeys[slot] == key) {
                prefix = hashCodes[slot]
                continue
            }

            writer.emit(prefix, codeSize)
            if (nextCode <= MAX_CODE) {
                hashKeys[slot] = key
                hashCodes[slot] = nextCode
                if (nextCode > codeMask && codeSize < 12) {
                    codeSize++
                    codeMask = (1 shl codeSize) - 1
                }
                nextCode++
            } else {
                writer.emit(clearCode, codeSize)
                hashKeys.fill(-1)
                nextCode = eoiCode + 1
                codeSize = minCodeSize + 1
                codeMask = (1 shl codeSize) - 1
            }
            prefix = pixel
        }

        writer.emit(prefix, codeSize)
        return codeSize
    }

    private fun findSlot(
        hashKeys: IntArray,
        key: Int,
    ): Int {
        var slot = ((key * 2654435761L).toInt() ushr 19) and (TABLE_SIZE - 1)
        while (hashKeys[slot] != -1 && hashKeys[slot] != key) {
            slot = (slot + 1) and (TABLE_SIZE - 1)
        }
        return slot
    }
}
