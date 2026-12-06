// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.io

import java.io.OutputStream

/** Adapts a JVM [OutputStream] to a [ByteSink]. */
fun OutputStream.asByteSink(): ByteSink =
    object : ByteSink {
        override fun writeByte(value: Int) {
            write(value)
        }

        override fun writeBytes(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ) {
            write(bytes, offset, length)
        }

        override fun flush() {
            this@asByteSink.flush()
        }
    }
