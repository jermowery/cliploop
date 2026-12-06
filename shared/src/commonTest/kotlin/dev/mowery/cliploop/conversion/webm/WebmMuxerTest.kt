// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webm

import dev.mowery.cliploop.conversion.io.ByteArraySink
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebmMuxerTest {

    private data class EbmlElement(
        val id: Int,
        val size: Long,
        val isUnknownSize: Boolean,
        val payloadOffset: Int,
        val totalEndOffset: Int,
    )

    private fun readEbmlElement(
        bytes: ByteArray,
        offset: Int,
    ): EbmlElement {
        var pos = offset
        val firstIdByte = bytes[pos].toInt() and 0xFF
        val idLen = countLeadingZeroBits8(firstIdByte) + 1
        var id = 0
        for (i in 0 until idLen) {
            id = (id shl 8) or (bytes[pos++].toInt() and 0xFF)
        }

        val firstSizeByte = bytes[pos].toInt() and 0xFF
        val sizeLen = countLeadingZeroBits8(firstSizeByte) + 1
        val mask = 0xFF ushr sizeLen
        var size = (firstSizeByte and mask).toLong()
        var allOnes = (firstSizeByte and mask) == mask
        pos++
        for (i in 1 until sizeLen) {
            val b = bytes[pos++].toInt() and 0xFF
            size = (size shl 8) or b.toLong()
            if (b != 0xFF) allOnes = false
        }

        val endOffset = if (allOnes) bytes.size else pos + size.toInt()
        return EbmlElement(
            id = id,
            size = size,
            isUnknownSize = allOnes,
            payloadOffset = pos,
            totalEndOffset = endOffset,
        )
    }

    private fun countLeadingZeroBits8(value: Int): Int {
        var mask = 0x80
        var count = 0
        while (mask != 0 && (value and mask) == 0) {
            mask = mask ushr 1
            count++
        }
        return count
    }

    private fun readUint(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): Long {
        var result = 0L
        for (i in 0 until length) {
            result = (result shl 8) or (bytes[offset + i].toInt() and 0xFF).toLong()
        }
        return result
    }

    private fun parseChildren(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): List<EbmlElement> {
        val list = mutableListOf<EbmlElement>()
        var pos = start
        while (pos < end) {
            val elem = readEbmlElement(bytes, pos)
            list.add(elem)
            pos = elem.totalEndOffset
        }
        return list
    }

    private fun readSimpleBlockTrack(
        bytes: ByteArray,
        block: EbmlElement,
    ): Int = bytes[block.payloadOffset].toInt() and 0xFF

    private fun readSimpleBlockRelMs(
        bytes: ByteArray,
        block: EbmlElement,
    ): Int =
        ((bytes[block.payloadOffset + 1].toInt() and 0xFF) shl 8) or
            (bytes[block.payloadOffset + 2].toInt() and 0xFF)

    private fun readSimpleBlockFlags(
        bytes: ByteArray,
        block: EbmlElement,
    ): Int = bytes[block.payloadOffset + 3].toInt() and 0xFF

    private fun readSimpleBlockPayload(
        bytes: ByteArray,
        block: EbmlElement,
    ): ByteArray = bytes.copyOfRange(block.payloadOffset + 4, block.totalEndOffset)

    @Test
    fun webmMuxer_writesEbmlHeaderInfoAndVp8Track() {
        val out = ByteArraySink()
        WebmMuxer(
                output = out,
                config =
                    WebmMuxerConfig(
                        width = 640,
                        height = 360,
                        videoCodec = WebmVideoTrackCodec.VP8,
                    ),
            )
            .use { muxer ->
                muxer.addVideoChunk(byteArrayOf(0x10, 0x20), timestampUs = 0L, isKeyframe = true)
            }

        val webm = out.toByteArray()
        val root = parseChildren(webm, 0, webm.size)
        assertEquals(2, root.size)
        assertEquals(0x1A45DFA3, root[0].id)

        val docType =
            parseChildren(webm, root[0].payloadOffset, root[0].totalEndOffset).first {
                it.id == 0x4282
            }
        assertEquals("webm", webm.decodeToString(docType.payloadOffset, docType.totalEndOffset))

        val segment = root[1]
        assertEquals(0x18538067, segment.id)
        assertTrue(segment.isUnknownSize)
        val segChildren = parseChildren(webm, segment.payloadOffset, segment.totalEndOffset)

        val info = segChildren.first { it.id == 0x1549A966 }
        val tsScale =
            parseChildren(webm, info.payloadOffset, info.totalEndOffset).first { it.id == 0x2AD7B1 }
        assertEquals(1_000_000L, readUint(webm, tsScale.payloadOffset, tsScale.size.toInt()))

        val tracks = segChildren.first { it.id == 0x1654AE6B }
        val trackEntries = parseChildren(webm, tracks.payloadOffset, tracks.totalEndOffset)
        assertEquals(1, trackEntries.size)
        val codecId =
            parseChildren(webm, trackEntries[0].payloadOffset, trackEntries[0].totalEndOffset)
                .first { it.id == 0x86 }
        assertEquals("V_VP8", webm.decodeToString(codecId.payloadOffset, codecId.totalEndOffset))
    }

    @Test
    fun webmMuxer_writesClustersSimpleBlocksAndValidCuesOffsets() {
        val out = ByteArraySink()
        val keyFramePayload = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val deltaFramePayload = byteArrayOf(0x50, 0x60, 0x70)

        WebmMuxer(output = out, config = WebmMuxerConfig(width = 640, height = 360)).use { muxer ->
            muxer.addVideoChunk(keyFramePayload, timestampUs = 0L, isKeyframe = true)
            muxer.addVideoChunk(deltaFramePayload, timestampUs = 41_000L, isKeyframe = false)
            muxer.addVideoChunk(keyFramePayload, timestampUs = 1_000_000L, isKeyframe = true)
        }

        val webm = out.toByteArray()
        val segment = parseChildren(webm, 0, webm.size)[1]
        val segChildren = parseChildren(webm, segment.payloadOffset, segment.totalEndOffset)
        val clusters = segChildren.filter { it.id == 0x1F43B675 }
        assertEquals(2, clusters.size)

        val cluster0Children =
            parseChildren(webm, clusters[0].payloadOffset, clusters[0].totalEndOffset)
        val cluster0Time = cluster0Children.first { it.id == 0xE7 }
        assertEquals(0L, readUint(webm, cluster0Time.payloadOffset, cluster0Time.size.toInt()))

        val blocks = cluster0Children.filter { it.id == 0xA3 }
        assertEquals(2, blocks.size)
        assertEquals(0x81, readSimpleBlockTrack(webm, blocks[0]))
        assertEquals(0, readSimpleBlockRelMs(webm, blocks[0]))
        assertEquals(0x80, readSimpleBlockFlags(webm, blocks[0]))
        assertContentEquals(keyFramePayload, readSimpleBlockPayload(webm, blocks[0]))

        assertEquals(41, readSimpleBlockRelMs(webm, blocks[1]))
        assertEquals(0x00, readSimpleBlockFlags(webm, blocks[1]))
        assertContentEquals(deltaFramePayload, readSimpleBlockPayload(webm, blocks[1]))

        val cues = segChildren.first { it.id == 0x1C53BB6B }
        val cuePoints = parseChildren(webm, cues.payloadOffset, cues.totalEndOffset)
        assertEquals(2, cuePoints.size)
        for (cuePoint in cuePoints) {
            val cpChildren = parseChildren(webm, cuePoint.payloadOffset, cuePoint.totalEndOffset)
            val trackPos = cpChildren.first { it.id == 0xB7 }
            val cueClusterPos =
                parseChildren(webm, trackPos.payloadOffset, trackPos.totalEndOffset).first {
                    it.id == 0xF1
                }
            val posInSegment =
                readUint(webm, cueClusterPos.payloadOffset, cueClusterPos.size.toInt()).toInt()
            assertEquals(0x1F43B675, readEbmlElement(webm, segment.payloadOffset + posInSegment).id)
        }
    }

    @Test
    fun webmMuxer_writesVp9AndOpusAudioTrackWithCodecPrivate() {
        val out = ByteArraySink()
        val opusHead =
            byteArrayOf(79, 112, 117, 115, 72, 101, 97, 100, 1, 2, 0, 0, -128, -69, 0, 0, 0, 0, 0)
        val audioConfig =
            WebmAudioConfig(sampleRate = 48_000, channels = 2, codecPrivate = opusHead)
        val muxerConfig =
            WebmMuxerConfig(
                width = 1280,
                height = 720,
                videoCodec = WebmVideoTrackCodec.VP9,
                audioConfig = audioConfig,
            )

        WebmMuxer(output = out, config = muxerConfig).use { muxer ->
            muxer.addVideoChunk(byteArrayOf(0x01, 0x02), timestampUs = 0L, isKeyframe = true)
            muxer.addAudioChunk(byteArrayOf(0xAA.toByte(), 0xBB.toByte()), timestampUs = 20_000L)
        }

        val webm = out.toByteArray()
        val segment = parseChildren(webm, 0, webm.size)[1]
        val segChildren = parseChildren(webm, segment.payloadOffset, segment.totalEndOffset)
        val tracks = segChildren.first { it.id == 0x1654AE6B }
        val trackEntries = parseChildren(webm, tracks.payloadOffset, tracks.totalEndOffset)
        assertEquals(2, trackEntries.size)

        val videoCodec =
            parseChildren(webm, trackEntries[0].payloadOffset, trackEntries[0].totalEndOffset)
                .first { it.id == 0x86 }
        assertEquals(
            "V_VP9",
            webm.decodeToString(videoCodec.payloadOffset, videoCodec.totalEndOffset),
        )

        val audioChildren =
            parseChildren(webm, trackEntries[1].payloadOffset, trackEntries[1].totalEndOffset)
        val audioCodec = audioChildren.first { it.id == 0x86 }
        assertEquals(
            "A_OPUS",
            webm.decodeToString(audioCodec.payloadOffset, audioCodec.totalEndOffset),
        )
        val codecPrivate = audioChildren.first { it.id == 0x63A2 }
        assertContentEquals(
            opusHead,
            webm.copyOfRange(codecPrivate.payloadOffset, codecPrivate.totalEndOffset),
        )

        val cluster = segChildren.first { it.id == 0x1F43B675 }
        val blocks =
            parseChildren(webm, cluster.payloadOffset, cluster.totalEndOffset).filter {
                it.id == 0xA3
            }
        assertEquals(2, blocks.size)
        assertEquals(0x82, readSimpleBlockTrack(webm, blocks[1]))
    }

    @Test
    fun webmMuxer_splitsLongTimeGapClustersAndRejectsAudioWhenDisabled() {
        val out = ByteArraySink()
        val muxer = WebmMuxer(output = out, config = WebmMuxerConfig(width = 320, height = 240))
        assertFailsWith<IllegalArgumentException> {
            muxer.addAudioChunk(byteArrayOf(0x01), timestampUs = 0L)
        }
        muxer.addVideoChunk(byteArrayOf(0x01), timestampUs = 0L, isKeyframe = true)
        muxer.addVideoChunk(byteArrayOf(0x02), timestampUs = 35_000_000L, isKeyframe = false)
        muxer.finish()

        val webm = out.toByteArray()
        val segment = parseChildren(webm, 0, webm.size)[1]
        val clusters =
            parseChildren(webm, segment.payloadOffset, segment.totalEndOffset).filter {
                it.id == 0x1F43B675
            }
        assertEquals(2, clusters.size)
        val secondClusterChildren =
            parseChildren(webm, clusters[1].payloadOffset, clusters[1].totalEndOffset)
        val timeElem = secondClusterChildren.first { it.id == 0xE7 }
        assertEquals(35_000L, readUint(webm, timeElem.payloadOffset, timeElem.size.toInt()))
    }
}
