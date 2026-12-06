// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.io

/** Platform-neutral destination for sequential binary writes. */
interface ByteSink {
    fun writeByte(value: Int)

    fun writeBytes(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    )

    fun flush() {}
}

/** In-memory [ByteSink] backed by a dynamically growing [ByteArray]. */
class ByteArraySink(initialCapacity: Int = 256) : ByteSink {
    private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))

    var size: Int = 0
        private set

    override fun writeByte(value: Int) {
        check(size < MAX_BUFFER_SIZE) {
            "ByteArraySink exceeded max capacity ($MAX_BUFFER_SIZE bytes)"
        }
        ensureCapacity(size + 1)
        buffer[size++] = value.toByte()
    }

    override fun writeBytes(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length) {
            "Invalid slice offset=$offset length=$length for size=${bytes.size}"
        }
        if (length == 0) return
        val requiredLong = size.toLong() + length.toLong()
        check(requiredLong <= MAX_BUFFER_SIZE.toLong()) {
            "ByteArraySink exceeded max capacity ($MAX_BUFFER_SIZE bytes)"
        }
        ensureCapacity(requiredLong.toInt())
        bytes.copyInto(
            destination = buffer,
            destinationOffset = size,
            startIndex = offset,
            endIndex = offset + length,
        )
        size += length
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    internal fun backingBuffer(): ByteArray = buffer

    fun reset() {
        size = 0
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buffer.size) return
        var newCapacity = buffer.size.toLong()
        while (newCapacity < required.toLong()) {
            newCapacity = (newCapacity * 2L).coerceAtMost(MAX_BUFFER_SIZE.toLong())
        }
        buffer = buffer.copyOf(newCapacity.toInt())
    }

    private companion object {
        private const val MAX_BUFFER_SIZE = Int.MAX_VALUE - 8
    }
}

internal fun ByteSink.writeAscii(text: String) {
    for (i in text.indices) {
        writeByte(text[i].code)
    }
}

internal fun ByteSink.writeInt16Le(value: Int) {
    writeByte(value and 0xFF)
    writeByte((value ushr 8) and 0xFF)
}

internal fun ByteSink.writeInt24Le(value: Int) {
    writeByte(value and 0xFF)
    writeByte((value ushr 8) and 0xFF)
    writeByte((value ushr 16) and 0xFF)
}

internal fun ByteSink.writeInt32Le(value: Int) {
    writeByte(value and 0xFF)
    writeByte((value ushr 8) and 0xFF)
    writeByte((value ushr 16) and 0xFF)
    writeByte((value ushr 24) and 0xFF)
}
