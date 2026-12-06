// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.mowery.cliploop.wasm

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.js
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClipLoopWasmApiTest {

    private fun jsUint8ArrayFromBytes(bytes: ByteArray): JsAny {
        val arr = newUint8Array(bytes.size)
        for (i in bytes.indices) {
            setUint8(arr, i, bytes[i].toInt() and 0xFF)
        }
        return arr
    }

    private fun buildSingleFrameWebp(): ByteArray {
        val vp8 = byteArrayOf(0x30, 0x01, 0x00, 0x9D.toByte(), 0x01, 0x00)
        val riffBodySize = 4 + 8 + vp8.size
        val out = ByteArray(8 + riffBodySize)
        "RIFF".encodeToByteArray().copyInto(out, 0)
        writeLe32(out, 4, riffBodySize)
        "WEBP".encodeToByteArray().copyInto(out, 8)
        "VP8 ".encodeToByteArray().copyInto(out, 12)
        writeLe32(out, 16, vp8.size)
        vp8.copyInto(out, 20)
        return out
    }

    private fun writeLe32(
        buf: ByteArray,
        offset: Int,
        value: Int,
    ) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    @Test
    fun settingsAndEstimatorsReturnExpectedJsonAndSchedules() {
        val gifDefaults = defaultSettingsJson("GIF", 5_000.0, false)
        assertTrue(gifDefaults.contains("\"format\":\"GIF\""))
        assertTrue(gifDefaults.contains("\"fps\":12"))
        assertTrue(gifDefaults.contains("\"maxDimensionPx\":480"))

        val estOriginal =
            estimateOutputJson(
                width = 1920,
                height = 1080,
                durationMs = 4_000.0,
                hasAudio = true,
                formatName = "GIF",
                fps = 24,
                maxDimensionPx = 0,
                quality = 80,
                startMs = 0.0,
                endMs = 4_000.0,
                dither = true,
                losslessWebp = false,
                webmCodec = "VP8",
                includeAudio = false,
            )
        assertTrue(estOriginal.contains("\"width\":1920"))
        assertTrue(estOriginal.contains("\"hasPlaybackPerformanceWarning\":true"))

        val stamps = computeSampleTimestampsUs(1_000.0, 2_000.0, 10)
        assertEquals(10, typedArrayLength(stamps))
        assertEquals(1_000_000.0, getFloat64(stamps, 0))
        assertEquals(1_900_000.0, getFloat64(stamps, 9))

        val gifDelays = computeGifFrameDelaysMs(1_000.0, 10)
        assertEquals(10, typedArrayLength(gifDelays))
        assertEquals(100, getInt32(gifDelays, 0))

        assertEquals(67, computeWebpFrameDurationMs(15))
        assertEquals(16, computeWebpFrameDurationMs(120))
        assertTrue(estimateWebmBitrateBps(1280, 720, 24, 75) >= 250_000)
    }

    @Test
    fun gifWebpWebmSessionsAndEtaTrackerProduceValidOutputs() {
        // GIF session via bulk RGBA -> ARGB linear memory transfer
        val gifId = beginGifSession(4, 4, loopCount = 0)
        val rgba = newUint8Array(4 * 4 * 4)
        for (p in 0 until 16) {
            setUint8(rgba, p * 4, 0x10)
            setUint8(rgba, p * 4 + 1, 0xA0)
            setUint8(rgba, p * 4 + 2, 0xF0)
            setUint8(rgba, p * 4 + 3, 0xFF)
        }
        addGifFrameRgba(gifId, rgba, delayMs = 80, dither = false)
        val gifBytes = finishGifSession(gifId)
        val gifLen = typedArrayLength(gifBytes)
        assertTrue(gifLen > 20)
        assertEquals('G'.code, getUint8(gifBytes, 0))
        assertEquals('I'.code, getUint8(gifBytes, 1))
        assertEquals('F'.code, getUint8(gifBytes, 2))
        assertEquals(0x3B, getUint8(gifBytes, gifLen - 1))

        // WebP session
        val webpId = beginWebpSession(4, 4, loopCount = 0)
        addWebpFrame(webpId, jsUint8ArrayFromBytes(buildSingleFrameWebp()), durationMs = 67)
        val webpBytes = finishWebpSession(webpId)
        assertEquals('R'.code, getUint8(webpBytes, 0))
        assertEquals('W'.code, getUint8(webpBytes, 8))

        // WebM session (video-then-audio out-of-order)
        val webmId = beginWebmSession(320, 240, "VP9", true, 48_000, 2, null)
        addWebmVideoChunk(webmId, jsUint8ArrayFromBytes(byteArrayOf(1, 2, 3)), 0.0, true)
        addWebmAudioChunk(webmId, jsUint8ArrayFromBytes(byteArrayOf(4, 5)), 0.0)
        val webmBytes = finishWebmSession(webmId)
        assertEquals(0x1A, getUint8(webmBytes, 0))
        assertEquals(0x45, getUint8(webmBytes, 1))
        assertEquals(0xDF, getUint8(webmBytes, 2))
        assertEquals(0xA3, getUint8(webmBytes, 3))

        // ETA tracker
        val etaId = beginEtaTracker()
        assertEquals(-1.0, updateEta(etaId, 1, 10, 1_000.0))
        assertEquals(-1.0, updateEta(etaId, 2, 10, 1_200.0))
        assertEquals(3_500.0, updateEta(etaId, 3, 10, 2_000.0))
        disposeEtaTracker(etaId)
    }

    @Test
    fun apiRejectsInvalidNumbersOverflowsBadArraysAndPreservesSessionOnWrongFinishType() {
        assertFailsWith<IllegalArgumentException> {
            defaultSettingsJson("GIF", Double.NaN, false)
        }
        assertFailsWith<IllegalArgumentException> {
            computeSampleTimestampsUs(0.0, Double.POSITIVE_INFINITY, 12)
        }
        assertFailsWith<IllegalArgumentException> {
            computeGifFrameDelaysMs(-10.0, 5)
        }
        assertFailsWith<IllegalArgumentException> {
            beginGifSession(65535, 32769, 0)
        }

        val gifId = beginGifSession(2, 2, 0)
        assertFailsWith<IllegalArgumentException> {
            addGifFrameRgba(gifId, newInt32Array(16), 80, false)
        }
        // Wrong finish type must NOT drop or destroy the valid GIF session!
        assertFailsWith<IllegalArgumentException> {
            finishWebpSession(gifId)
        }
        val rgba = newUint8Array(2 * 2 * 4)
        addGifFrameRgba(gifId, rgba, 80, false)
        val gifBytes = finishGifSession(gifId)
        assertTrue(typedArrayLength(gifBytes) > 0)

        val orphanId = beginWebpSession(4, 4, 0)
        disposeSession(orphanId)
        assertFailsWith<IllegalArgumentException> {
            finishWebpSession(orphanId)
        }
    }

    @Test
    fun bulkTransferHandlesMultiChunkAboveOneMiBAndZeroLengthArrays() {
        // 600x500 RGBA = 1_200_000 bytes (> TRANSFER_CHUNK_BYTES = 1_048_576).
        val gifId = beginGifSession(600, 500, loopCount = 1)
        val largeRgba = newUint8Array(600 * 500 * 4)
        setUint8(largeRgba, 0, 0x12)
        setUint8(largeRgba, 1_048_576, 0x34)
        addGifFrameRgba(gifId, largeRgba, delayMs = 40, dither = false)
        val gifBytes = finishGifSession(gifId)
        val gifLen = typedArrayLength(gifBytes)
        assertEquals('G'.code, getUint8(gifBytes, 0))
        assertEquals(0x3B, getUint8(gifBytes, gifLen - 1))

        // 1_100_000-byte WebM video chunk tests multi-chunk IN + OUT linear-memory loops.
        val payloadLen = 1_100_000
        val webmChunk = newUint8Array(payloadLen)
        setUint8(webmChunk, 0, 0xA1)
        setUint8(webmChunk, 1_048_575, 0xB2)
        setUint8(webmChunk, 1_048_576, 0xC3)
        setUint8(webmChunk, payloadLen - 1, 0xD4)

        val webmId = beginWebmSession(320, 240, "VP8", true, 48_000, 2, newUint8Array(0))
        assertFailsWith<IllegalArgumentException> {
            addWebmVideoChunk(webmId, newUint8Array(0), 0.0, true)
        }
        addWebmVideoChunk(webmId, webmChunk, 0.0, true)
        val webmOut = finishWebmSession(webmId)
        val webmLen = typedArrayLength(webmOut)
        assertTrue(webmLen > payloadLen)
        assertEquals(0x1A, getUint8(webmOut, 0))
    }

    @Test
    fun gifPalettePreservesRgbaChannelOrderWithoutRedBlueSwap() {
        val gifId = beginGifSession(2, 2, loopCount = 1)
        val redRgba = newUint8Array(2 * 2 * 4)
        for (p in 0 until 4) {
            setUint8(redRgba, p * 4, 255) // R
            setUint8(redRgba, p * 4 + 1, 0) // G
            setUint8(redRgba, p * 4 + 2, 0) // B
            setUint8(redRgba, p * 4 + 3, 255) // A
        }
        addGifFrameRgba(gifId, redRgba, delayMs = 40, dither = false)
        val gif = finishGifSession(gifId)

        // Header(6) + LSD(7) + GCE(8) + ImageDescriptor(10) = LCT starts at byte 31.
        assertEquals(255, getUint8(gif, 31))
        assertEquals(0, getUint8(gif, 32))
        assertEquals(0, getUint8(gif, 33))
    }
}

@Suppress("UNUSED_PARAMETER")
private fun newUint8Array(length: Int): JsAny = js("new Uint8Array(length)")

@Suppress("UNUSED_PARAMETER")
private fun newInt32Array(length: Int): JsAny = js("new Int32Array(length)")

@Suppress("UNUSED_PARAMETER") private fun typedArrayLength(arr: JsAny): Int = js("arr.length")

@Suppress("UNUSED_PARAMETER")
private fun getUint8(
    arr: JsAny,
    index: Int,
): Int = js("arr[index]")

@Suppress("UNUSED_PARAMETER")
private fun setUint8(
    arr: JsAny,
    index: Int,
    value: Int,
) {
    js("arr[index] = value")
}

@Suppress("UNUSED_PARAMETER")
private fun getInt32(
    arr: JsAny,
    index: Int,
): Int = js("arr[index]")

@Suppress("UNUSED_PARAMETER")
private fun getFloat64(
    arr: JsAny,
    index: Int,
): Double = js("arr[index]")
