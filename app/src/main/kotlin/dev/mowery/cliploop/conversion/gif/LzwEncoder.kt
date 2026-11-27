// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import java.io.OutputStream

/**
 * Spec-compliant GIF89a variable-length LZW compressor writing LSB-first
 * bit-packed 255-byte sub-blocks.
 */
object LzwEncoder {

    private const val MAX_CODE = 4095
    private const val TABLE_SIZE = 8192 // Prime/power-of-two open-addressing table (> 4096)

    /**
     * Compresses [indices] using LZW with [minCodeSize] (typically 8 for 256-color palettes)
     * and writes the LZW minimum code size byte followed by sub-blocks and terminator to [output].
     */
    fun encode(
        indices: ByteArray,
        minCodeSize: Int = 8,
        output: OutputStream,
    ) {
        require(minCodeSize in 2..8) { "Invalid GIF LZW minCodeSize: $minCodeSize" }
        output.write(minCodeSize)

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        var nextCode = eoiCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1

        val hashKeys = IntArray(TABLE_SIZE) { -1 }
        val hashCodes = IntArray(TABLE_SIZE)

        val subBlock = ByteArray(256)
        var subBlockLen = 0
        var bitAccum = 0
        var bitCount = 0

        fun flushSubBlock() {
            if (subBlockLen > 0) {
                output.write(subBlockLen)
                output.write(subBlock, 0, subBlockLen)
                subBlockLen = 0
            }
        }

        fun emitBits(code: Int, bits: Int) {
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

        fun resetTable() {
            hashKeys.fill(-1)
            nextCode = eoiCode + 1
            codeSize = minCodeSize + 1
            codeMask = (1 shl codeSize) - 1
        }

        emitBits(clearCode, codeSize)

        if (indices.isEmpty()) {
            emitBits(eoiCode, codeSize)
            if (bitCount > 0) {
                subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
            }
            flushSubBlock()
            output.write(0)
            return
        }

        var prefix = indices[0].toInt() and 0xFF
        val maskBits = (1 shl minCodeSize) - 1
        prefix = prefix and maskBits

        for (i in 1 until indices.size) {
            val pixel = (indices[i].toInt() and 0xFF) and maskBits
            val key = (prefix shl 8) or pixel
            var slot = ((key * 2654435761L).toInt() ushr 19) and (TABLE_SIZE - 1)
            var foundCode = -1

            while (true) {
                val existing = hashKeys[slot]
                if (existing == -1) {
                    break
                }
                if (existing == key) {
                    foundCode = hashCodes[slot]
                    break
                }
                slot = (slot + 1) and (TABLE_SIZE - 1)
            }

            if (foundCode >= 0) {
                prefix = foundCode
            } else {
                emitBits(prefix, codeSize)
                if (nextCode <= MAX_CODE) {
                    hashKeys[slot] = key
                    hashCodes[slot] = nextCode
                    if (nextCode > codeMask && codeSize < 12) {
                        codeSize++
                        codeMask = (1 shl codeSize) - 1
                    }
                    nextCode++
                } else {
                    emitBits(clearCode, codeSize)
                    resetTable()
                }
                prefix = pixel
            }
        }

        emitBits(prefix, codeSize)
        emitBits(eoiCode, codeSize)

        if (bitCount > 0) {
            subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
        }
        flushSubBlock()
        output.write(0) // Block terminator
    }
}
