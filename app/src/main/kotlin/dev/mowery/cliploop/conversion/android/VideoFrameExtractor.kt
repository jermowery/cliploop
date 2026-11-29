// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.graphics.scale
import dev.mowery.cliploop.conversion.util.Yuv420Planes
import dev.mowery.cliploop.conversion.util.YuvColorSpec
import dev.mowery.cliploop.conversion.util.YuvConverter
import dev.mowery.cliploop.conversion.util.YuvGeometry
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decoded frame delivered to downstream encoders either as raw `YUV_420_888` planes (fast path) or
 * an `ARGB_8888` array (HDR / exotic codec fallback).
 */
class ExtractedVideoFrame(
    val index: Int,
    val total: Int,
    val yuv: Yuv420Planes? = null,
    val fallbackArgb: IntArray? = null,
)

/**
 * Extracts video frames using single-pass streaming `MediaExtractor` + `MediaCodec` (`YUV_420_888`)
 * with automatic fallback to `MediaMetadataRetriever` for HDR transfer functions or unsupported
 * formats.
 */
object VideoFrameExtractor {

    private class StreamingConfig(
        val rotationDegrees: Int,
        val timestampsUs: List<Long>,
        var isBt709: Boolean,
        var isFullRange: Boolean,
        var nextTargetIndex: Int = 0,
        var lastMatchedPlanes: Yuv420Planes? = null,
    )

    private class DecodeLoopState(
        val bufferInfo: MediaCodec.BufferInfo = MediaCodec.BufferInfo(),
        var inputDone: Boolean = false,
        var outputDone: Boolean = false,
        var idleOutputPolls: Int = 0,
    )

    suspend fun extractFrames(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ) {
        require(timestampsUs.isNotEmpty()) { "At least one timestamp is required" }
        extractRangeWithRetriever(
            context = context,
            uri = uri,
            timestampsUs = timestampsUs,
            startIndex = 0,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            onFrame = onFrame,
        )
    }

    /**
     * Streams frames directly into freshly allocated `ARGB_8888` arrays scaled and oriented to
     * `targetWidth x targetHeight`. Each emitted array is safe for concurrent worker processing.
     */
    suspend fun extractArgbFrames(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        rotationDegrees: Int = 0,
        onFrame: suspend (index: Int, total: Int, argb: IntArray) -> Unit,
    ) {
        val total = timestampsUs.size
        extractVideoFrames(
            context = context,
            uri = uri,
            timestampsUs = timestampsUs,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            rotationDegrees = rotationDegrees,
        ) { frame ->
            val argb =
                frame.fallbackArgb
                    ?: IntArray(targetWidth * targetHeight).also { out ->
                        YuvConverter.yuv420ToScaledArgb(
                            planes = checkNotNull(frame.yuv),
                            targetWidth = targetWidth,
                            targetHeight = targetHeight,
                            outArgb = out,
                        )
                    }
            onFrame(frame.index, total, argb)
        }
    }

    /**
     * Streams decoded `YUV_420_888` planes (or `fallbackArgb` if OS HDR/codec fallback is needed)
     * in strict presentation timestamp order.
     */
    suspend fun extractVideoFrames(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        rotationDegrees: Int = 0,
        onFrame: suspend (ExtractedVideoFrame) -> Unit,
    ) {
        require(timestampsUs.isNotEmpty()) { "At least one timestamp is required" }
        var emittedCount = 0
        val streamAttempt = runCatching {
            emittedCount =
                streamWithMediaCodec(
                    context = context,
                    uri = uri,
                    timestampsUs = timestampsUs,
                    rotationDegrees = rotationDegrees,
                    onPlanes = { index, planes ->
                        onFrame(
                            ExtractedVideoFrame(
                                index = index,
                                total = timestampsUs.size,
                                yuv = planes,
                            )
                        )
                    },
                )
        }
        streamAttempt.onFailure { err ->
            if (err is CancellationException) throw err
        }

        if (emittedCount < timestampsUs.size) {
            val reusableArgb = IntArray(targetWidth * targetHeight)
            extractRangeWithRetriever(
                context = context,
                uri = uri,
                timestampsUs = timestampsUs,
                startIndex = emittedCount,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
            ) { index, total, bitmap ->
                bitmap.getPixels(reusableArgb, 0, targetWidth, 0, 0, targetWidth, targetHeight)
                onFrame(
                    ExtractedVideoFrame(
                        index = index,
                        total = total,
                        fallbackArgb = reusableArgb.copyOf(),
                    )
                )
            }
        }
    }

