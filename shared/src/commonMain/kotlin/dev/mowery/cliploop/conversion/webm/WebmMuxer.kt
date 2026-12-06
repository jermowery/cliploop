// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webm

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.io.ByteSink
import dev.mowery.cliploop.conversion.io.writeAscii

/** Supported WebM video track codecs. */
enum class WebmVideoTrackCodec(val codecId: String) {
    VP8("V_VP8"),
    VP9("V_VP9"),
}

/** Optional Opus audio track configuration for [WebmMuxerConfig]. */
class WebmAudioConfig(
    val sampleRate: Int = 48_000,
    val channels: Int = 2,
    val codecPrivate: ByteArray? = null,
)

/** Configuration for [WebmMuxer]. */
class WebmMuxerConfig(
    val width: Int,
    val height: Int,
    val videoCodec: WebmVideoTrackCodec = WebmVideoTrackCodec.VP8,
    val audioConfig: WebmAudioConfig? = null,
)

/**
 * Pure Kotlin EBML/Matroska WebM muxer writing an EBML header (`DocType = "webm"`), `Segment`,
 * `Info`, `Tracks` (`V_VP8`/`V_VP9` + optional `A_OPUS` with `CodecPrivate`), `Cluster` +
 * `SimpleBlock` frames (relative int16 timecodes and keyframe flags), and a `Cues` seek index.
 */
