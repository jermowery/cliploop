// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.conversion.util.YuvConverter
import dev.mowery.cliploop.conversion.util.YuvOutputTarget
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Pure Kotlin + Android `MediaCodec`/`MediaMuxer` WebM encoder (VP8 or VP9 video, plus optional
 * Vorbis/Opus audio with graceful video-only fallback).
 */
class WebmTranscoder(context: Context) {
    private val appContext = context.applicationContext

    private data class EncodedAudioPacket(
        val bytes: ByteArray,
        val ptsUs: Long,
        val flags: Int,
    )

    private data class PreparedAudio(
        val format: MediaFormat,
        val packets: List<EncodedAudioPacket>,
    )

    private data class MuxingSession(
        val muxer: MediaMuxer,
        val preparedAudio: PreparedAudio?,
        var videoTrackIndex: Int = -1,
        var audioTrackIndex: Int = -1,
        var muxerStarted: Boolean = false,
        var audioNotice: String? = null,
    )

    private data class AudioTranscodeState(
        val buffer: MediaCodec.BufferInfo = MediaCodec.BufferInfo(),
        var inputDone: Boolean = false,
        var decodedDone: Boolean = false,
        var encodedDone: Boolean = false,
        var outputFormat: MediaFormat? = null,
    )

    suspend fun transcode(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        outputFile: File,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult {
        val (targetWidth, targetHeight) =
            GeometryUtils.computeScaledDimensions(
                sourceWidth = metadata.width,
                sourceHeight = metadata.height,
                rotationDegrees = metadata.rotationDegrees,
                maxDimensionPx = settings.maxDimensionPx,
                alignment = 2,
            )
        val timestampsUs =
            GeometryUtils.computeSampleTimestampsUs(
                startMs = settings.startMs,
                endMs = settings.endMs,
                fps = settings.fps,
            )
        val frameDurationUs =
            (1_000_000.0 / settings.fps.toDouble()).roundToLong().coerceAtLeast(1L)
        val bitrate =
            GeometryUtils.estimateWebmBitrateBps(
                targetWidth,
                targetHeight,
                settings.fps,
                settings.quality,
            )

        val (preparedAudio, initialNotice) =
            prepareOptionalAudio(metadata, settings, timestampsUs.size, onProgress)
        val codecMime = selectVideoMime(settings.webmCodec.mimeType)
        val videoFormat =
            createVideoFormat(codecMime, targetWidth, targetHeight, bitrate, settings.fps)

        val (audioIncluded, finalNotice) =
            runMuxedTranscode(
                metadata = metadata,
                outputFile = outputFile,
                codecMime = codecMime,
                videoFormat = videoFormat,
                preparedAudio = preparedAudio,
                initialNotice = initialNotice,
                timestampsUs = timestampsUs,
                frameDurationUs = frameDurationUs,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                onProgress = onProgress,
            )

        return ConversionResult(
            file = outputFile,
            format = OutputFormat.WEBM,
            width = targetWidth,
            height = targetHeight,
            frameCount = timestampsUs.size,
            durationMs = (settings.endMs - settings.startMs).coerceAtLeast(100L),
            fileSizeBytes = outputFile.length(),
            audioIncluded = audioIncluded,
            audioOmittedNotice = finalNotice,
        )
    }

    private suspend fun runMuxedTranscode(
        metadata: VideoMetadata,
        outputFile: File,
        codecMime: String,
        videoFormat: MediaFormat,
        preparedAudio: PreparedAudio?,
        initialNotice: String?,
        timestampsUs: List<Long>,
        frameDurationUs: Long,
        targetWidth: Int,
        targetHeight: Int,
        onProgress: (ConversionProgress) -> Unit,
    ): Pair<Boolean, String?> {
        var encoder: MediaCodec? = null
        var session: MuxingSession? = null
        var succeeded = false

        try {
            encoder =
                createVideoEncoder(codecMime).apply {
                    configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            val activeSession =
                MuxingSession(
                    muxer =
                        MediaMuxer(
                            outputFile.absolutePath,
                            MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM,
                        ),
                    preparedAudio = preparedAudio,
                    audioNotice = initialNotice,
                )
            session = activeSession

            encodeVideoAndMux(
                metadata = metadata,
                timestampsUs = timestampsUs,
                frameDurationUs = frameDurationUs,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                encoder = encoder,
                session = activeSession,
                onProgress = onProgress,
            )

            if (activeSession.muxerStarted) {
                activeSession.muxer.stop()
                activeSession.muxerStarted = false
            }
            succeeded = true
            return (activeSession.audioTrackIndex >= 0) to activeSession.audioNotice
        } finally {
            if (!succeeded) runCatching { outputFile.delete() }
            if (session?.muxerStarted == true) runCatching { session.muxer.stop() }
            runCatching { session?.muxer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
        }
    }

    private suspend fun encodeVideoAndMux(
        metadata: VideoMetadata,
        timestampsUs: List<Long>,
        frameDurationUs: Long,
        targetWidth: Int,
        targetHeight: Int,
        encoder: MediaCodec,
        session: MuxingSession,
        onProgress: (ConversionProgress) -> Unit,
    ) {
        val bufferInfo = MediaCodec.BufferInfo()
        val total = timestampsUs.size

        coroutineScope {
            val frameChannel = Channel<ExtractedVideoFrame>(capacity = 2)
            launch {
                var completed = false
                try {
                    VideoFrameExtractor.extractVideoFrames(
                        context = appContext,
                        uri = metadata.uri,
                        timestampsUs = timestampsUs,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        rotationDegrees = metadata.rotationDegrees,
                    ) { frame ->
                        frameChannel.send(frame)
                    }
                    completed = true
                } finally {
                    frameChannel.close(
                        if (completed) null else CancellationException("Frame extraction aborted")
                    )
                }
            }

            for (frame in frameChannel) {
                currentCoroutineContext().ensureActive()
                feedVideoFrame(
                    encoder = encoder,
                    frame = frame,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    ptsUs = frame.index * frameDurationUs,
                )
                drainVideoEncoder(encoder, session, bufferInfo, endOfStream = false)
                onProgress(
                    ConversionProgress(
                        currentFrame = frame.index + 1,
                        totalFrames = total,
                        statusText =
                            appContext.getString(
                                R.string.progress_encoding_webm_frame,
                                frame.index + 1,
                                total,
                            ),
                    )
                )
            }
        }

        val eosInputIndex = dequeueInputBufferCancellable(encoder)
        encoder.queueInputBuffer(
            eosInputIndex,
            0,
            0,
            total * frameDurationUs,
            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
        )
        drainVideoEncoder(encoder, session, bufferInfo, endOfStream = true)
        writeAudioPacketsIfAttached(session)
    }

    private suspend fun feedVideoFrame(
        encoder: MediaCodec,
        frame: ExtractedVideoFrame,
        targetWidth: Int,
        targetHeight: Int,
        ptsUs: Long,
    ) {
        val inputIndex = dequeueInputBufferCancellable(encoder)
        val inputBufferSize =
            encoder.getInputBuffer(inputIndex)?.capacity() ?: (targetWidth * targetHeight * 3 / 2)
        val inputImage =
            checkNotNull(encoder.getInputImage(inputIndex)) {
                "Encoder did not provide YUV InputImage"
            }
        try {
            val planes = inputImage.planes
            val yuv = frame.yuv
            if (yuv != null) {
                YuvConverter.scaleRotateYuv420(
                    planes = yuv,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    target =
                        YuvOutputTarget(
                            yOut = planes[0].buffer,
                            uOut = planes[1].buffer,
                            vOut = planes[2].buffer,
                            yRowStride = planes[0].rowStride,
                            uvRowStride = planes[1].rowStride,
                            uvPixelStride = planes[1].pixelStride,
                        ),
                )
            } else {
                YuvConverter.argbToYuv420(
                    argb = checkNotNull(frame.fallbackArgb),
                    width = targetWidth,
                    height = targetHeight,
                    yOut = planes[0].buffer,
                    uOut = planes[1].buffer,
                    vOut = planes[2].buffer,
                    yRowStride = planes[0].rowStride,
                    uvRowStride = planes[1].rowStride,
                    uvPixelStride = planes[1].pixelStride,
                )
            }
        } finally {
            inputImage.close()
        }
        encoder.queueInputBuffer(inputIndex, 0, inputBufferSize, ptsUs, 0)
    }

    private fun drainVideoEncoder(
        encoder: MediaCodec,
        session: MuxingSession,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
    ) {
        val timeoutUs = if (endOfStream) 10_000L else 0L
        var done = false
        while (!done) {
            val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> done = !endOfStream
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    startMuxerWithTracks(encoder, session)
                outputIndex >= 0 -> {
                    writeEncodedVideoSample(encoder, session, bufferInfo, outputIndex)
                    done = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                }
            }
        }
    }

    private fun startMuxerWithTracks(
        encoder: MediaCodec,
        session: MuxingSession,
    ) {
        check(!session.muxerStarted) { "Video output format changed after muxer started" }
        session.videoTrackIndex = session.muxer.addTrack(encoder.outputFormat)
        val audio = session.preparedAudio
        if (audio != null && audio.packets.isNotEmpty()) {
            val addedAudio = runCatching { session.muxer.addTrack(audio.format) }
            if (addedAudio.isSuccess) {
                session.audioTrackIndex = addedAudio.getOrThrow()
            } else {
                session.audioNotice = appContext.getString(R.string.notice_audio_omitted_muxer)
            }
        }
        session.muxer.start()
        session.muxerStarted = true
    }

    private fun writeEncodedVideoSample(
        encoder: MediaCodec,
        session: MuxingSession,
        bufferInfo: MediaCodec.BufferInfo,
        outputIndex: Int,
    ) {
        val encodedData =
            checkNotNull(encoder.getOutputBuffer(outputIndex)) { "Null encoder output buffer" }
        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            bufferInfo.size = 0
        }
        if (bufferInfo.size > 0) {
            check(session.muxerStarted && session.videoTrackIndex >= 0) {
                "Muxer not started before receiving encoded video sample"
            }
            encodedData.position(bufferInfo.offset)
            encodedData.limit(bufferInfo.offset + bufferInfo.size)
            session.muxer.writeSampleData(session.videoTrackIndex, encodedData, bufferInfo)
        }
        encoder.releaseOutputBuffer(outputIndex, false)
    }

    private suspend fun writeAudioPacketsIfAttached(session: MuxingSession) {
        val audio = session.preparedAudio ?: return
        if (!session.muxerStarted || session.audioTrackIndex < 0) return

        val audioInfo = MediaCodec.BufferInfo()
        for (packet in audio.packets) {
            currentCoroutineContext().ensureActive()
            audioInfo.set(0, packet.bytes.size, packet.ptsUs, packet.flags)
            session.muxer.writeSampleData(
                session.audioTrackIndex,
                ByteBuffer.wrap(packet.bytes),
                audioInfo,
            )
        }
    }

    private suspend fun prepareOptionalAudio(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        totalFrames: Int,
        onProgress: (ConversionProgress) -> Unit,
    ): Pair<PreparedAudio?, String?> {
        if (!settings.includeAudio || !metadata.hasAudio) return null to null
        onProgress(
            ConversionProgress(
                0,
                totalFrames,
                appContext.getString(R.string.progress_preparing_audio),
            )
        )
        val attempt = runCatching {
            prepareAudioTrack(metadata, settings.startMs * 1_000L, settings.endMs * 1_000L)
        }
        return if (attempt.isSuccess) {
            attempt.getOrNull() to null
        } else {
            null to appContext.getString(R.string.notice_audio_omitted_unsupported)
        }
    }

    private fun createVideoFormat(
        codecMime: String,
        width: Int,
        height: Int,
        bitrate: Int,
        fps: Int,
    ): MediaFormat =
        MediaFormat.createVideoFormat(codecMime, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

    private suspend fun dequeueInputBufferCancellable(codec: MediaCodec): Int {
        var idx = -1
        while (idx < 0) {
            currentCoroutineContext().ensureActive()
            idx = codec.dequeueInputBuffer(10_000L)
        }
        return idx
    }

    private fun selectVideoMime(preferredMime: String): String {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val hasPreferred =
            list.codecInfos.any { info ->
                info.isEncoder &&
                    info.supportedTypes.any { it.equals(preferredMime, ignoreCase = true) }
            }
        return if (hasPreferred) preferredMime else MediaFormat.MIMETYPE_VIDEO_VP8
    }

    private fun createVideoEncoder(mime: String): MediaCodec = runCatching {
        MediaCodec.createEncoderByType(mime)
    }
        .recoverCatching { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_VP8) }
        .getOrElse { MediaCodec.createByCodecName("c2.android.vp8.encoder") }

    private suspend fun prepareAudioTrack(
        metadata: VideoMetadata,
        startUs: Long,
        endUs: Long,
    ): PreparedAudio? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, metadata.uri, null)
            val audioTrack = findFirstAudioTrack(extractor)
            val srcFormat = audioTrack?.let { extractor.getTrackFormat(it) }
            val srcMime = srcFormat?.getString(MediaFormat.KEY_MIME)

