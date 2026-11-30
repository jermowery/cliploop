// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.mowery.cliploop.conversion.util.YuvConverter
import java.io.File

/**
 * Generates real H.264/AVC MP4 test clips on Android using [MediaCodec] and [MediaMuxer] so
 * instrumentation tests can verify hardware decoding, sparse GOPs, rotation hints, and FGS paths
 * without checking binary fixture files into source control.
 */
internal object TestVideoGenerator {

    fun generateMp4(
        outputFile: File,
        width: Int = 320,
        height: Int = 240,
        fps: Int = 15,
        frameCount: Int = 30,
        iFrameIntervalSec: Int = 10,
        orientationHint: Int = 0,
        renderFrame: (frameIndex: Int, argbOut: IntArray) -> Unit,
    ) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) {
            outputFile.delete()
        }

        val format =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec)
            }

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            encoder =
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            muxer =
                MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    .apply {
                        if (orientationHint != 0) {
                            setOrientationHint(orientationHint)
                        }
                    }

            val bufferInfo = MediaCodec.BufferInfo()
            val pixels = IntArray(width * height)
            val frameDurationUs = 1_000_000L / fps.toLong()
            var trackIndex = -1

            for (frameIndex in 0 until frameCount) {
                renderFrame(frameIndex, pixels)
                val inIdx = dequeueInputBufferWithRetry(encoder)
                val inputBufferSize =
                    encoder.getInputBuffer(inIdx)?.capacity() ?: (width * height * 3 / 2)
                val inputImage =
                    checkNotNull(encoder.getInputImage(inIdx)) {
                        "Encoder did not provide YUV InputImage"
                    }
                try {
                    val planes = inputImage.planes
                    YuvConverter.argbToYuv420(
                        argb = pixels,
                        width = width,
                        height = height,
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
                encoder.queueInputBuffer(
                    inIdx,
                    0,
                    inputBufferSize,
                    frameIndex * frameDurationUs,
                    0,
                )
                val state =
                    drainEncoder(
                        encoder = encoder,
                        muxer = muxer,
                        bufferInfo = bufferInfo,
                        trackIndex = trackIndex,
                        muxerStarted = muxerStarted,
                        endOfStream = false,
                    )
                trackIndex = state.first
                muxerStarted = state.second
            }

            val eosIdx = dequeueInputBufferWithRetry(encoder)
            encoder.queueInputBuffer(
                eosIdx,
                0,
                0,
                frameCount * frameDurationUs,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            val finalState =
                drainEncoder(
                    encoder = encoder,
                    muxer = muxer,
                    bufferInfo = bufferInfo,
                    trackIndex = trackIndex,
                    muxerStarted = muxerStarted,
                    endOfStream = true,
                )
            muxerStarted = finalState.second
            if (muxerStarted) {
                muxer.stop()
                muxerStarted = false
            }
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
        }
    }

    private fun dequeueInputBufferWithRetry(codec: MediaCodec): Int {
        repeat(200) {
            val idx = codec.dequeueInputBuffer(10_000L)
            if (idx >= 0) return idx
        }
        error("Timed out waiting for encoder input buffer")
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        trackIndex: Int,
        muxerStarted: Boolean,
        endOfStream: Boolean,
    ): Pair<Int, Boolean> {
        var activeTrack = trackIndex
        var started = muxerStarted
        val timeoutUs = if (endOfStream) 10_000L else 0L
        var done = false
        var idlePolls = 0

        while (!done) {
            val outIdx = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idlePolls > 200) {
                        done = true
                    }
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!started) { "Encoder output format changed after muxer started" }
                    activeTrack = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    started = true
                }
                outIdx >= 0 -> {
                    idlePolls = 0
                    val encodedData =
                        checkNotNull(encoder.getOutputBuffer(outIdx)) {
                            "Null encoder output buffer"
                        }
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0
                    }
                    if (bufferInfo.size > 0) {
                        check(started && activeTrack >= 0) {
                            "Muxer not started before encoded video sample"
                        }
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(activeTrack, encodedData, bufferInfo)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        done = true
                    }
                }
            }
        }
        return activeTrack to started
    }
}
