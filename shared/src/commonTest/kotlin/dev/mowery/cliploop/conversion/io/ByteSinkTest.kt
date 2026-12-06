// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.io

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ByteSinkTest {

    @Test
    fun byteArraySink_writesSlicesGrowsAndResetsCleanly() {
        val sink = ByteArraySink(initialCapacity = 16)
        sink.writeByte(0x11)
        sink.writeBytes(byteArrayOf(0x22, 0x33, 0x44, 0x55), offset = 1, length = 2)
        val large = ByteArray(64) { (it and 0xFF).toByte() }
        sink.writeBytes(large)

        val out = sink.toByteArray()
        assertEquals(67, sink.size)
        assertEquals(0x11, out[0].toInt() and 0xFF)
        assertEquals(0x33, out[1].toInt() and 0xFF)
        assertEquals(0x44, out[2].toInt() and 0xFF)
        assertContentEquals(large, out.copyOfRange(3, 67))

        sink.reset()
        assertEquals(0, sink.size)
        assertEquals(0, sink.toByteArray().size)
    }

    @Test
    fun byteArraySink_rejectsOverflowingOffsetAndLengthBounds() {
        val sink = ByteArraySink()
        val data = byteArrayOf(1, 2, 3, 4)

        assertFailsWith<IllegalArgumentException> {
            sink.writeBytes(data, offset = Int.MAX_VALUE, length = 10)
        }
        assertFailsWith<IllegalArgumentException> {
            sink.writeBytes(data, offset = -1, length = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            sink.writeBytes(data, offset = 2, length = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            sink.writeBytes(data, offset = 2, length = 3)
        }
    }
}
