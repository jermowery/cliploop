// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(ExperimentalWasmJsInterop::class, UnsafeWasmMemoryApi::class)

package dev.mowery.cliploop.wasm

import dev.mowery.cliploop.conversion.io.ByteArraySink
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.js
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.withScopedMemoryAllocator

private const val TRANSFER_CHUNK_BYTES = 1_048_576 // 1 MiB (divisible by 4 and 8)

internal fun requireUint8ArrayLength(value: JsAny): Int {
    val len = getUint8ArrayLengthOrNeg(value)
    require(len >= 0) { "Expected Uint8Array instance" }
    return len
}

internal fun copyJsRgbaToArgb(
    rgba: JsAny,
    outArgb: IntArray,
) {
    val expectedBytes = outArgb.size.toLong() * 4L
    val actualLength = requireUint8ArrayLength(rgba)
    require(actualLength.toLong() >= expectedBytes) {
        "RGBA length $actualLength < expected $expectedBytes"
    }
    withScopedMemoryAllocator { allocator ->
        val chunkLimit = minOf(expectedBytes.toInt(), TRANSFER_CHUNK_BYTES)
        val ptr = allocateAligned(allocator, chunkLimit)
        var byteOffset = 0
        var pixelOffset = 0
        val totalBytes = expectedBytes.toInt()

        while (byteOffset < totalBytes) {
            val chunkBytes = minOf(chunkLimit, totalBytes - byteOffset)
            copyJsUint8SliceToWasm(rgba, byteOffset, ptr.address.toInt(), chunkBytes)
            val chunkPixels = chunkBytes ushr 2
            for (i in 0 until chunkPixels) {
                val abgr = (ptr + (i shl 2)).loadInt()
                outArgb[pixelOffset + i] =
                    (abgr and 0xFF00FF00.toInt()) or
                        ((abgr and 0xFF) shl 16) or
                        ((abgr ushr 16) and 0xFF)
            }
            byteOffset += chunkBytes
            pixelOffset += chunkPixels
        }
    }
}

internal fun copyJsUint8ArrayToByteArray(src: JsAny): ByteArray {
    val totalLength = requireUint8ArrayLength(src)
    if (totalLength == 0) return ByteArray(0)
    val dst = ByteArray(totalLength)
    withScopedMemoryAllocator { allocator ->
        val chunkLimit = minOf(totalLength, TRANSFER_CHUNK_BYTES)
        val ptr = allocateAligned(allocator, chunkLimit)
        var offset = 0
        while (offset < totalLength) {
            val chunkBytes = minOf(chunkLimit, totalLength - offset)
            copyJsUint8SliceToWasm(src, offset, ptr.address.toInt(), chunkBytes)
            readWasmBytesToByteArray(ptr, dst, offset, chunkBytes)
            offset += chunkBytes
        }
    }
    return dst
}

internal fun byteArraySinkToJsUint8Array(sink: ByteArraySink): JsAny =
    bytesToJsUint8Array(sink.backingBuffer(), sink.size)

internal fun bytesToJsUint8Array(
    src: ByteArray,
    length: Int = src.size,
): JsAny {
    val dst = newJsUint8Array(length)
    if (length == 0) return dst
    withScopedMemoryAllocator { allocator ->
        val chunkLimit = minOf(length, TRANSFER_CHUNK_BYTES)
        val ptr = allocateAligned(allocator, chunkLimit)
        var offset = 0
        while (offset < length) {
            val chunkBytes = minOf(chunkLimit, length - offset)
            writeByteArrayToWasmBytes(src, offset, ptr, chunkBytes)
            copyWasmToJsUint8Slice(ptr.address.toInt(), dst, offset, chunkBytes)
            offset += chunkBytes
        }
    }
    return dst
}

internal fun longListToJsFloat64Array(values: List<Long>): JsAny {
    val count = values.size
    val dst = newJsFloat64Array(count)
    if (count == 0) return dst
    withScopedMemoryAllocator { allocator ->
        val maxItems = TRANSFER_CHUNK_BYTES / 8
        val chunkItems = minOf(count, maxItems)
        val ptr = allocateAligned(allocator, chunkItems * 8)
        var offset = 0
        while (offset < count) {
            val n = minOf(chunkItems, count - offset)
            for (i in 0 until n) {
                (ptr + (i * 8)).storeLong(values[offset + i].toDouble().toRawBits())
            }
            copyWasmToJsFloat64Slice(ptr.address.toInt(), dst, offset, n)
            offset += n
        }
    }
    return dst
}

