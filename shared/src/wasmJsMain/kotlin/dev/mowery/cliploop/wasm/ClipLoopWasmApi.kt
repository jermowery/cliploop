// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(ExperimentalJsExport::class, ExperimentalWasmJsInterop::class)

package dev.mowery.cliploop.wasm

import dev.mowery.cliploop.conversion.gif.GifEncoder
import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.util.ConversionEtaEstimator
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.conversion.util.OutputSizeEstimator
import dev.mowery.cliploop.conversion.webm.WebmAudioConfig
import dev.mowery.cliploop.conversion.webm.WebmMuxer
import dev.mowery.cliploop.conversion.webm.WebmMuxerConfig
import dev.mowery.cliploop.conversion.webm.WebmVideoTrackCodec
import dev.mowery.cliploop.conversion.webp.WebpAnimFrame
import dev.mowery.cliploop.conversion.webp.WebpAnimMuxer
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoInfo
import dev.mowery.cliploop.model.WebmCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsExport
import kotlin.math.roundToLong
import org.khronos.webgl.Float64Array
import org.khronos.webgl.Int32Array
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.getUint8Element
import org.khronos.webgl.setFloat64Element
import org.khronos.webgl.setInt32Element
import org.khronos.webgl.setUint8Element

private sealed interface ActiveSession

private class GifSession(
    val width: Int,
    val height: Int,
    val sink: ByteArraySink,
    val encoder: GifEncoder,
) : ActiveSession {
    val rgbaBuffer = ByteArray(width * height * 4)
    val argbBuffer = IntArray(width * height)
}

private class WebpSession(
    val width: Int,
    val height: Int,
    val loopCount: Int,
) : ActiveSession {
    val frames = ArrayList<WebpAnimFrame>()
}

private class WebmSession(
    val sink: ByteArraySink,
    val muxer: WebmMuxer,
) : ActiveSession

private var nextHandleId = 1
private val activeSessions = HashMap<Int, ActiveSession>()
private val etaTrackers = HashMap<Int, ConversionEtaEstimator>()

@JsExport
fun defaultSettingsJson(
    formatName: String,
    durationMs: Double,
    hasAudio: Boolean,
): String {
    val format = parseOutputFormat(formatName)
    val settings =
        ConversionSettings.defaultsFor(
            format = format,
            durationMs = durationMs.roundToLong().coerceAtLeast(0L),
            hasAudio = hasAudio,
        )
    val maxDimJson = settings.maxDimensionPx?.toString() ?: "null"
    return buildString {
        append('{')
        append("\"format\":\"").append(settings.format.name).append("\",")
        append("\"fps\":").append(settings.fps).append(',')
        append("\"maxDimensionPx\":").append(maxDimJson).append(',')
        append("\"quality\":").append(settings.quality).append(',')
        append("\"loopCount\":").append(settings.loopCount).append(',')
        append("\"startMs\":").append(settings.startMs).append(',')
        append("\"endMs\":").append(settings.endMs).append(',')
        append("\"dither\":").append(settings.dither).append(',')
        append("\"losslessWebp\":").append(settings.losslessWebp).append(',')
        append("\"webmCodec\":\"").append(settings.webmCodec.name).append("\",")
        append("\"includeAudio\":").append(settings.includeAudio)
        append('}')
    }
}

@JsExport
fun estimateOutputJson(
    width: Int,
    height: Int,
    durationMs: Double,
    hasAudio: Boolean,
    formatName: String,
    fps: Int,
    maxDimensionPx: Int,
    quality: Int,
    startMs: Double,
    endMs: Double,
    dither: Boolean,
    losslessWebp: Boolean,
    webmCodec: String,
    includeAudio: Boolean,
): String {
    val info =
        VideoInfo(
            displayName = "clip",
            durationMs = durationMs.roundToLong().coerceAtLeast(0L),
            width = width,
            height = height,
            hasAudio = hasAudio,
        )
    val settings =
        ConversionSettings(
            format = parseOutputFormat(formatName),
            fps = fps,
            maxDimensionPx = if (maxDimensionPx <= 0) null else maxDimensionPx,
            quality = quality,
            loopCount = 0,
            startMs = startMs.roundToLong().coerceAtLeast(0L),
            endMs = endMs.roundToLong().coerceAtLeast(0L),
            dither = dither,
            losslessWebp = losslessWebp,
            webmCodec = parseWebmCodec(webmCodec),
            includeAudio = includeAudio,
        )
    val estimate = OutputSizeEstimator.estimate(info, settings)
    return buildString {
        append('{')
        append("\"width\":").append(estimate.width).append(',')
        append("\"height\":").append(estimate.height).append(',')
        append("\"frameCount\":").append(estimate.frameCount).append(',')
        append("\"durationMs\":").append(estimate.durationMs).append(',')
        append("\"estimatedBytes\":").append(estimate.estimatedBytes).append(',')
        append("\"hasPlaybackPerformanceWarning\":").append(estimate.hasPlaybackPerformanceWarning)
        append('}')
    }
}