            return if (audioTrack == null || srcFormat == null || srcMime == null) {
                null
            } else {
                extractor.selectTrack(audioTrack)
                if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val isWebmAudio =
                    srcMime.equals(MediaFormat.MIMETYPE_AUDIO_VORBIS, ignoreCase = true) ||
                        srcMime.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, ignoreCase = true)
                if (isWebmAudio) {
                    passthroughAudio(extractor, srcFormat, startUs, endUs)
                } else {
                    transcodeAudioToOpus(extractor, srcFormat, srcMime, startUs, endUs)
                }
            }
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun findFirstAudioTrack(extractor: MediaExtractor): Int? =
        (0 until extractor.trackCount).firstOrNull { index ->
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
            mime?.startsWith("audio/") == true
        }

    private suspend fun passthroughAudio(
        extractor: MediaExtractor,
        srcFormat: MediaFormat,
        startUs: Long,
        endUs: Long,
    ): PreparedAudio {
        val packets = ArrayList<EncodedAudioPacket>()
        val buf = ByteBuffer.allocate(256 * 1024)
        var sampleSize = extractor.readSampleData(buf, 0)
        while (sampleSize >= 0 && extractor.sampleTime <= endUs) {
            currentCoroutineContext().ensureActive()
            val ptsUs = extractor.sampleTime
            if (ptsUs >= startUs) {
                val bytes = ByteArray(sampleSize)
                buf.position(0)
                buf.get(bytes, 0, sampleSize)
                packets.add(
                    EncodedAudioPacket(
                        bytes,
                        (ptsUs - startUs).coerceAtLeast(0L),
                        extractor.sampleFlags,
                    )
                )
            }
            extractor.advance()
            sampleSize = extractor.readSampleData(buf, 0)
        }
        return PreparedAudio(srcFormat, packets)
    }

    private suspend fun transcodeAudioToOpus(
        extractor: MediaExtractor,
        srcFormat: MediaFormat,
        srcMime: String,
        startUs: Long,
        endUs: Long,
    ): PreparedAudio {
        val opusConfig = createOpusFormat(srcFormat)
        val decoder = MediaCodec.createDecoderByType(srcMime)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            decoder.configure(srcFormat, null, null, 0)
            encoder.configure(opusConfig, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            decoder.start()
            encoder.start()

            val packets = ArrayList<EncodedAudioPacket>()
            val state = AudioTranscodeState()
            val decInfo = MediaCodec.BufferInfo()

            while (!state.encodedDone) {
                currentCoroutineContext().ensureActive()
                if (!state.inputDone) {
                    state.inputDone = pumpAudioExtractor(extractor, decoder, endUs)
                }
                if (!state.decodedDone) {
                    state.decodedDone =
                        pumpAudioDecoderToEncoder(decoder, encoder, decInfo, startUs)
                }
                pumpAudioEncoderOutput(encoder, state, packets)
            }
            return PreparedAudio(state.outputFormat ?: encoder.outputFormat, packets)
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }

    private fun createOpusFormat(srcFormat: MediaFormat): MediaFormat {
        val sampleRate =
            if (srcFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                48_000
            }
        val channelCount =
            if (srcFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            } else {
                2
            }
        // Opus requires 8000, 12000, 16000, 24000, or 48000 Hz.
        val opusSampleRate =
            if (sampleRate in listOf(8000, 12000, 16000, 24000, 48000)) sampleRate else 48_000
        require(sampleRate == opusSampleRate) {
            "Audio sample rate $sampleRate Hz requires resampling for Opus"
        }
        return MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                opusSampleRate,
                channelCount,
            )
            .apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            }
    }

    private fun pumpAudioExtractor(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        endUs: Long,
    ): Boolean {
        val decIn = decoder.dequeueInputBuffer(5_000L)
        if (decIn < 0) return false

        val buf =
            checkNotNull(decoder.getInputBuffer(decIn)) {
                "Decoder returned null input buffer at index $decIn"
            }
        val sampleSize = extractor.readSampleData(buf, 0)
        val pts = extractor.sampleTime
        val reachedEnd = sampleSize < 0 || pts > endUs
        if (reachedEnd) {
            decoder.queueInputBuffer(decIn, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } else {
            decoder.queueInputBuffer(decIn, 0, sampleSize, pts, extractor.sampleFlags)
            extractor.advance()
        }
        return reachedEnd
    }

    private suspend fun pumpAudioDecoderToEncoder(
        decoder: MediaCodec,
        encoder: MediaCodec,
        decInfo: MediaCodec.BufferInfo,
        startUs: Long,
    ): Boolean {
        val decOut = decoder.dequeueOutputBuffer(decInfo, 5_000L)
        if (decOut < 0) return false

        val pcmBuf =
            checkNotNull(decoder.getOutputBuffer(decOut)) {
                "Decoder returned null output buffer at index $decOut"
            }
        if (decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
            val encIn = dequeueInputBufferCancellable(encoder)
            val encInBuf =
                checkNotNull(encoder.getInputBuffer(encIn)) {
                    "Audio encoder returned null input buffer at index $encIn"
                }
            encInBuf.clear()
            pcmBuf.position(decInfo.offset)
            val toCopy = minOf(decInfo.size, encInBuf.remaining())
            pcmBuf.limit(decInfo.offset + toCopy)
            encInBuf.put(pcmBuf)
            encoder.queueInputBuffer(
                encIn,
                0,
                toCopy,
                (decInfo.presentationTimeUs - startUs).coerceAtLeast(0L),
                0,
            )
        }
        decoder.releaseOutputBuffer(decOut, false)

        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
        if (isEos) {
            val encIn = dequeueInputBufferCancellable(encoder)
            encoder.queueInputBuffer(encIn, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        return isEos
    }

    private fun pumpAudioEncoderOutput(
        encoder: MediaCodec,
        state: AudioTranscodeState,
        packets: MutableList<EncodedAudioPacket>,
    ) {
        val encOut = encoder.dequeueOutputBuffer(state.buffer, 5_000L)
        when {
            encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                state.outputFormat = encoder.outputFormat
            }

            encOut >= 0 -> {
                val outBuf =
                    checkNotNull(encoder.getOutputBuffer(encOut)) {
                        "Audio encoder returned null output buffer at index $encOut"
                    }
                val info = state.buffer
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    val bytes = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.get(bytes, 0, info.size)
                    packets.add(EncodedAudioPacket(bytes, info.presentationTimeUs, info.flags))
                }
                encoder.releaseOutputBuffer(encOut, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    state.encodedDone = true
                }
            }
        }
    }
}
