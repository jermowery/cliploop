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
        ensureCapacity(size + 1)
        buffer[size++] = value.toByte()
    }

    override fun writeBytes(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
            "Invalid slice offset=$offset length=$length for size=${bytes.size}"
        }
        if (length == 0) return
        ensureCapacity(size + length)
        bytes.copyInto(
            destination = buffer,
            destinationOffset = size,
            startIndex = offset,
            endIndex = offset + length,
        )
        size += length
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    fun reset() {
        size = 0
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buffer.size) return
        var newCapacity = buffer.size * 2
        while (newCapacity < required) {
            newCapacity *= 2
        }
        buffer = buffer.copyOf(newCapacity)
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