    private suspend fun streamWithMediaCodec(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        rotationDegrees: Int,
        onPlanes: suspend (index: Int, planes: Yuv420Planes) -> Unit,
    ): Int {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            val videoTrack = findFirstVideoTrack(extractor)
            val trackFormat = videoTrack?.let { extractor.getTrackFormat(it) }
            val mime =
                if (trackFormat != null && !isHdrTransfer(trackFormat)) {
                    trackFormat.getString(MediaFormat.KEY_MIME)
                } else {
                    null
                }
            if (videoTrack != null && trackFormat != null && mime != null) {
                val config = createStreamingConfig(trackFormat, rotationDegrees, timestampsUs)
                extractor.selectTrack(videoTrack)
                if (timestampsUs.first() > 0L) {
                    extractor.seekTo(timestampsUs.first(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
                decoder =
                    MediaCodec.createDecoderByType(mime).apply {
                        trackFormat.setInteger(
                            MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                        )
                        configure(trackFormat, null, null, 0)
                        start()
                    }
                pumpDecoderLoop(extractor, decoder, config, onPlanes)
            } else {
                0
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private suspend fun pumpDecoderLoop(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        config: StreamingConfig,
        onPlanes: suspend (index: Int, planes: Yuv420Planes) -> Unit,
    ): Int {
        val endLimitUs = config.timestampsUs.last() + 1_000_000L
        val state = DecodeLoopState()
        val total = config.timestampsUs.size

        while (config.nextTargetIndex < total && !state.outputDone) {
            currentCoroutineContext().ensureActive()
            if (!state.inputDone) {
                state.inputDone = feedDecoderInput(extractor, decoder, endLimitUs)
            }
            val progressed = drainDecoderOutput(decoder, state, config, onPlanes)
            if (!progressed && state.inputDone) {
                state.idleOutputPolls++
                if (state.idleOutputPolls > 2_000) break
            } else {
                state.idleOutputPolls = 0
            }
        }

        val lastPlanes = config.lastMatchedPlanes
        if (config.nextTargetIndex in 1 until total && lastPlanes != null) {
            while (config.nextTargetIndex < total) {
                onPlanes(config.nextTargetIndex, lastPlanes)
                config.nextTargetIndex++
            }
        }
        return config.nextTargetIndex
    }

    private fun feedDecoderInput(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        endLimitUs: Long,
    ): Boolean {
        val inIdx = decoder.dequeueInputBuffer(2_000L)
        if (inIdx < 0) return false

        val inBuf = decoder.getInputBuffer(inIdx) ?: error("Null decoder input buffer")
        val sampleSize = extractor.readSampleData(inBuf, 0)
        val sampleTimeUs = extractor.sampleTime
        val reachedEnd = sampleSize < 0 || sampleTimeUs > endLimitUs
        if (reachedEnd) {
            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } else {
            decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, extractor.sampleFlags)
            extractor.advance()
        }
        return reachedEnd
    }

    private suspend fun drainDecoderOutput(
        decoder: MediaCodec,
        state: DecodeLoopState,
        config: StreamingConfig,
        onPlanes: suspend (index: Int, planes: Yuv420Planes) -> Unit,
    ): Boolean {
        val timeoutUs = if (state.inputDone) 10_000L else 2_000L
        val outIdx = decoder.dequeueOutputBuffer(state.bufferInfo, timeoutUs)
        return when {
            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> false
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                updateColorSpecFromOutputFormat(decoder.outputFormat, config)
                true
            }
            outIdx >= 0 -> {
                handleDecodedBuffer(decoder, outIdx, state, config, onPlanes)
                true
            }
            else -> true
        }
    }

    private suspend fun handleDecodedBuffer(
        decoder: MediaCodec,
        outIdx: Int,
        state: DecodeLoopState,
        config: StreamingConfig,
        onPlanes: suspend (index: Int, planes: Yuv420Planes) -> Unit,
    ) {
        val info = state.bufferInfo
        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
        val total = config.timestampsUs.size
        var planesToEmit: Yuv420Planes? = null

        try {
            if (
                info.size > 0 &&
                    config.nextTargetIndex < total &&
                    info.presentationTimeUs >= config.timestampsUs[config.nextTargetIndex]
            ) {
                val image = decoder.getOutputImage(outIdx) ?: error("Null decoder OutputImage")
                try {
                    check(image.format == ImageFormat.YUV_420_888) {
                        "Unsupported decoder image format: ${image.format}"
                    }
                    planesToEmit = copyYuv420Planes(image, config)
                } finally {
                    image.close()
                }
            }
        } finally {
            decoder.releaseOutputBuffer(outIdx, false)
        }

        if (planesToEmit != null) {
            config.lastMatchedPlanes = planesToEmit
            while (
                config.nextTargetIndex < total &&
                    info.presentationTimeUs >= config.timestampsUs[config.nextTargetIndex]
            ) {
                onPlanes(config.nextTargetIndex, planesToEmit)
                config.nextTargetIndex++
            }
        }
        if (isEos) {
            state.outputDone = true
        }
    }

    private fun copyYuv420Planes(
        image: Image,
        config: StreamingConfig,
    ): Yuv420Planes {
        val planes = image.planes
        val crop = image.cropRect
        val cropW = crop.width().takeIf { it > 0 } ?: image.width
        val cropH = crop.height().takeIf { it > 0 } ?: image.height
        val cropL = if (crop.width() > 0) crop.left else 0
        val cropT = if (crop.height() > 0) crop.top else 0

        return Yuv420Planes(
            y = copyBufferBytes(planes[0].buffer),
            u = copyBufferBytes(planes[1].buffer),
            v = copyBufferBytes(planes[2].buffer),
            yRowStride = planes[0].rowStride,
            uvRowStride = planes[1].rowStride,
            uvPixelStride = planes[1].pixelStride,
            geometry =
                YuvGeometry(
                    cropLeft = cropL,
                    cropTop = cropT,
                    cropWidth = cropW,
                    cropHeight = cropH,
                    rotationDegrees = config.rotationDegrees,
                ),
            colorSpec =
                YuvColorSpec(
                    isBt709 = config.isBt709,
                    isFullRange = config.isFullRange,
                ),
        )
    }

    private fun copyBufferBytes(buffer: ByteBuffer): ByteArray {
        val view = buffer.duplicate()
        view.position(0)
        val out = ByteArray(view.remaining())
        view.get(out)
        return out
    }

    private fun createStreamingConfig(
        trackFormat: MediaFormat,
        fallbackRotation: Int,
        timestampsUs: List<Long>,
    ): StreamingConfig {
        val rotation = readIntOrNull(trackFormat, MediaFormat.KEY_ROTATION) ?: fallbackRotation
        val height = readIntOrNull(trackFormat, MediaFormat.KEY_HEIGHT) ?: 0
        val colorStd = readIntOrNull(trackFormat, MediaFormat.KEY_COLOR_STANDARD)
        val colorRange = readIntOrNull(trackFormat, MediaFormat.KEY_COLOR_RANGE)
        val isBt709 =
            if (colorStd != null) {
                colorStd == MediaFormat.COLOR_STANDARD_BT709
            } else {
                height >= 720
            }
        val isFullRange = colorRange == MediaFormat.COLOR_RANGE_FULL
        return StreamingConfig(
            rotationDegrees = rotation,
            timestampsUs = timestampsUs,
            isBt709 = isBt709,
            isFullRange = isFullRange,
        )
    }

    private fun updateColorSpecFromOutputFormat(
        format: MediaFormat,
        config: StreamingConfig,
    ) {
        readIntOrNull(format, MediaFormat.KEY_COLOR_STANDARD)?.let { std ->
            config.isBt709 = (std == MediaFormat.COLOR_STANDARD_BT709)
        }
        readIntOrNull(format, MediaFormat.KEY_COLOR_RANGE)?.let { range ->
            config.isFullRange = (range == MediaFormat.COLOR_RANGE_FULL)
        }
    }

    private fun isHdrTransfer(format: MediaFormat): Boolean {
        val transfer = readIntOrNull(format, MediaFormat.KEY_COLOR_TRANSFER) ?: return false
        return transfer == MediaFormat.COLOR_TRANSFER_ST2084 ||
            transfer == MediaFormat.COLOR_TRANSFER_HLG
    }

    private fun readIntOrNull(
        format: MediaFormat,
        key: String,
    ): Int? =
        if (format.containsKey(key)) {
            runCatching { format.getInteger(key) }.getOrNull()
        } else {
            null
        }

    private fun findFirstVideoTrack(extractor: MediaExtractor): Int? =
        (0 until extractor.trackCount).firstOrNull { idx ->
            extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("video/") ==
                true
        }

    private suspend fun extractRangeWithRetriever(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        startIndex: Int,
        targetWidth: Int,
        targetHeight: Int,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val total = timestampsUs.size
            for (index in startIndex until total) {
                currentCoroutineContext().ensureActive()
                val rawFrame =
                    decodeFrameWithRetriever(
                        retriever,
                        timestampsUs[index],
                        targetWidth,
                        targetHeight,
                    )
                val normalized = normalizeBitmap(rawFrame, targetWidth, targetHeight)
                try {
                    onFrame(index, total, normalized)
                } finally {
                    if (!normalized.isRecycled) {
                        normalized.recycle()
                    }
                }
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeFrameWithRetriever(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap {
        val scaled =
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                targetWidth,
                targetHeight,
            )
                ?: retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetWidth,
                    targetHeight,
                )
        return scaled ?: error("Failed to decode frame at ${timeUs / 1000L} ms")
    }

    private fun normalizeBitmap(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap {
        var working = source
        if (working.width != targetWidth || working.height != targetHeight) {
            val scaled = working.scale(targetWidth, targetHeight)
            if (scaled !== working) {
                working.recycle()
                working = scaled
            }
        }
        if (working.config != Bitmap.Config.ARGB_8888) {
            val argb = working.copy(Bitmap.Config.ARGB_8888, false)
            working.recycle()
            return argb
        }
        return working
    }
}
