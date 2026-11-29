// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.conversion.util.YuvConverter
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/**
 * Pure Kotlin + Android `MediaCodec`/`MediaMuxer` WebM encoder (VP8 or VP9 video,
 * plus optional Vorbis/Opus audio with graceful video-only fallback).
 */
class WebmTranscoder(
    context: Context,
) {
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

    suspend fun transcode(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        outputFile: File,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult {
        val (targetWidth, targetHeight) = GeometryUtils.computeScaledDimensions(
            sourceWidth = metadata.width,
            sourceHeight = metadata.height,
            rotationDegrees = metadata.rotationDegrees,
            maxDimensionPx = settings.maxDimensionPx,
            alignment = 2,
        )
        val timestampsUs = GeometryUtils.computeSampleTimestampsUs(
            startMs = settings.startMs,
            endMs = settings.endMs,
            fps = settings.fps,
        )
        val frameDurationUs = (1_000_000.0 / settings.fps.toDouble()).roundToLong().coerceAtLeast(1L)
        val bitrate = GeometryUtils.estimateWebmBitrateBps(
            width = targetWidth,
            height = targetHeight,
            fps = settings.fps,
            quality = settings.quality,
        )

        var audioNotice: String? = null
        val preparedAudio: PreparedAudio? = if (settings.includeAudio && metadata.hasAudio) {
            onProgress(ConversionProgress(0, timestampsUs.size, "Preparing audio track..."))
            val attempt = runCatching {
                prepareAudioTrack(metadata, settings.startMs * 1_000L, settings.endMs * 1_000L)
            }
            if (attempt.isSuccess) {
                attempt.getOrNull()
            } else {
                audioNotice = "Audio omitted (device lacks compatible WebM audio encoding for this track)."
                null
            }
        } else {
            null
        }

        val codecMime = selectVideoMime(settings.webmCodec.mimeType)
        val videoFormat = MediaFormat.createVideoFormat(codecMime, targetWidth, targetHeight).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, settings.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            encoder = createVideoEncoder(codecMime)
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)
            var videoTrackIndex = -1
            var audioTrackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()
            val argbPixels = IntArray(targetWidth * targetHeight)
            var outputEos = false

            fun drainEncoder(endOfStream: Boolean) {
                val timeoutUs = if (endOfStream) 10_000L else 0L
                while (true) {
                    val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    when {
                        outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream || outputEos) break
                        }

                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Video output format changed after muxer started" }
                            videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                            if (preparedAudio != null && preparedAudio.packets.isNotEmpty()) {
                                val addedAudio = runCatching { muxer.addTrack(preparedAudio.format) }
                                if (addedAudio.isSuccess) {
                                    audioTrackIndex = addedAudio.getOrThrow()
                                } else {
                                    audioNotice = "Audio omitted (muxer rejected audio track format)."
                                }
                            }
                            muxer.start()
                            muxerStarted = true
                        }

                        outputIndex >= 0 -> {
                            val encodedData = encoder.getOutputBuffer(outputIndex)
                                ?: throw IllegalStateException("Null encoder output buffer")
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size > 0) {
                                check(muxerStarted && videoTrackIndex >= 0) {
                                    "Muxer not started before receiving encoded video sample"
                                }
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                            }
                            encoder.releaseOutputBuffer(outputIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputEos = true
                                break
                            }
                        }
                    }
                }
            }

            VideoFrameExtractor.extractFrames(
                context = appContext,
                uri = metadata.uri,
                timestampsUs = timestampsUs,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
            ) { index, total, bitmap ->
                currentCoroutineContext().ensureActive()
                bitmap.getPixels(argbPixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)

                val inputIndex = dequeueInputBufferCancellable(encoder)
                val inputImage = encoder.getInputImage(inputIndex)
                    ?: throw IllegalStateException("Encoder did not provide YUV InputImage")
                try {
                    val planes = inputImage.planes
                    YuvConverter.argbToYuv420(
                        argb = argbPixels,
                        width = targetWidth,
                        height = targetHeight,
                        yOut = planes[0].buffer,
                        uOut = planes[1].buffer,
                        vOut = planes[2].buffer,
                        yRowStride = planes[0].rowStride,
                        uvRowStride = planes[1].rowStride,
                        uvPixelStride = planes[1].pixelStride,
                    )
                } finally {
                    inputImage.close()
                }

                val ptsUs = index * frameDurationUs
                encoder.queueInputBuffer(inputIndex, 0, 0, ptsUs, 0)
                drainEncoder(endOfStream = false)

                onProgress(
                    ConversionProgress(
                        currentFrame = index + 1,
                        totalFrames = total,
                        statusText = "Encoding WebM frame ${index + 1} of $total",
                    ),
                )
            }

            val eosInputIndex = dequeueInputBufferCancellable(encoder)
            encoder.queueInputBuffer(
                eosInputIndex,
                0,
                0,
                timestampsUs.size * frameDurationUs,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            drainEncoder(endOfStream = true)

            if (muxerStarted && audioTrackIndex >= 0 && preparedAudio != null) {
                val audioInfo = MediaCodec.BufferInfo()
                for (packet in preparedAudio.packets) {
                    currentCoroutineContext().ensureActive()
                    val buf = ByteBuffer.wrap(packet.bytes)
                    audioInfo.set(0, packet.bytes.size, packet.ptsUs, packet.flags)
                    muxer.writeSampleData(audioTrackIndex, buf, audioInfo)
                }
            }

            if (muxerStarted) {
                muxer.stop()
                muxerStarted = false
            }

            return ConversionResult(
                file = outputFile,
                format = OutputFormat.WEBM,
                width = targetWidth,
                height = targetHeight,
                frameCount = timestampsUs.size,
                durationMs = (settings.endMs - settings.startMs).coerceAtLeast(100L),
                fileSizeBytes = outputFile.length(),
                audioIncluded = audioTrackIndex >= 0,
                audioOmittedNotice = audioNotice,
            )
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            throw t
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
        }
    }

    private suspend fun dequeueInputBufferCancellable(codec: MediaCodec): Int {
        while (true) {
            currentCoroutineContext().ensureActive()
            val idx = codec.dequeueInputBuffer(10_000L)
            if (idx >= 0) return idx
        }
    }

    private fun selectVideoMime(preferredMime: String): String {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val hasPreferred = list.codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(preferredMime, ignoreCase = true) }
        }
        return if (hasPreferred) preferredMime else MediaFormat.MIMETYPE_VIDEO_VP8
    }

    private fun createVideoEncoder(mime: String): MediaCodec {
        return runCatching { MediaCodec.createEncoderByType(mime) }
            .recoverCatching { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_VP8) }
            .getOrElse { MediaCodec.createByCodecName("c2.android.vp8.encoder") }
    }

    private suspend fun prepareAudioTrack(
        metadata: VideoMetadata,
        startUs: Long,
        endUs: Long,
    ): PreparedAudio? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, metadata.uri, null)
            var audioTrack = -1
            var srcFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    srcFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || srcFormat == null) return null
            extractor.selectTrack(audioTrack)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val srcMime = srcFormat.getString(MediaFormat.KEY_MIME) ?: return null
            if (srcMime.equals(MediaFormat.MIMETYPE_AUDIO_VORBIS, ignoreCase = true) ||
                srcMime.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, ignoreCase = true)
            ) {
                return passthroughAudio(extractor, srcFormat, startUs, endUs)
            }
            return transcodeAudioToOpus(extractor, srcFormat, srcMime, startUs, endUs)
        } finally {
            runCatching { extractor.release() }
        }
    }

    private suspend fun passthroughAudio(
        extractor: MediaExtractor,
        srcFormat: MediaFormat,
        startUs: Long,
        endUs: Long,
    ): PreparedAudio {
        val packets = ArrayList<EncodedAudioPacket>()
        val buf = ByteBuffer.allocate(256 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val sampleSize = extractor.readSampleData(buf, 0)
            if (sampleSize < 0) break
            val ptsUs = extractor.sampleTime
            if (ptsUs > endUs) break
            if (ptsUs >= startUs) {
                val bytes = ByteArray(sampleSize)
                buf.position(0)
                buf.get(bytes, 0, sampleSize)
                packets.add(
                    EncodedAudioPacket(
                        bytes = bytes,
                        ptsUs = (ptsUs - startUs).coerceAtLeast(0L),
                        flags = extractor.sampleFlags,
                    ),
                )
            }
            extractor.advance()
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
        val sampleRate = if (srcFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            48_000
        }
        val channelCount = if (srcFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
        } else {
            2
        }
        // Opus requires 8000, 12000, 16000, 24000, or 48000 Hz.
        val opusSampleRate = if (sampleRate in listOf(8000, 12000, 16000, 24000, 48000)) sampleRate else 48000
        require(sampleRate == opusSampleRate) {
            "Audio sample rate $sampleRate Hz requires resampling for Opus"
        }

        val decoder = MediaCodec.createDecoderByType(srcMime)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            val opusCfg = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                opusSampleRate,
                channelCount,
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            }
            decoder.configure(srcFormat, null, null, 0)
            encoder.configure(opusCfg, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            decoder.start()
            encoder.start()

            val packets = ArrayList<EncodedAudioPacket>()
            var finalFormat: MediaFormat? = null
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var extractorDone = false
            var decoderDone = false
            var encoderDone = false

            while (!encoderDone) {
                currentCoroutineContext().ensureActive()

                if (!extractorDone) {
                    val decIn = decoder.dequeueInputBuffer(5_000L)
                    if (decIn >= 0) {
                        val buf = checkNotNull(decoder.getInputBuffer(decIn)) {
                            "Decoder returned null input buffer at index $decIn"
                        }
                        val sampleSize = extractor.readSampleData(buf, 0)
                        val pts = extractor.sampleTime
                        if (sampleSize < 0 || pts > endUs) {
                            decoder.queueInputBuffer(decIn, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            decoder.queueInputBuffer(decIn, 0, sampleSize, pts, extractor.sampleFlags)
                            extractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val decOut = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                    if (decOut >= 0) {
                        val pcmBuf = checkNotNull(decoder.getOutputBuffer(decOut)) {
                            "Decoder returned null output buffer at index $decOut"
                        }
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
                            val encIn = dequeueInputBufferCancellable(encoder)
                            val encInBuf = checkNotNull(encoder.getInputBuffer(encIn)) {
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
                        if (isEos) {
                            val encIn = dequeueInputBufferCancellable(encoder)
                            encoder.queueInputBuffer(encIn, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decoderDone = true
                        }
                    }
                }

                val encOut = encoder.dequeueOutputBuffer(encInfo, 5_000L)
                when {
                    encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        finalFormat = encoder.outputFormat
                    }

                    encOut >= 0 -> {
                        val outBuf = checkNotNull(encoder.getOutputBuffer(encOut)) {
                            "Audio encoder returned null output buffer at index $encOut"
                        }
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0) {
                            val bytes = ByteArray(encInfo.size)
                            outBuf.position(encInfo.offset)
                            outBuf.get(bytes, 0, encInfo.size)
                            packets.add(EncodedAudioPacket(bytes, encInfo.presentationTimeUs, encInfo.flags))
                        }
                        encoder.releaseOutputBuffer(encOut, false)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                        }
                    }
                }
            }

            val resolvedFormat = finalFormat ?: encoder.outputFormat
            return PreparedAudio(resolvedFormat, packets)
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }
}
