// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webm

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.conversion.io.ByteSink
import dev.mowery.cliploop.conversion.io.writeAscii
import dev.mowery.cliploop.model.WebmCodec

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
    val videoCodec: WebmCodec = WebmCodec.VP8,
    val audioConfig: WebmAudioConfig? = null,
)

/**
 * Pure Kotlin EBML/Matroska WebM muxer writing an EBML header (`DocType = "webm"`), finalized
 * `Segment` with `SeekHead`, `Info` (`Duration`), `Tracks` (`V_VP8`/`V_VP9` + optional `A_OPUS`
 * with `CodecPrivate` and `CodecDelay`), timestamp-sorted interleaved `Cluster` + `SimpleBlock`
 * frames, and a `Cues` seek index.
 *
 * Timestamps are expected in microseconds starting at `0` relative to the clip start.
 */
class WebmMuxer(
    private val output: ByteSink,
    private val config: WebmMuxerConfig,
) : AutoCloseable {

    private data class MuxedFrame(
        val trackNumber: Int,
        val timestampMs: Long,
        val isKeyframe: Boolean,
        val payload: ByteArray,
        val sequence: Long,
    )

    private data class CueEntry(
        val timeMs: Long,
        val trackNumber: Int,
        val clusterOffsetInClusters: Long,
    )

    private data class ClusterBuildResult(
        val clustersSink: ByteArraySink,
        val cues: List<CueEntry>,
        val durationMs: Long,
    )

    private val frames = ArrayList<MuxedFrame>()
    private var nextSequence: Long = 0L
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
    }

    /** Appends an encoded VP8/VP9 video frame at [timestampUs]. */
    fun addVideoChunk(
        data: ByteArray,
        timestampUs: Long,
        isKeyframe: Boolean,
    ) {
        check(!finished) { "WebmMuxer is already finished" }
        require(timestampUs >= 0L) { "Video timestampUs must be >= 0: $timestampUs" }
        require(data.isNotEmpty()) { "Video chunk payload must not be empty" }
        frames.add(
            MuxedFrame(
                trackNumber = VIDEO_TRACK_NUMBER,
                timestampMs = timestampUsToMs(timestampUs),
                isKeyframe = isKeyframe,
                payload = data.copyOf(),
                sequence = nextSequence++,
            )
        )
    }

    /** Appends an encoded Opus audio packet at [timestampUs]. */
    fun addAudioChunk(
        data: ByteArray,
        timestampUs: Long,
    ) {
        check(!finished) { "WebmMuxer is already finished" }
        requireNotNull(config.audioConfig) { "Cannot add audio chunk when audioConfig is null" }
        require(timestampUs >= 0L) { "Audio timestampUs must be >= 0: $timestampUs" }
        require(data.isNotEmpty()) { "Audio chunk payload must not be empty" }
        frames.add(
            MuxedFrame(
                trackNumber = AUDIO_TRACK_NUMBER,
                timestampMs = timestampUsToMs(timestampUs),
                isKeyframe = true,
                payload = data.copyOf(),
                sequence = nextSequence++,
            )
        )
    }

    /**
     * Sorts frames, computes `Duration`/`SeekHead`/`Cues`, and writes the finalized WebM stream.
     */
    fun finish() {
        if (finished) return
        finished = true

        frames.sortWith(
            compareBy<MuxedFrame> { it.timestampMs }
                .thenBy { it.trackNumber }
                .thenBy { it.sequence }
        )

        val clusterResult = buildClusters()
        val infoSink = buildSegmentInfo(clusterResult.durationMs)
        val tracksSink = buildTracks()
        val seekHeadSink =
            convergeSeekHead(
                infoSize = infoSink.size.toLong(),
                tracksSize = tracksSink.size.toLong(),
                clustersSize = clusterResult.clustersSink.size.toLong(),
                hasCues = clusterResult.cues.isNotEmpty(),
            )
        val clustersBaseOffset =
            seekHeadSink.size.toLong() + infoSink.size.toLong() + tracksSink.size.toLong()
        val cuesSink = buildCues(clusterResult.cues, clustersBaseOffset)
        val segmentSize =
            clustersBaseOffset + clusterResult.clustersSink.size.toLong() + cuesSink.size.toLong()

        writeEbmlHeader()
        writeElementId(output, ID_SEGMENT)
        writeVintSize(output, segmentSize)
        writeSinkBytes(output, seekHeadSink)
        writeSinkBytes(output, infoSink)
        writeSinkBytes(output, tracksSink)
        writeSinkBytes(output, clusterResult.clustersSink)
        writeSinkBytes(output, cuesSink)
        output.flush()
    }

    override fun close() {
        finish()
    }

    private fun buildClusters(): ClusterBuildResult {
        if (frames.isEmpty()) {
            return ClusterBuildResult(
                clustersSink = ByteArraySink(16),
                cues = emptyList(),
                durationMs = 0L,
            )
        }
        val allClusters = ByteArraySink(64 * 1024)
        val cues = ArrayList<CueEntry>()
        val clusterSink = ByteArraySink(16 * 1024)
        var clusterTimestampMs = -1L
        var clusterHasFrames = false
        var clusterHasCue = false

        for (frame in frames) {
            val needNewCluster = shouldStartNewCluster(clusterHasFrames, clusterTimestampMs, frame)
            if (needNewCluster) {
                if (clusterHasFrames) {
                    writeMasterElement(allClusters, ID_CLUSTER, clusterSink)
                    clusterSink.reset()
                }
                clusterTimestampMs = frame.timestampMs
                clusterHasFrames = false
                clusterHasCue = false
                writeUintElement(clusterSink, ID_CLUSTER_TIMESTAMP, clusterTimestampMs)
            }

            if (frame.trackNumber == VIDEO_TRACK_NUMBER && frame.isKeyframe && !clusterHasCue) {
                cues.add(
                    CueEntry(
                        timeMs = frame.timestampMs,
                        trackNumber = VIDEO_TRACK_NUMBER,
                        clusterOffsetInClusters = allClusters.size.toLong(),
                    )
                )
                clusterHasCue = true
            }

            writeSimpleBlock(clusterSink, frame, clusterTimestampMs)
            clusterHasFrames = true
        }

        if (clusterHasFrames) {
            writeMasterElement(allClusters, ID_CLUSTER, clusterSink)
        }
        val durationMs = computeClipDurationMs()
        frames.clear()
        return ClusterBuildResult(
            clustersSink = allClusters,
            cues = cues,
            durationMs = durationMs,
        )
    }

    private fun timestampUsToMs(timestampUs: Long): Long =
        (timestampUs / 1_000L) + if (timestampUs % 1_000L >= 500L) 1L else 0L

    private fun shouldStartNewCluster(
        clusterHasFrames: Boolean,
        clusterTimestampMs: Long,
        frame: MuxedFrame,
    ): Boolean {
        if (!clusterHasFrames) return true
        val relMs = frame.timestampMs - clusterTimestampMs
        val exceedsClusterWindow = relMs > MAX_CLUSTER_DURATION_MS
        val keyframeSplit =
            frame.trackNumber == VIDEO_TRACK_NUMBER &&
                frame.isKeyframe &&
                frame.timestampMs > clusterTimestampMs
        return exceedsClusterWindow || keyframeSplit
    }

    private fun writeSimpleBlock(
        clusterSink: ByteSink,
        frame: MuxedFrame,
        clusterTimestampMs: Long,
    ) {
        val relativeMs = (frame.timestampMs - clusterTimestampMs).toInt()
        val blockPayloadSize = 4L + frame.payload.size.toLong()
        writeElementId(clusterSink, ID_SIMPLE_BLOCK)
        writeVintSize(clusterSink, blockPayloadSize)
        clusterSink.writeByte(0x80 or frame.trackNumber)
        clusterSink.writeByte((relativeMs ushr 8) and 0xFF)
        clusterSink.writeByte(relativeMs and 0xFF)
        clusterSink.writeByte(if (frame.isKeyframe) 0x80 else 0x00)
        clusterSink.writeBytes(frame.payload)
    }

    private fun computeClipDurationMs(): Long {
        if (frames.isEmpty()) return 0L
        var prevVideoMs = -1L
        var lastVideoMs = -1L
        var lastVideoDeltaMs = 0L
        var maxMs = 0L

        for (frame in frames) {
            if (frame.timestampMs > maxMs) maxMs = frame.timestampMs
            if (frame.trackNumber == VIDEO_TRACK_NUMBER && frame.timestampMs > lastVideoMs) {
                if (lastVideoMs >= 0L) {
                    lastVideoDeltaMs = (frame.timestampMs - lastVideoMs).coerceIn(1L, 1_000L)
                }
                prevVideoMs = lastVideoMs
                lastVideoMs = frame.timestampMs
            }
        }

        val estimatedVideoEnd = if (prevVideoMs >= 0L) lastVideoMs + lastVideoDeltaMs else maxMs
        return maxOf(maxMs, estimatedVideoEnd).coerceAtLeast(1L)
    }

    private fun convergeSeekHead(
        infoSize: Long,
        tracksSize: Long,
        clustersSize: Long,
        hasCues: Boolean,
    ): ByteArraySink {
        var seekHeadSize = 0L
        var encoded = ByteArraySink(128)
        var converged = false
        var attempt = 0
        while (attempt < 4 && !converged) {
            val infoPos = seekHeadSize
            val tracksPos = infoPos + infoSize
            val cuesPos = if (hasCues) tracksPos + tracksSize + clustersSize else null
            encoded = buildSeekHead(infoPos, tracksPos, cuesPos)
            if (encoded.size.toLong() == seekHeadSize) {
                converged = true
            } else {
                seekHeadSize = encoded.size.toLong()
            }
            attempt++
        }
        check(converged) { "WebM SeekHead offset calculation failed to converge" }
        return encoded
    }

    private fun buildSeekHead(
        infoPos: Long,
        tracksPos: Long,
        cuesPos: Long?,
    ): ByteArraySink {
        val body = ByteArraySink(96)
        writeSeekEntry(body, ID_INFO, infoPos)
        writeSeekEntry(body, ID_TRACKS, tracksPos)
        if (cuesPos != null) {
            writeSeekEntry(body, ID_CUES, cuesPos)
        }
        val out = ByteArraySink(128)
        writeMasterElement(out, ID_SEEK_HEAD, body)
        return out
    }

    private fun writeSeekEntry(
        sink: ByteSink,
        targetId: Int,
        position: Long,
    ) {
        val entryBody = ByteArraySink(24)
        val idBytes = encodeElementIdBytes(targetId)
        writeBinaryElement(entryBody, ID_SEEK_ID, idBytes)
        writeUintElement(entryBody, ID_SEEK_POSITION, position)
        writeMasterElement(sink, ID_SEEK, entryBody)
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
        writeMasterElement(output, ID_EBML, body)
    }

    private fun buildSegmentInfo(durationMs: Long): ByteArraySink {
        val body = ByteArraySink(64)
        writeUintElement(body, ID_TIMESTAMP_SCALE, TIMESTAMP_SCALE_NS)
        if (durationMs > 0L) {
            writeFloat64Element(body, ID_DURATION, durationMs.toDouble())
        }
        writeStringElement(body, ID_MUXING_APP, APP_NAME)
        writeStringElement(body, ID_WRITING_APP, APP_NAME)
        val out = ByteArraySink(80)
        writeMasterElement(out, ID_INFO, body)
        return out
    }

    private fun buildTracks(): ByteArraySink {
        val tracksBody = ByteArraySink(256)
        writeVideoTrack(tracksBody)
        config.audioConfig?.let { audio -> writeAudioTrack(tracksBody, audio) }
        val out = ByteArraySink(280)
        writeMasterElement(out, ID_TRACKS, tracksBody)
        return out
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
        writeStringElement(entryBody, ID_CODEC_ID, config.videoCodec.matroskaCodecId)
        writeMasterElement(entryBody, ID_VIDEO, videoBody)
        writeMasterElement(tracksBody, ID_TRACK_ENTRY, entryBody)
    }

    private fun writeAudioTrack(
        tracksBody: ByteSink,
        audio: WebmAudioConfig,
    ) {
        val audioBody = ByteArraySink(32)
        // Matroska Opus tracks always decode at 48 kHz; OpusHead carries original input rate.
        writeFloat64Element(audioBody, ID_SAMPLING_FREQUENCY, OPUS_OUTPUT_SAMPLE_RATE_HZ)
        writeUintElement(audioBody, ID_CHANNELS, audio.channels.toLong())

        val codecPrivate =
            audio.codecPrivate?.takeIf { it.isNotEmpty() }
                ?: buildDefaultOpusHead(audio.channels, audio.sampleRate)
        val codecDelayNs = extractOpusCodecDelayNs(codecPrivate)

        val entryBody = ByteArraySink(96)
        writeUintElement(entryBody, ID_TRACK_NUMBER, AUDIO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_UID, AUDIO_TRACK_NUMBER.toLong())
        writeUintElement(entryBody, ID_TRACK_TYPE, TRACK_TYPE_AUDIO)
        writeUintElement(entryBody, ID_FLAG_LACING, 0L)
        writeStringElement(entryBody, ID_CODEC_ID, "A_OPUS")
        writeBinaryElement(entryBody, ID_CODEC_PRIVATE, codecPrivate)
        writeUintElement(entryBody, ID_CODEC_DELAY, codecDelayNs)
        writeUintElement(entryBody, ID_SEEK_PRE_ROLL, OPUS_SEEK_PRE_ROLL_NS)
        writeMasterElement(entryBody, ID_AUDIO, audioBody)
        writeMasterElement(tracksBody, ID_TRACK_ENTRY, entryBody)
    }

    private fun buildCues(
        cues: List<CueEntry>,
        clustersBaseOffset: Long,
    ): ByteArraySink {
        if (cues.isEmpty()) return ByteArraySink(16)
        val cuesBody = ByteArraySink(cues.size * 24)
        for (cue in cues) {
            val posBody = ByteArraySink(16)
            writeUintElement(posBody, ID_CUE_TRACK, cue.trackNumber.toLong())
            writeUintElement(
                posBody,
                ID_CUE_CLUSTER_POSITION,
                clustersBaseOffset + cue.clusterOffsetInClusters,
            )

            val pointBody = ByteArraySink(32)
            writeUintElement(pointBody, ID_CUE_TIME, cue.timeMs)
            writeMasterElement(pointBody, ID_CUE_TRACK_POSITIONS, posBody)
            writeMasterElement(cuesBody, ID_CUE_POINT, pointBody)
        }
        val out = ByteArraySink(cues.size * 28 + 16)
        writeMasterElement(out, ID_CUES, cuesBody)
        return out
    }

    private fun writeMasterElement(
        sink: ByteSink,
        id: Int,
        body: ByteArraySink,
    ) {
        writeElementId(sink, id)
        writeVintSize(sink, body.size.toLong())
        writeSinkBytes(sink, body)
    }

    private fun writeSinkBytes(
        sink: ByteSink,
        body: ByteArraySink,
    ) {
        if (body.size > 0) {
            sink.writeBytes(body.backingBuffer(), 0, body.size)
        }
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
        writeBinaryElement(sink, id, value.encodeToByteArray())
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

    private fun encodeElementIdBytes(id: Int): ByteArray {
        val sink = ByteArraySink(4)
        writeElementId(sink, id)
        return sink.toByteArray()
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
        require(size in 0L..MAX_VINT_SIZE) { "EBML VINT size out of range: $size" }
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

    internal companion object {
        private const val APP_NAME = "ClipLoop"
        private const val VIDEO_TRACK_NUMBER = 1
        private const val AUDIO_TRACK_NUMBER = 2
        private const val TRACK_TYPE_VIDEO = 1L
        private const val TRACK_TYPE_AUDIO = 2L
        private const val TIMESTAMP_SCALE_NS = 1_000_000L
        private const val OPUS_OUTPUT_SAMPLE_RATE_HZ = 48_000.0
        private const val OPUS_SEEK_PRE_ROLL_NS = 80_000_000L
        private const val MAX_CLUSTER_DURATION_MS = 30_000L
        private const val MAX_VINT_SIZE = 0x00FFFFFFFFFFFFFEL

        private const val ID_EBML = 0x1A45DFA3
        private const val ID_EBML_VERSION = 0x4286
        private const val ID_EBML_READ_VERSION = 0x42F7
        private const val ID_EBML_MAX_ID_LENGTH = 0x42F2
        private const val ID_EBML_MAX_SIZE_LENGTH = 0x42F3
        private const val ID_DOC_TYPE = 0x4282
        private const val ID_DOC_TYPE_VERSION = 0x4287
        private const val ID_DOC_TYPE_READ_VERSION = 0x4285

        private const val ID_SEGMENT = 0x18538067
        private const val ID_SEEK_HEAD = 0x114D9B74
        private const val ID_SEEK = 0x4DBB
        private const val ID_SEEK_ID = 0x53AB
        private const val ID_SEEK_POSITION = 0x53AC

        private const val ID_INFO = 0x1549A966
        private const val ID_TIMESTAMP_SCALE = 0x2AD7B1
        private const val ID_DURATION = 0x4489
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

        private val OPUS_FAMILY1_TABLES =
            arrayOf(
                intArrayOf(2, 1, 0, 2, 1), // 3ch: L, C, R
                intArrayOf(2, 2, 0, 1, 2, 3), // 4ch: FL, FR, RL, RR
                intArrayOf(3, 2, 0, 4, 1, 2, 3), // 5ch: FL, C, FR, RL, RR
                intArrayOf(4, 2, 0, 4, 1, 2, 3, 5), // 5.1ch
                intArrayOf(5, 2, 0, 4, 1, 2, 3, 5, 6), // 6.1ch
                intArrayOf(5, 3, 0, 6, 1, 2, 3, 4, 5, 7), // 7.1ch
            )

        internal fun extractOpusCodecDelayNs(codecPrivate: ByteArray): Long {
            val isOpusHead =
                codecPrivate.size >= 12 &&
                    "OpusHead".indices.all { i -> codecPrivate[i].toInt() == "OpusHead"[i].code }
            val preSkipSamples =
                if (isOpusHead) {
                    (codecPrivate[10].toInt() and 0xFF) or
                        ((codecPrivate[11].toInt() and 0xFF) shl 8)
                } else {
                    0
                }
            return (preSkipSamples.toLong() * 1_000_000_000L) / 48_000L
        }

        internal fun buildDefaultOpusHead(
            channels: Int,
            sampleRate: Int,
        ): ByteArray {
            require(channels in 1..8) { "Opus channels must be in 1..8: $channels" }
            val out = ByteArraySink(if (channels <= 2) 19 else 21 + channels)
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
            // Output gain (LE int16) = 0
            out.writeByte(0)
            out.writeByte(0)
            if (channels <= 2) {
                out.writeByte(0) // Channel mapping family 0 (mono / stereo)
            } else {
                val table = OPUS_FAMILY1_TABLES[channels - 3]
                out.writeByte(1) // Channel mapping family 1 (Vorbis order)
                for (entry in table) {
                    out.writeByte(entry)
                }
            }
            return out.toByteArray()
        }
    }
}
