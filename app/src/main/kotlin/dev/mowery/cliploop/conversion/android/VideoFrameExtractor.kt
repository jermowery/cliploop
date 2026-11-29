// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.graphics.scale
import dev.mowery.cliploop.conversion.util.FrameSamplingPlanner
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Extracts normalized `ARGB_8888` frames of exact `[targetWidth] x [targetHeight]` at the given
 * microsecond timestamps using sequential hardware `MediaCodec` -> OpenGL ES `SurfaceTexture`
 * decoding (eliminating keyframe snapping on sparse-GOP/HEVC/screen-recording videos), with
 * automatic fallback to [MediaMetadataRetriever].
 */
object VideoFrameExtractor {

    suspend fun extractFrames(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        rotationDegrees: Int = 0,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ) {
        require(timestampsUs.isNotEmpty()) { "At least one timestamp is required" }

        var emittedCount = 0
        val streamAttempt = runCatching {
            emittedCount =
                MediaCodecSurfaceExtractor(
                        context = context,
                        uri = uri,
                        timestampsUs = timestampsUs,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        rotationDegrees = rotationDegrees,
                    )
                    .extract(onFrame)
        }
        streamAttempt.onFailure { err ->
            if (err is CancellationException) throw err
        }

        if (emittedCount < timestampsUs.size) {
            extractRangeWithRetriever(
                context = context,
                uri = uri,
                timestampsUs = timestampsUs,
                startIndex = emittedCount,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                onFrame = onFrame,
            )
        }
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
        val result =
            if (working.config != Bitmap.Config.ARGB_8888) {
                working.copy(Bitmap.Config.ARGB_8888, false).also { working.recycle() }
            } else {
                working
            }
        return result
    }
}