@JsExport
fun computeSampleTimestampsUs(
    startMs: Double,
    endMs: Double,
    fps: Int,
): Float64Array {
    val stamps =
        GeometryUtils.computeSampleTimestampsUs(
            startMs = startMs.roundToLong().coerceAtLeast(0L),
            endMs = endMs.roundToLong().coerceAtLeast(0L),
            fps = fps,
        )
    val result = Float64Array(stamps.size)
    for (i in stamps.indices) {
        setFloat64Element(result, i, stamps[i].toDouble())
    }
    return result
}

@JsExport
fun computeGifFrameDelaysMs(
    durationMs: Double,
    frameCount: Int,
): Int32Array {
    val delays =
        GeometryUtils.computeGifFrameDelaysMs(
            durationMs = durationMs.roundToLong().coerceAtLeast(0L),
            frameCount = frameCount,
        )
    val result = Int32Array(delays.size)
    for (i in delays.indices) {
        setInt32Element(result, i, delays[i])
    }
    return result
}

@JsExport
fun estimateWebmBitrateBps(
    width: Int,
    height: Int,
    fps: Int,
    quality: Int,
): Int = GeometryUtils.estimateWebmBitrateBps(width, height, fps, quality)

@JsExport
fun beginGifSession(
    width: Int,
    height: Int,
    loopCount: Int,
): Int {
    val sink = ByteArraySink(64 * 1024)
    val encoder = GifEncoder(sink, width, height, loopCount)
    val id = nextHandleId++
    activeSessions[id] = GifSession(width, height, sink, encoder)
    return id
}

@JsExport
fun addGifFrameRgba(
    sessionId: Int,
    rgba: Uint8Array,
    delayMs: Int,
    dither: Boolean,
) {
    val session = requireSession<GifSession>(sessionId)
    require(rgba.length >= session.rgbaBuffer.size) {
        "RGBA length ${rgba.length} < expected ${session.rgbaBuffer.size}"
    }
    copyIntoByteArray(rgba, session.rgbaBuffer)
    GifEncoder.rgbaToArgb(session.rgbaBuffer, session.argbBuffer)
    session.encoder.addFrame(
        argb = session.argbBuffer,
        width = session.width,
        height = session.height,
        delayMs = delayMs,
        dither = dither,
    )
}

@JsExport
fun finishGifSession(sessionId: Int): Uint8Array {
    val session = removeSession<GifSession>(sessionId)
    session.encoder.finish()
    return toUint8Array(session.sink.toByteArray())
}

@JsExport
fun beginWebpSession(
    width: Int,
    height: Int,
    loopCount: Int,
): Int {
    require(width > 0 && height > 0) { "Invalid WebP dimensions: ${width}x$height" }
    require(loopCount >= 0) { "loopCount must be >= 0: $loopCount" }
    val id = nextHandleId++
    activeSessions[id] = WebpSession(width, height, loopCount)
    return id
}

@JsExport
fun addWebpFrame(
    sessionId: Int,
    singleFrameWebp: Uint8Array,
    durationMs: Int,
) {
    val session = requireSession<WebpSession>(sessionId)
    val extracted = WebpAnimMuxer.extractFrameBitstream(toByteArray(singleFrameWebp))
    session.frames.add(WebpAnimFrame(bitstream = extracted, durationMs = durationMs))
}

@JsExport
fun finishWebpSession(sessionId: Int): Uint8Array {
    val session = removeSession<WebpSession>(sessionId)
    val out = ByteArraySink(64 * 1024)
    WebpAnimMuxer.mux(
        canvasWidth = session.width,
        canvasHeight = session.height,
        loopCount = session.loopCount,
        frames = session.frames,
        output = out,
    )
    return toUint8Array(out.toByteArray())
}