class WebmMuxer(
    private val output: ByteSink,
    private val config: WebmMuxerConfig,
) : AutoCloseable {

    private class CountingSink(private val delegate: ByteSink) : ByteSink {
        var bytesWritten: Long = 0L
            private set

        override fun writeByte(value: Int) {
            delegate.writeByte(value)
            bytesWritten++
        }

        override fun writeBytes(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ) {
            delegate.writeBytes(bytes, offset, length)
            bytesWritten += length.toLong()
        }

        override fun flush() {
            delegate.flush()
        }
    }

    private data class CueEntry(
        val timeMs: Long,
        val trackNumber: Int,
        val clusterPosition: Long,
    )

    private val segmentSink = CountingSink(output)
    private val clusterSink = ByteArraySink(16 * 1024)
    private val cues = ArrayList<CueEntry>()

    private var clusterTimestampMs: Long = -1L
    private var clusterHasFrames: Boolean = false
    private var clusterHasCue: Boolean = false
    private var finished: Boolean = false

    init {
        require(config.width > 0 && config.height > 0) {
            "WebM dimensions must be positive: ${config.width}x${config.height}"
        }
        config.audioConfig?.let { audio ->
            require(audio.sampleRate > 0) {
                "WebM audioSampleRate must be positive: ${audio.sampleRate}"
            }
            require(audio.channels in 1..8) {
                "WebM audioChannels must be in 1..8: ${audio.channels}"
            }
        }

        writeEbmlHeader()
        // Open Segment with 8-byte unknown size so streaming ByteSink needs no back-patching.
        writeElementId(output, ID_SEGMENT)
        writeInt64Be(output, UNKNOWN_SIZE_VINT)
        writeSegmentInfo()
        writeTracks()
    }

    /** Appends an encoded VP8/VP9 video frame at [timestampUs]. */
    fun addVideoChunk(
        data: ByteArray,
        timestampUs: Long,
        isKeyframe: Boolean,
    ) {
        check(!finished) { "WebmMuxer is already finished" }
        require(data.isNotEmpty()) { "Video chunk payload must not be empty" }
        writeFrame(
            trackNumber = VIDEO_TRACK_NUMBER,
            data = data,
            timestampUs = timestampUs,
            isKeyframe = isKeyframe,
        )
    }

    /** Appends an encoded Opus audio packet at [timestampUs]. */
    fun addAudioChunk(
        data: ByteArray,
        timestampUs: Long,
    ) {
        check(!finished) { "WebmMuxer is already finished" }
        requireNotNull(config.audioConfig) { "Cannot add audio chunk when audioConfig is null" }
        require(data.isNotEmpty()) { "Audio chunk payload must not be empty" }
        writeFrame(
            trackNumber = AUDIO_TRACK_NUMBER,
            data = data,
            timestampUs = timestampUs,
            isKeyframe = true,
        )
    }

    /** Flushes any pending cluster, writes the `Cues` index, and flushes the sink. */
    fun finish() {
        if (finished) return
        finished = true
        flushCluster()
        writeCues()
        segmentSink.flush()
    }

    override fun close() {
        finish()
    }

    private fun writeFrame(
        trackNumber: Int,
        data: ByteArray,
        timestampUs: Long,
        isKeyframe: Boolean,
    ) {
        val frameMs = (timestampUs / 1_000L).coerceAtLeast(0L)
        if (shouldStartNewCluster(trackNumber, frameMs, isKeyframe)) {
            flushCluster()
            clusterTimestampMs = frameMs
            writeUintElement(clusterSink, ID_CLUSTER_TIMESTAMP, clusterTimestampMs)
        }

        if (trackNumber == VIDEO_TRACK_NUMBER && isKeyframe && !clusterHasCue) {
            cues.add(
                CueEntry(
                    timeMs = clusterTimestampMs,
                    trackNumber = VIDEO_TRACK_NUMBER,
                    clusterPosition = segmentSink.bytesWritten,
                )
            )
            clusterHasCue = true
        }

        val relativeMs = (frameMs - clusterTimestampMs).toInt()
        val blockPayloadSize = 1 + 2 + 1 + data.size
        writeElementId(clusterSink, ID_SIMPLE_BLOCK)
        writeVintSize(clusterSink, blockPayloadSize.toLong())
        clusterSink.writeByte(0x80 or trackNumber) // VINT track number (1 or 2)
        clusterSink.writeByte((relativeMs ushr 8) and 0xFF)
        clusterSink.writeByte(relativeMs and 0xFF)
        clusterSink.writeByte(if (isKeyframe) 0x80 else 0x00)
        clusterSink.writeBytes(data)
        clusterHasFrames = true
    }

    private fun shouldStartNewCluster(
        trackNumber: Int,
        frameMs: Long,
        isKeyframe: Boolean,
    ): Boolean {
        if (!clusterHasFrames) return true
        val relMs = frameMs - clusterTimestampMs
        val outOfRange = relMs > MAX_CLUSTER_DURATION_MS || relMs < Short.MIN_VALUE
        val keyframeSplit = trackNumber == VIDEO_TRACK_NUMBER && isKeyframe && relMs >= 0L
        return outOfRange || keyframeSplit
    }

    private fun flushCluster() {
        if (!clusterHasFrames) return
        val bytes = clusterSink.toByteArray()
        writeMasterElement(segmentSink, ID_CLUSTER, bytes)
        clusterSink.reset()
        clusterHasFrames = false
        clusterHasCue = false
    }

    private fun writeEbmlHeader() {
        val body = ByteArraySink(64)
        writeUintElement(body, ID_EBML_VERSION, 1L)
        writeUintElement(body, ID_EBML_READ_VERSION, 1L)
        writeUintElement(body, ID_EBML_MAX_ID_LENGTH, 4L)
        writeUintElement(body, ID_EBML_MAX_SIZE_LENGTH, 8L)
        writeStringElement(body, ID_DOC_TYPE, "webm")
        writeUintElement(body, ID_DOC_TYPE_VERSION, 4L)
        writeUintElement(body, ID_DOC_TYPE_READ_VERSION, 2L)
        writeMasterElement(output, ID_EBML, body.toByteArray())
    }

    private fun writeSegmentInfo() {
        val body = ByteArraySink(64)
        writeUintElement(body, ID_TIMESTAMP_SCALE, TIMESTAMP_SCALE_NS)
        writeStringElement(body, ID_MUXING_APP, APP_NAME)
        writeStringElement(body, ID_WRITING_APP, APP_NAME)
        writeMasterElement(segmentSink, ID_INFO, body.toByteArray())
    }

    private fun writeTracks() {
        val tracksBody = ByteArraySink(256)
        writeVideoTrack(tracksBody)
        config.audioConfig?.let { audio -> writeAudioTrack(tracksBody, audio) }
        writeMasterElement(segmentSink, ID_TRACKS, tracksBody.toByteArray())
    }

    private fun writeVideoTrack(tracksBody: ByteSink) {
        val videoBody = ByteArraySink(16)
        writeUintElement(videoBody, ID_PIXEL_WIDTH, config.width.toLong())
        writeUintElement(videoBody, ID_PIXEL_HEIGHT, config.height.toLong())

        val entryBody = ByteArraySink(64)
        writeUintElement(entryBody, ID_TRACK_NUMBER, VIDEO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_UID, VIDEO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_TYPE, TRACK_TYPE_VIDEO)
        writeUintElement(entryBody, ID_FLAG_LACING, 0L)
        writeStringElement(entryBody, ID_CODEC_ID, config.videoCodec.codecId)
        writeMasterElement(entryBody, ID_VIDEO, videoBody.toByteArray())
        writeMasterElement(tracksBody, ID_TRACK_ENTRY, entryBody.toByteArray())
    }

    private fun writeAudioTrack(
        tracksBody: ByteSink,
        audio: WebmAudioConfig,
    ) {
        val audioBody = ByteArraySink(32)
        writeFloat64Element(audioBody, ID_SAMPLING_FREQUENCY, audio.sampleRate.toDouble())
        writeUintElement(audioBody, ID_CHANNELS, audio.channels.toLong())

        val codecPrivate =
            audio.codecPrivate?.takeIf { it.isNotEmpty() }
                ?: buildDefaultOpusHead(audio.channels, audio.sampleRate)

        val entryBody = ByteArraySink(96)
        writeUintElement(entryBody, ID_TRACK_NUMBER, AUDIO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_UID, AUDIO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_TYPE, TRACK_TYPE_AUDIO)
        writeUintElement(entryBody, ID_FLAG_LACING, 0L)
        writeStringElement(entryBody, ID_CODEC_ID, "A_OPUS")
        writeBinaryElement(entryBody, ID_CODEC_PRIVATE, codecPrivate)
        writeUintElement(entryBody, ID_CODEC_DELAY, 0L)
        writeUintElement(entryBody, ID_SEEK_PRE_ROLL, OPUS_SEEK_PRE_ROLL_NS)
        writeMasterElement(entryBody, ID_AUDIO, audioBody.toByteArray())
        writeMasterElement(tracksBody, ID_TRACK_ENTRY, entryBody.toByteArray())
    }

    private fun writeCues() {
        if (cues.isEmpty()) return
        val cuesBody = ByteArraySink(cues.size * 24)
        for (cue in cues) {
            val posBody = ByteArraySink(16)
            writeUintElement(posBody, ID_CUE_TRACK, cue.trackNumber.toLong())
            writeUintElement(posBody, ID_CUE_CLUSTER_POSITION, cue.clusterPosition)

            val pointBody = ByteArraySink(32)
            writeUintElement(pointBody, ID_CUE_TIME, cue.timeMs)
            writeMasterElement(pointBody, ID_CUE_TRACK_POSITIONS, posBody.toByteArray())
            writeMasterElement(cuesBody, ID_CUE_POINT, pointBody.toByteArray())
        }
        writeMasterElement(segmentSink, ID_CUES, cuesBody.toByteArray())
    }

    private fun buildDefaultOpusHead(
        channels: Int,
        sampleRate: Int,
    ): ByteArray {
        val out = ByteArraySink(19)
        out.writeAscii("OpusHead")
        out.writeByte(1) // Version
        out.writeByte(channels)
        // Pre-skip (LE uint16) = 0
        out.writeByte(0)
        out.writeByte(0)
        // Input sample rate (LE uint32)
        out.writeByte(sampleRate and 0xFF)
        out.writeByte((sampleRate ushr 8) and 0xFF)
        out.writeByte((sampleRate ushr 16) and 0xFF)
        out.writeByte((sampleRate ushr 24) and 0xFF)
        // Output gain (LE int16) = 0, channel mapping family = 0
        out.writeByte(0)
        out.writeByte(0)
        out.writeByte(0)
        return out.toByteArray()
    }

    private fun writeMasterElement(
        sink: ByteSink,
        id: Int,
        payload: ByteArray,
    ) {
        writeBinaryElement(sink, id, payload)
    }

    private fun writeBinaryElement(
        sink: ByteSink,
        id: Int,
        payload: ByteArray,
    ) {
        writeElementId(sink, id)
        writeVintSize(sink, payload.size.toLong())
        sink.writeBytes(payload)
    }

    private fun writeStringElement(
        sink: ByteSink,
        id: Int,
        value: String,
    ) {
        val bytes = value.encodeToByteArray()
        writeBinaryElement(sink, id, bytes)
    }

    private fun writeUintElement(
        sink: ByteSink,
        id: Int,
        value: Long,
    ) {
        val byteCount = uintByteCount(value)
        writeElementId(sink, id)
        writeVintSize(sink, byteCount.toLong())
        for (shift in (byteCount - 1) downTo 0) {
            sink.writeByte(((value ushr (shift * 8)) and 0xFFL).toInt())
        }
    }

    private fun writeFloat64Element(
        sink: ByteSink,
        id: Int,
        value: Double,
    ) {
        writeElementId(sink, id)
        writeVintSize(sink, 8L)
        writeInt64Be(sink, value.toRawBits())
    }

    private fun uintByteCount(value: Long): Int {
        var remaining = value ushr 8
        var count = 1
        while (remaining != 0L && count < 8) {
            remaining = remaining ushr 8
            count++
        }
        return count
    }

    private fun writeElementId(
        sink: ByteSink,
        id: Int,
    ) {
        when {
            (id ushr 24) != 0 -> {
                sink.writeByte((id ushr 24) and 0xFF)
                sink.writeByte((id ushr 16) and 0xFF)
                sink.writeByte((id ushr 8) and 0xFF)
                sink.writeByte(id and 0xFF)
            }
            (id ushr 16) != 0 -> {
                sink.writeByte((id ushr 16) and 0xFF)
                sink.writeByte((id ushr 8) and 0xFF)
                sink.writeByte(id and 0xFF)
            }
            (id ushr 8) != 0 -> {
                sink.writeByte((id ushr 8) and 0xFF)
                sink.writeByte(id and 0xFF)
            }
            else -> sink.writeByte(id and 0xFF)
        }
    }

    private fun writeVintSize(
        sink: ByteSink,
        size: Long,
    ) {
        when {
            size <= 0x7EL -> sink.writeByte(0x80 or size.toInt())
            size <= 0x3FFEL -> {
                sink.writeByte(0x40 or ((size ushr 8).toInt() and 0x3F))
                sink.writeByte(size.toInt() and 0xFF)
            }
            size <= 0x1FFFFEL -> {
                sink.writeByte(0x20 or ((size ushr 16).toInt() and 0x1F))
                sink.writeByte((size ushr 8).toInt() and 0xFF)
                sink.writeByte(size.toInt() and 0xFF)
            }
            size <= 0x0FFFFFFEL -> {
                sink.writeByte(0x10 or ((size ushr 24).toInt() and 0x0F))
                sink.writeByte((size ushr 16).toInt() and 0xFF)
                sink.writeByte((size ushr 8).toInt() and 0xFF)
                sink.writeByte(size.toInt() and 0xFF)
            }
            else -> writeInt64Be(sink, 0x0100000000000000L or size)
        }
    }

    private fun writeInt64Be(
        sink: ByteSink,
        value: Long,
    ) {
        for (shift in 7 downTo 0) {
            sink.writeByte(((value ushr (shift * 8)) and 0xFFL).toInt())
        }
    }

    private companion object {
        private const val APP_NAME = "ClipLoop"
        private const val VIDEO_TRACK_NUMBER = 1
        private const val AUDIO_TRACK_NUMBER = 2
        private const val TRACK_TYPE_VIDEO = 1L
        private const val TRACK_TYPE_AUDIO = 2L
        private const val TIMESTAMP_SCALE_NS = 1_000_000L
        private const val OPUS_SEEK_PRE_ROLL_NS = 80_000_000L
        private const val MAX_CLUSTER_DURATION_MS = 30_000L
        private const val UNKNOWN_SIZE_VINT = 0x01FFFFFFFFFFFFFFL

        private const val ID_EBML = 0x1A45DFA3
        private const val ID_EBML_VERSION = 0x4286
        private const val ID_EBML_READ_VERSION = 0x42F7
        private const val ID_EBML_MAX_ID_LENGTH = 0x42F2
        private const val ID_EBML_MAX_SIZE_LENGTH = 0x42F3
        private const val ID_DOC_TYPE = 0x4282
        private const val ID_DOC_TYPE_VERSION = 0x4287
        private const val ID_DOC_TYPE_READ_VERSION = 0x4285

        private const val ID_SEGMENT = 0x18538067
        private const val ID_INFO = 0x1549A966
        private const val ID_TIMESTAMP_SCALE = 0x2AD7B1
        private const val ID_MUXING_APP = 0x4D80
        private const val ID_WRITING_APP = 0x5741

        private const val ID_TRACKS = 0x1654AE6B
        private const val ID_TRACK_ENTRY = 0xAE
        private const val ID_TRACK_NUMBER = 0xD7
        private const val ID_TRACK_UID = 0x73C5
        private const val ID_TRACK_TYPE = 0x83
        private const val ID_FLAG_LACING = 0x9C
        private const val ID_CODEC_ID = 0x86
        private const val ID_CODEC_PRIVATE = 0x63A2
        private const val ID_CODEC_DELAY = 0x56AA
        private const val ID_SEEK_PRE_ROLL = 0x56BB
        private const val ID_VIDEO = 0xE0
        private const val ID_PIXEL_WIDTH = 0xB0
        private const val ID_PIXEL_HEIGHT = 0xBA
        private const val ID_AUDIO = 0xE1
        private const val ID_SAMPLING_FREQUENCY = 0xB5
        private const val ID_CHANNELS = 0x9F

        private const val ID_CLUSTER = 0x1F43B675
        private const val ID_CLUSTER_TIMESTAMP = 0xE7
        private const val ID_SIMPLE_BLOCK = 0xA3

        private const val ID_CUES = 0x1C53BB6B
        private const val ID_CUE_POINT = 0xBB
        private const val ID_CUE_TIME = 0xB3
        private const val ID_CUE_TRACK_POSITIONS = 0xB7
        private const val ID_CUE_TRACK = 0xF7
        private const val ID_CUE_CLUSTER_POSITION = 0xF1
    }
}