internal fun intArrayToJsInt32Array(values: IntArray): JsAny {
    val count = values.size
    val dst = newJsInt32Array(count)
    if (count == 0) return dst
    withScopedMemoryAllocator { allocator ->
        val maxItems = TRANSFER_CHUNK_BYTES / 4
        val chunkItems = minOf(count, maxItems)
        val ptr = allocateAligned(allocator, chunkItems * 4)
        var offset = 0
        while (offset < count) {
            val n = minOf(chunkItems, count - offset)
            for (i in 0 until n) {
                (ptr + (i * 4)).storeInt(values[offset + i])
            }
            copyWasmToJsInt32Slice(ptr.address.toInt(), dst, offset, n)
            offset += n
        }
    }
    return dst
}

private fun allocateAligned(
    allocator: kotlin.wasm.unsafe.MemoryAllocator,
    byteSize: Int,
): Pointer {
    val raw = allocator.allocate(byteSize + 7)
    val misalign = (raw.address and 7u).toInt()
    return if (misalign == 0) raw else raw + (8 - misalign)
}

private fun readWasmBytesToByteArray(
    ptr: Pointer,
    dst: ByteArray,
    dstOffset: Int,
    length: Int,
) {
    val wordCount = length ushr 2
    for (w in 0 until wordCount) {
        val word = (ptr + (w shl 2)).loadInt()
        val p = dstOffset + (w shl 2)
        dst[p] = word.toByte()
        dst[p + 1] = (word ushr 8).toByte()
        dst[p + 2] = (word ushr 16).toByte()
        dst[p + 3] = (word ushr 24).toByte()
    }
    for (i in (wordCount shl 2) until length) {
        dst[dstOffset + i] = (ptr + i).loadByte()
    }
}

private fun writeByteArrayToWasmBytes(
    src: ByteArray,
    srcOffset: Int,
    ptr: Pointer,
    length: Int,
) {
    val wordCount = length ushr 2
    for (w in 0 until wordCount) {
        val p = srcOffset + (w shl 2)
        val word =
            (src[p].toInt() and 0xFF) or
                ((src[p + 1].toInt() and 0xFF) shl 8) or
                ((src[p + 2].toInt() and 0xFF) shl 16) or
                ((src[p + 3].toInt() and 0xFF) shl 24)
        (ptr + (w shl 2)).storeInt(word)
    }
    for (i in (wordCount shl 2) until length) {
        (ptr + i).storeByte(src[srcOffset + i])
    }
}

@Suppress("UNUSED_PARAMETER")
private fun getUint8ArrayLengthOrNeg(value: JsAny): Int =
    js("value instanceof Uint8Array ? value.length : -1")

@Suppress("UNUSED_PARAMETER")
private fun newJsUint8Array(length: Int): JsAny = js("new Uint8Array(length)")

@Suppress("UNUSED_PARAMETER")
private fun newJsInt32Array(length: Int): JsAny = js("new Int32Array(length)")

@Suppress("UNUSED_PARAMETER")
private fun newJsFloat64Array(length: Int): JsAny = js("new Float64Array(length)")

@Suppress("UNUSED_PARAMETER")
private fun copyJsUint8SliceToWasm(
    src: JsAny,
    srcOffset: Int,
    wasmPtr: Int,
    length: Int,
) {
    js(
        "new Uint8Array(wasmExports.memory.buffer, wasmPtr >>> 0, length).set(src.subarray(srcOffset, srcOffset + length))"
    )
}

@Suppress("UNUSED_PARAMETER")
private fun copyWasmToJsUint8Slice(
    wasmPtr: Int,
    dst: JsAny,
    dstOffset: Int,
    length: Int,
) {
    js("dst.set(new Uint8Array(wasmExports.memory.buffer, wasmPtr >>> 0, length), dstOffset)")
}

@Suppress("UNUSED_PARAMETER")
private fun copyWasmToJsInt32Slice(
    wasmPtr: Int,
    dst: JsAny,
    dstOffset: Int,
    count: Int,
) {
    js("dst.set(new Int32Array(wasmExports.memory.buffer, wasmPtr >>> 0, count), dstOffset)")
}

@Suppress("UNUSED_PARAMETER")
private fun copyWasmToJsFloat64Slice(
    wasmPtr: Int,
    dst: JsAny,
    dstOffset: Int,
    count: Int,
) {
    js("dst.set(new Float64Array(wasmExports.memory.buffer, wasmPtr >>> 0, count), dstOffset)")
}