@JsExport
fun beginWebmSession(
    width: Int,
    height: Int,
    videoCodec: String,
    hasAudio: Boolean,
    audioSampleRate: Int,
    audioChannels: Int,
    audioCodecPrivate: Uint8Array?,
): Int {
    val sink = ByteArraySink(64 * 1024)
    val audio =
        if (hasAudio) {
            WebmAudioConfig(
                sampleRate = audioSampleRate,
                channels = audioChannels,
                codecPrivate = audioCodecPrivate?.let(::toByteArray),
            )
        } else {
            null
        }
    val config =
        WebmMuxerConfig(
            width = width,
            height = height,
            videoCodec = parseWebmTrackCodec(videoCodec),
            audioConfig = audio,
        )
    val muxer = WebmMuxer(sink, config)
    val id = nextHandleId++
    activeSessions[id] = WebmSession(sink, muxer)
    return id
}

@JsExport
fun addWebmVideoChunk(
    sessionId: Int,
    data: Uint8Array,
    timestampUs: Double,
    isKeyframe: Boolean,
) {
    val session = requireSession<WebmSession>(sessionId)
    session.muxer.addVideoChunk(
        data = toByteArray(data),
        timestampUs = timestampUs.roundToLong().coerceAtLeast(0L),
        isKeyframe = isKeyframe,
    )
}

@JsExport
fun addWebmAudioChunk(
    sessionId: Int,
    data: Uint8Array,
    timestampUs: Double,
) {
    val session = requireSession<WebmSession>(sessionId)
    session.muxer.addAudioChunk(
        data = toByteArray(data),
        timestampUs = timestampUs.roundToLong().coerceAtLeast(0L),
    )
}

@JsExport
fun finishWebmSession(sessionId: Int): Uint8Array {
    val session = removeSession<WebmSession>(sessionId)
    session.muxer.finish()
    return toUint8Array(session.sink.toByteArray())
}

@JsExport
fun disposeSession(sessionId: Int) {
    activeSessions.remove(sessionId)
}

@JsExport
fun beginEtaTracker(): Int {
    val id = nextHandleId++
    etaTrackers[id] = ConversionEtaEstimator()
    return id
}

@JsExport
fun updateEta(
    trackerId: Int,
    currentFrame: Int,
    totalFrames: Int,
    nowMs: Double,
): Double {
    val tracker = requireNotNull(etaTrackers[trackerId]) { "Unknown ETA tracker id: $trackerId" }
    val remaining =
        tracker.update(
            currentFrame = currentFrame,
            totalFrames = totalFrames,
            elapsedRealtimeMs = nowMs.roundToLong(),
        )
    return remaining?.toDouble() ?: -1.0
}

@JsExport
fun disposeEtaTracker(trackerId: Int) {
    etaTrackers.remove(trackerId)
}

private inline fun <reified T : ActiveSession> requireSession(sessionId: Int): T {
    val session = requireNotNull(activeSessions[sessionId]) { "Unknown session id: $sessionId" }
    return requireNotNull(session as? T) { "Session $sessionId has unexpected type" }
}

private inline fun <reified T : ActiveSession> removeSession(sessionId: Int): T {
    val session =
        requireNotNull(activeSessions.remove(sessionId)) { "Unknown session id: $sessionId" }
    return requireNotNull(session as? T) { "Session $sessionId has unexpected type" }
}

private fun parseOutputFormat(name: String): OutputFormat =
    OutputFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported OutputFormat: $name")

private fun parseWebmCodec(name: String): WebmCodec =
    WebmCodec.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported WebmCodec: $name")

private fun parseWebmTrackCodec(name: String): WebmVideoTrackCodec =
    WebmVideoTrackCodec.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported WebM track codec: $name")

private fun copyIntoByteArray(
    src: Uint8Array,
    dst: ByteArray,
) {
    for (i in dst.indices) {
        dst[i] = getUint8Element(src, i).toByte()
    }
}

private fun toByteArray(src: Uint8Array): ByteArray =
    ByteArray(src.length) { i -> getUint8Element(src, i).toByte() }

private fun toUint8Array(src: ByteArray): Uint8Array {
    val dst = Uint8Array(src.size)
    for (i in src.indices) {
        setUint8Element(dst, i, src[i].toInt() and 0xFF)
    }
    return dst
}
