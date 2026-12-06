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
import dev.mowery.cliploop.conversion.webp.WebpAnimFrame
import dev.mowery.cliploop.conversion.webp.WebpAnimMuxer
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoInfo
import dev.mowery.cliploop.model.WebmCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsExport
import kotlin.math.roundToLong

private const val MAX_GIF_SESSION_PIXELS = 67_108_864L // 64M pixels (256 MiB RGBA)
private const val MAX_FINITE_DOUBLE_MS = 1_000_000_000_000_000.0

private sealed interface ActiveSession

private class GifSession(
    val width: Int,
    val height: Int,
    val sink: ByteArraySink,
    val encoder: GifEncoder,
) : ActiveSession {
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
            durationMs = requireFiniteNonNegativeLong(durationMs, "durationMs"),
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
            durationMs = requireFiniteNonNegativeLong(durationMs, "durationMs"),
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
            startMs = requireFiniteNonNegativeLong(startMs, "startMs"),
            endMs = requireFiniteNonNegativeLong(endMs, "endMs"),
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
): JsAny {
    val stamps =
        GeometryUtils.computeSampleTimestampsUs(
            startMs = requireFiniteNonNegativeLong(startMs, "startMs"),
            endMs = requireFiniteNonNegativeLong(endMs, "endMs"),
            fps = fps,
        )
    return longListToJsFloat64Array(stamps)
}

@JsExport
fun computeGifFrameDelaysMs(
    durationMs: Double,
    frameCount: Int,
): JsAny {
    val delays =
        GeometryUtils.computeGifFrameDelaysMs(
            durationMs = requireFiniteNonNegativeLong(durationMs, "durationMs"),
            frameCount = frameCount,
        )
    return intArrayToJsInt32Array(delays)
}

@JsExport
fun computeWebpFrameDurationMs(fps: Int): Int = GeometryUtils.computeWebpFrameDurationMs(fps)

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
    require(width in 1..65535 && height in 1..65535) {
        "Invalid GIF canvas dimensions: ${width}x$height"
    }
    val pixelCount = width.toLong() * height.toLong()
    require(pixelCount <= MAX_GIF_SESSION_PIXELS) {
        "GIF pixel count exceeds safe limit ($MAX_GIF_SESSION_PIXELS): $pixelCount"
    }
    val sink = ByteArraySink(64 * 1024)
    val encoder = GifEncoder(sink, width, height, loopCount)
    val id = nextHandleId++
    activeSessions[id] = GifSession(width, height, sink, encoder)
    return id
}

@JsExport
fun addGifFrameRgba(
    sessionId: Int,
    rgba: JsAny,
    delayMs: Int,
    dither: Boolean,
) {
    val session = requireSession<GifSession>(sessionId)
    copyJsRgbaToArgb(rgba, session.argbBuffer)
    session.encoder.addFrame(
        argb = session.argbBuffer,
        width = session.width,
        height = session.height,
        delayMs = delayMs,
        dither = dither,
    )
}

@JsExport
fun finishGifSession(sessionId: Int): JsAny {
    val session = removeSession<GifSession>(sessionId)
    session.encoder.finish()
    return byteArraySinkToJsUint8Array(session.sink)
}

@JsExport
fun beginWebpSession(
    width: Int,
    height: Int,
    loopCount: Int,
): Int {
    require(width in 1..16_777_216 && height in 1..16_777_216) {
        "Invalid WebP dimensions: ${width}x$height"
    }
    require(loopCount >= 0) { "loopCount must be >= 0: $loopCount" }
    val id = nextHandleId++
    activeSessions[id] = WebpSession(width, height, loopCount)
    return id
}

@JsExport
fun addWebpFrame(
    sessionId: Int,
    singleFrameWebp: JsAny,
    durationMs: Int,
) {
    val session = requireSession<WebpSession>(sessionId)
    val extracted =
        WebpAnimMuxer.extractFrameBitstream(copyJsUint8ArrayToByteArray(singleFrameWebp))
    session.frames.add(WebpAnimFrame(bitstream = extracted, durationMs = durationMs))
}

@JsExport
fun finishWebpSession(sessionId: Int): JsAny {
    val session = removeSession<WebpSession>(sessionId)
    val out = ByteArraySink(64 * 1024)
    WebpAnimMuxer.mux(
        canvasWidth = session.width,
        canvasHeight = session.height,
        loopCount = session.loopCount,
        frames = session.frames,
        output = out,
    )
    return byteArraySinkToJsUint8Array(out)
}

@JsExport
fun beginWebmSession(
    width: Int,
    height: Int,
    videoCodec: String,
    hasAudio: Boolean,
    audioSampleRate: Int,
    audioChannels: Int,
    audioCodecPrivate: JsAny?,
): Int {
    val sink = ByteArraySink(64 * 1024)
    val audio =
        if (hasAudio) {
            WebmAudioConfig(
                sampleRate = audioSampleRate,
                channels = audioChannels,
                codecPrivate = audioCodecPrivate?.let(::copyJsUint8ArrayToByteArray),
            )
        } else {
            null
        }
    val config =
        WebmMuxerConfig(
            width = width,
            height = height,
            videoCodec = parseWebmCodec(videoCodec),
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
    data: JsAny,
    timestampUs: Double,
    isKeyframe: Boolean,
) {
    val session = requireSession<WebmSession>(sessionId)
    session.muxer.addVideoChunk(
        data = copyJsUint8ArrayToByteArray(data),
        timestampUs = requireFiniteNonNegativeLong(timestampUs, "timestampUs"),
        isKeyframe = isKeyframe,
    )
}

@JsExport
fun addWebmAudioChunk(
    sessionId: Int,
    data: JsAny,
    timestampUs: Double,
) {
    val session = requireSession<WebmSession>(sessionId)
    session.muxer.addAudioChunk(
        data = copyJsUint8ArrayToByteArray(data),
        timestampUs = requireFiniteNonNegativeLong(timestampUs, "timestampUs"),
    )
}

@JsExport
fun finishWebmSession(sessionId: Int): JsAny {
    val session = removeSession<WebmSession>(sessionId)
    session.muxer.finish()
    return byteArraySinkToJsUint8Array(session.sink)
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
            elapsedRealtimeMs = requireFiniteLong(nowMs, "nowMs"),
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
    val session = requireSession<T>(sessionId)
    activeSessions.remove(sessionId)
    return session
}

private fun parseOutputFormat(name: String): OutputFormat =
    OutputFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported OutputFormat: $name")

private fun parseWebmCodec(name: String): WebmCodec =
    WebmCodec.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported WebmCodec: $name")

private fun requireFiniteNonNegativeLong(
    value: Double,
    name: String,
): Long {
    require(value.isFinite() && value >= 0.0 && value <= MAX_FINITE_DOUBLE_MS) {
        "$name must be a finite non-negative number within range: $value"
    }
    return value.roundToLong()
}

private fun requireFiniteLong(
    value: Double,
    name: String,
): Long {
    require(value.isFinite() && value >= -MAX_FINITE_DOUBLE_MS && value <= MAX_FINITE_DOUBLE_MS) {
        "$name must be a finite number within range: $value"
    }
    return value.roundToLong()
}