internal class MediaCodecSurfaceExtractor(
    private val context: Context,
    private val uri: Uri,
    timestampsUs: List<Long>,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val rotationDegrees: Int,
) {
    private class DecodeLoopState(
        val bufferInfo: MediaCodec.BufferInfo = MediaCodec.BufferInfo(),
        var inputDone: Boolean = false,
        var outputDone: Boolean = false,
        var idleOutputPolls: Int = 0,
        var emittedCount: Int = 0,
    )

    private val planner = FrameSamplingPlanner(timestampsUs)

    suspend fun extract(onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit): Int {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ClipLoopVideoDecode")
        }
        return executor.asCoroutineDispatcher().use { decodeDispatcher ->
            withContext(decodeDispatcher) { runDecodeSession(onFrame) }
        }
    }

    private suspend fun runDecodeSession(
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit
    ): Int {
        val extractor = MediaExtractor()
        var renderer: SurfaceFrameRenderer? = null
        var decoder: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            val setup = prepareVideoTrack(extractor)
            if (setup == null) {
                0
            } else {
                val (trackFormat, mime) = setup
                if (planner.firstTimestampUs > 0L) {
                    extractor.seekTo(planner.firstTimestampUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
                val activeRenderer = SurfaceFrameRenderer(targetWidth, targetHeight)
                renderer = activeRenderer
                val activeDecoder =
                    MediaCodec.createDecoderByType(mime).apply {
                        configure(trackFormat, activeRenderer.surface, null, 0)
                        start()
                    }
                decoder = activeDecoder
                pumpDecodeLoop(extractor, activeDecoder, activeRenderer, onFrame)
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { renderer?.close() }
            runCatching { extractor.release() }
        }
    }

    private fun prepareVideoTrack(extractor: MediaExtractor): Pair<MediaFormat, String>? {
        val videoTrack = findFirstVideoTrack(extractor)
        val trackFormat = videoTrack?.let { extractor.getTrackFormat(it) }
        val mime = trackFormat?.getString(MediaFormat.KEY_MIME)
        val isHdr = trackFormat?.let(::isHdrTransfer) == true
        val unsupportedPreTiramisuHdr =
            isHdr && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

        return if (videoTrack != null && trackFormat != null && mime != null) {
            if (unsupportedPreTiramisuHdr) {
                null
            } else {
                if (isHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    trackFormat.setInteger(
                        MediaFormat.KEY_COLOR_TRANSFER_REQUEST,
                        MediaFormat.COLOR_TRANSFER_SDR_VIDEO,
                    )
                }
                if (!trackFormat.containsKey(MediaFormat.KEY_ROTATION) && rotationDegrees != 0) {
                    trackFormat.setInteger(MediaFormat.KEY_ROTATION, rotationDegrees)
                }
                extractor.selectTrack(videoTrack)
                trackFormat to mime
            }
        } else {
            null
        }
    }

    private suspend fun pumpDecodeLoop(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        renderer: SurfaceFrameRenderer,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ): Int {
        val endLimitUs = planner.lastTimestampUs + END_PREROLL_MARGIN_US
        val state = DecodeLoopState()

        while (!planner.isComplete && !state.outputDone) {
            currentCoroutineContext().ensureActive()
            if (!state.inputDone) {
                state.inputDone = feedDecoderInput(extractor, decoder, endLimitUs)
            }
            val progressed = drainDecoderOutput(decoder, renderer, state, onFrame)
            if (!progressed && state.inputDone) {
                state.idleOutputPolls++
                if (state.idleOutputPolls > MAX_IDLE_OUTPUT_POLLS) break
            } else {
                state.idleOutputPolls = 0
            }
        }

        val trailingCount = planner.onEndOfStream()
        if (trailingCount > 0) {
            val heldBitmap = renderer.currentBitmap()
            repeat(trailingCount) {
                onFrame(state.emittedCount, planner.totalFrames, heldBitmap)
                state.emittedCount++
            }
        }
        return state.emittedCount
    }

    private fun feedDecoderInput(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        endLimitUs: Long,
    ): Boolean {
        val inIdx = decoder.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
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
        renderer: SurfaceFrameRenderer,
        state: DecodeLoopState,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ): Boolean {
        val timeoutUs = if (state.inputDone) EOS_DEQUEUE_TIMEOUT_US else DEQUEUE_TIMEOUT_US
        val outIdx = decoder.dequeueOutputBuffer(state.bufferInfo, timeoutUs)
        return when {
            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> false
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> true
            outIdx >= 0 -> {
                handleDecodedBuffer(decoder, renderer, outIdx, state, onFrame)
                true
            }
            else -> true
        }
    }

    private suspend fun handleDecodedBuffer(
        decoder: MediaCodec,
        renderer: SurfaceFrameRenderer,
        outIdx: Int,
        state: DecodeLoopState,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ) {
        val info = state.bufferInfo
        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
        val decision =
            if (info.size > 0 && !planner.isComplete) {
                planner.onDecodedFrame(info.presentationTimeUs)
            } else {
                null
            }

        var bufferReleased = false
        try {
            if (decision != null && decision.repeatPreviousCount > 0) {
                val heldBitmap = renderer.currentBitmap()
                repeat(decision.repeatPreviousCount) {
                    onFrame(state.emittedCount, planner.totalFrames, heldBitmap)
                    state.emittedCount++
                }
            }

            if (decision != null && decision.shouldRenderCurrent) {
                renderer.prepareForFrame()
                decoder.releaseOutputBuffer(outIdx, true)
                bufferReleased = true
                val renderedBitmap = renderer.awaitAndRenderToBitmap()
                repeat(decision.emitCurrentCount) {
                    onFrame(state.emittedCount, planner.totalFrames, renderedBitmap)
                    state.emittedCount++
                }
            }
        } finally {
            if (!bufferReleased) {
                runCatching { decoder.releaseOutputBuffer(outIdx, false) }
            }
        }

        if (isEos) {
            state.outputDone = true
        }
    }

    private fun isHdrTransfer(format: MediaFormat): Boolean {
        val transfer =
            if (format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                runCatching { format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) }.getOrNull()
            } else {
                null
            }
        return transfer == MediaFormat.COLOR_TRANSFER_ST2084 ||
            transfer == MediaFormat.COLOR_TRANSFER_HLG
    }

    private fun findFirstVideoTrack(extractor: MediaExtractor): Int? =
        (0 until extractor.trackCount).firstOrNull { idx ->
            extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("video/") ==
                true
        }

    private companion object {
        private const val DEQUEUE_TIMEOUT_US = 2_000L
        private const val EOS_DEQUEUE_TIMEOUT_US = 10_000L
        private const val END_PREROLL_MARGIN_US = 1_000_000L
        private const val MAX_IDLE_OUTPUT_POLLS = 2_000
    }
}
