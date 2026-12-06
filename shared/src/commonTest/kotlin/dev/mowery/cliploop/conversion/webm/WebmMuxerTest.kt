// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.webm

import dev.mowery.cliploop.conversion.io.ByteArraySink
import dev.mowery.cliploop.model.WebmCodec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebmMuxerTest {

    private data class EbmlElement(
        val id: Int,
        val size: Long,
        val isUnknownSize: Boolean,
        val sizeByteLength: Int,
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
        repeat(idLen) {
            id = (id shl 8) or (bytes[pos++].toInt() and 0xFF)
        }

        val firstSizeByte = bytes[pos].toInt() and 0xFF
        val sizeLen = countLeadingZeroBits8(firstSizeByte) + 1
        val mask = 0xFF ushr sizeLen
        var size = (firstSizeByte and mask).toLong()
        var allOnes = (firstSizeByte and mask) == mask
        pos++
        repeat(sizeLen - 1) {
            val b = bytes[pos++].toInt() and 0xFF
            size = (size shl 8) or b.toLong()
            if (b != 0xFF) allOnes = false
        }

        val endOffset = if (allOnes) bytes.size else pos + size.toInt()
        return EbmlElement(
            id = id,
            size = size,
            isUnknownSize = allOnes,
            sizeByteLength = sizeLen,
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

    private fun readFloat64(
        bytes: ByteArray,
        offset: Int,
    ): Double = Double.fromBits(readUint(bytes, offset, 8))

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
    ): Int {
        val raw =
            ((bytes[block.payloadOffset + 1].toInt() and 0xFF) shl 8) or
                (bytes[block.payloadOffset + 2].toInt() and 0xFF)
        return raw.toShort().toInt()
    }

    private fun readSimpleBlockFlags(
        bytes: ByteArray,
        block: EbmlElement,
    ): Int = bytes[block.payloadOffset + 3].toInt() and 0xFF

    private fun readSimpleBlockPayload(
        bytes: ByteArray,
        block: EbmlElement,
    ): ByteArray = bytes.copyOfRange(block.payloadOffset + 4, block.totalEndOffset)

    @Test
    fun webmMuxer_writesFinalizedSegmentSeekHeadDurationAndVp8Track() {
        val out = ByteArraySink()
        WebmMuxer(
                output = out,
                config = WebmMuxerConfig(width = 640, height = 360, videoCodec = WebmCodec.VP8),
            )
            .use { muxer ->
                muxer.addVideoChunk(byteArrayOf(0x10, 0x20), timestampUs = 0L, isKeyframe = true)
                muxer.addVideoChunk(
                    byteArrayOf(0x30, 0x40),
                    timestampUs = 40_000L,
                    isKeyframe = false,
                )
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
        assertFalse(segment.isUnknownSize)
        assertEquals(webm.size, segment.totalEndOffset)
        val segChildren = parseChildren(webm, segment.payloadOffset, segment.totalEndOffset)

        val seekHead = segChildren[0]
        assertEquals(0x114D9B74, seekHead.id)
        val seeks = parseChildren(webm, seekHead.payloadOffset, seekHead.totalEndOffset)
        assertEquals(3, seeks.size)
        val seekTargets = seeks.map { s ->
            val children = parseChildren(webm, s.payloadOffset, s.totalEndOffset)
            val idBytes = children.first { it.id == 0x53AB }
            val posElem = children.first { it.id == 0x53AC }
            val pos = readUint(webm, posElem.payloadOffset, posElem.size.toInt()).toInt()
            val targetId = readUint(webm, idBytes.payloadOffset, idBytes.size.toInt()).toInt()
            targetId to readEbmlElement(webm, segment.payloadOffset + pos).id
        }
        assertEquals(
            listOf(0x1549A966 to 0x1549A966, 0x1654AE6B to 0x1654AE6B, 0x1C53BB6B to 0x1C53BB6B),
            seekTargets,
        )

        val info = segChildren.first { it.id == 0x1549A966 }
        val infoChildren = parseChildren(webm, info.payloadOffset, info.totalEndOffset)
        val tsScale = infoChildren.first { it.id == 0x2AD7B1 }
        assertEquals(1_000_000L, readUint(webm, tsScale.payloadOffset, tsScale.size.toInt()))
        val duration = infoChildren.first { it.id == 0x4489 }
        assertEquals(80.0, readFloat64(webm, duration.payloadOffset))

        val tracks = segChildren.first { it.id == 0x1654AE6B }
        val trackEntries = parseChildren(webm, tracks.payloadOffset, tracks.totalEndOffset)
        assertEquals(1, trackEntries.size)
        val codecId =
            parseChildren(webm, trackEntries[0].payloadOffset, trackEntries[0].totalEndOffset)
                .first { it.id == 0x86 }
        assertEquals("V_VP8", webm.decodeToString(codecId.payloadOffset, codecId.totalEndOffset))
    }

    @Test
    fun webmMuxer_writesClustersSimpleBlocksAndValidCuesAndCueTime() {
        val out = ByteArraySink()
        val keyFramePayload = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val deltaFramePayload = byteArrayOf(0x50, 0x60, 0x70)

        WebmMuxer(output = out, config = WebmMuxerConfig(width = 640, height = 360)).use { muxer ->
            muxer.addVideoChunk(keyFramePayload, timestampUs = 0L, isKeyframe = true)
            muxer.addVideoChunk(deltaFramePayload, timestampUs = 41_400L, isKeyframe = false)
            muxer.addVideoChunk(keyFramePayload, timestampUs = 1_000_000L, isKeyframe = true)
        }

        val webm = out.toByteArray()
        val segment = parseChildren(webm, 0, webm.size)[1]
        val segChildren = parseChildren(webm, segment.payloadOffset, segment.totalEndOffset)
        val clusters = segChildren.filter { it.id == 0x1F43B675 }
        assertEquals(2, clusters.size)

        val blocks =
            parseChildren(webm, clusters[0].payloadOffset, clusters[0].totalEndOffset).filter {
                it.id == 0xA3
            }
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
        for ((index, expectedCueMs) in listOf(0L, 1_000L).withIndex()) {
            val cpChildren =
                parseChildren(webm, cuePoints[index].payloadOffset, cuePoints[index].totalEndOffset)
            val cueTimeElem = cpChildren.first { it.id == 0xB3 }
            assertEquals(
                expectedCueMs,
                readUint(webm, cueTimeElem.payloadOffset, cueTimeElem.size.toInt()),
            )
            val trackPos = cpChildren.first { it.id == 0xB7 }
            val cueClusterPos =
                parseChildren(webm, trackPos.payloadOffset, trackPos.totalEndOffset).first {
                    it.id == 0xF1
                }
            val posInSeg =
                readUint(webm, cueClusterPos.payloadOffset, cueClusterPos.size.toInt()).toInt()
            val cluster = readEbmlElement(webm, segment.payloadOffset + posInSeg)
            assertEquals(0x1F43B675, cluster.id)
            val clusterTs =
                parseChildren(webm, cluster.payloadOffset, cluster.totalEndOffset).first {
                    it.id == 0xE7
                }
            assertEquals(
                expectedCueMs,
                readUint(webm, clusterTs.payloadOffset, clusterTs.size.toInt()),
            )
        }
    }

    @Test
    fun webmMuxer_interleavesOutOfOrderVideoThenAudioAcrossShortAndLongClips() {
        for (durationSec in listOf(5, 36)) {
            val out = ByteArraySink()
            val config =
                WebmMuxerConfig(
                    width = 320,
                    height = 240,
                    videoCodec = WebmCodec.VP9,
                    audioConfig = WebmAudioConfig(sampleRate = 44_100, channels = 2),
                )
            WebmMuxer(out, config).use { muxer ->
                // Feed ALL video chunks first (0s..durationSec), then ALL audio chunks afterward.
                for (sec in 0..durationSec step 2) {
                    muxer.addVideoChunk(
                        byteArrayOf(0x01, sec.toByte()),
                        timestampUs = sec * 1_000_000L,
                        isKeyframe = true,
                    )
                    muxer.addVideoChunk(
                        byteArrayOf(0x02, sec.toByte()),
                        timestampUs = sec * 1_000_000L + 500_000L,
                        isKeyframe = false,
                    )
                }
                for (sec in 0..durationSec) {
                    muxer.addAudioChunk(
                        byteArrayOf(0xAA.toByte(), sec.toByte()),
                        timestampUs = sec * 1_000_000L,
                    )
                }
            }

            val webm = out.toByteArray()
            val segment = parseChildren(webm, 0, webm.size)[1]
            val clusters =
                parseChildren(webm, segment.payloadOffset, segment.totalEndOffset).filter {
                    it.id == 0x1F43B675
                }
            assertEquals((durationSec / 2) + 1, clusters.size)

            var prevClusterTime = -1L
            var totalAudioBlocks = 0
            for (cluster in clusters) {
                val children = parseChildren(webm, cluster.payloadOffset, cluster.totalEndOffset)
                val timeElem = children.first { it.id == 0xE7 }
                val clusterMs = readUint(webm, timeElem.payloadOffset, timeElem.size.toInt())
                assertTrue(clusterMs > prevClusterTime, "Clusters not strictly ascending")
                prevClusterTime = clusterMs

                val blocks = children.filter { it.id == 0xA3 }
                for (block in blocks) {
                    val relMs = readSimpleBlockRelMs(webm, block)
                    assertTrue(relMs in 0..30_000, "Unexpected relative SimpleBlock time: $relMs")
                    if (readSimpleBlockTrack(webm, block) == 0x82) totalAudioBlocks++
                }
            }
            assertEquals(durationSec + 1, totalAudioBlocks)
        }
    }

    @Test
    fun webmMuxer_writesOpusMetadataCodecDelayFromPreSkipAndChannelMappings() {
        // OpusHead with pre-skip = 312 samples (0x0138 LE) -> 6_500_000 ns at 48 kHz.
        val opusHead =
            WebmMuxer.buildDefaultOpusHead(channels = 2, sampleRate = 48_000).apply {
                this[10] = 0x38
                this[11] = 0x01
            }
        val out = ByteArraySink()
        val audioConfig =
            WebmAudioConfig(sampleRate = 44_100, channels = 2, codecPrivate = opusHead)
        val muxerConfig =
            WebmMuxerConfig(
                width = 1280,
                height = 720,
                videoCodec = WebmCodec.VP9,
                audioConfig = audioConfig,
            )
        WebmMuxer(out, muxerConfig).use { muxer ->
            muxer.addVideoChunk(byteArrayOf(0x01), timestampUs = 0L, isKeyframe = true)
            muxer.addAudioChunk(byteArrayOf(0x02), timestampUs = 0L)
        }

        val webm = out.toByteArray()
        val segment = parseChildren(webm, 0, webm.size)[1]
        val tracks =
            parseChildren(webm, segment.payloadOffset, segment.totalEndOffset).first {
                it.id == 0x1654AE6B
            }
        val audioEntry = parseChildren(webm, tracks.payloadOffset, tracks.totalEndOffset)[1]
        val audioChildren = parseChildren(webm, audioEntry.payloadOffset, audioEntry.totalEndOffset)

        assertEquals(
            "A_OPUS",
            audioChildren
                .first { it.id == 0x86 }
                .let { webm.decodeToString(it.payloadOffset, it.totalEndOffset) },
        )
        assertContentEquals(
            opusHead,
            audioChildren
                .first { it.id == 0x63A2 }
                .let { webm.copyOfRange(it.payloadOffset, it.totalEndOffset) },
        )
        val codecDelay = audioChildren.first { it.id == 0x56AA }
        assertEquals(6_500_000L, readUint(webm, codecDelay.payloadOffset, codecDelay.size.toInt()))
        val seekPreRoll = audioChildren.first { it.id == 0x56BB }
        assertEquals(
            80_000_000L,
            readUint(webm, seekPreRoll.payloadOffset, seekPreRoll.size.toInt()),
        )

        val audioSettings = audioChildren.first { it.id == 0xE1 }
        val freq =
            parseChildren(webm, audioSettings.payloadOffset, audioSettings.totalEndOffset).first {
                it.id == 0xB5
            }
        assertEquals(48_000.0, readFloat64(webm, freq.payloadOffset))
    }

    @Test
    fun webmMuxer_buildDefaultOpusHeadSupportsOneThroughEightChannels() {
        for (ch in 1..8) {
            val built = WebmMuxer.buildDefaultOpusHead(channels = ch, sampleRate = 48_000)
            assertEquals("OpusHead", built.decodeToString(0, 8))
            assertEquals(ch, built[9].toInt() and 0xFF)
            if (ch <= 2) {
                assertEquals(19, built.size)
                assertEquals(0, built[18].toInt() and 0xFF)
            } else {
                assertEquals(21 + ch, built.size)
                assertEquals(1, built[18].toInt() and 0xFF)
            }
        }
    }

    @Test
    fun webmMuxer_encodesExactVintBoundariesAndRejectsInvalidOperations() {
        // Test SimpleBlock payload sizes that cross 1->2->3 byte EBML VINT boundaries:
        // blockPayloadSize = 4 + data.size -> data.size = 122 (126=0x7E, 1-byte), 123 (127=0x7F,
        // 2-byte),
        // 16378 (16382=0x3FFE, 2-byte), 16379 (16383=0x3FFF, 3-byte).
        val boundarySizes = listOf(122 to 1, 123 to 2, 16_378 to 2, 16_379 to 3)
        for ((payloadLen, expectedVintBytes) in boundarySizes) {
            val out = ByteArraySink()
            WebmMuxer(out, WebmMuxerConfig(width = 64, height = 64)).use { muxer ->
                muxer.addVideoChunk(
                    ByteArray(payloadLen) { 0x55 },
                    timestampUs = 0L,
                    isKeyframe = true,
                )
            }
            val webm = out.toByteArray()
            val segment = parseChildren(webm, 0, webm.size)[1]
            val cluster =
                parseChildren(webm, segment.payloadOffset, segment.totalEndOffset).first {
                    it.id == 0x1F43B675
                }
            val block =
                parseChildren(webm, cluster.payloadOffset, cluster.totalEndOffset).first {
                    it.id == 0xA3
                }
            assertEquals(expectedVintBytes, block.sizeByteLength)
            assertEquals(4L + payloadLen.toLong(), block.size)
        }

        val out = ByteArraySink()
        val muxer = WebmMuxer(out, WebmMuxerConfig(width = 320, height = 240))
        assertFailsWith<IllegalArgumentException> {
            muxer.addVideoChunk(byteArrayOf(0x01), timestampUs = -1L, isKeyframe = true)
        }
        assertFailsWith<IllegalArgumentException> {
            muxer.addAudioChunk(byteArrayOf(0x01), timestampUs = 0L)
        }
        muxer.addVideoChunk(byteArrayOf(0x01), timestampUs = 0L, isKeyframe = true)
        muxer.addVideoChunk(byteArrayOf(0x02), timestampUs = 35_000_000L, isKeyframe = false)
        muxer.finish()
        assertFailsWith<IllegalStateException> {
            muxer.addVideoChunk(byteArrayOf(0x03), timestampUs = 36_000_000L, isKeyframe = false)
        }

        // Empty muxer omits Info.Duration (0x4489) and Cues (0x1C53BB6B).
        val emptyOut = ByteArraySink()
        WebmMuxer(emptyOut, WebmMuxerConfig(width = 64, height = 64)).use {}
        val emptyBytes = emptyOut.toByteArray()
        val emptySeg = parseChildren(emptyBytes, 0, emptyBytes.size)[1]
        val emptySegChildren =
            parseChildren(emptyBytes, emptySeg.payloadOffset, emptySeg.totalEndOffset)
        assertTrue(emptySegChildren.none { it.id == 0x1C53BB6B })
        val emptyInfo = emptySegChildren.first { it.id == 0x1549A966 }
        val emptyInfoChildren =
            parseChildren(emptyBytes, emptyInfo.payloadOffset, emptyInfo.totalEndOffset)
        assertTrue(emptyInfoChildren.none { it.id == 0x4489 })
    }
}
