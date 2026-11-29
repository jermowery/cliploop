// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.VideoMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Extracts metadata and preview thumbnails from user-selected video [Uri]s. */
interface VideoMetadataSource {
    suspend fun extractMetadata(uri: Uri): VideoMetadata

    suspend fun extractPreviewThumbnail(uri: Uri, timeUs: Long = 0L, maxWidth: Int = 640): Bitmap?
}

/** Android framework implementation using [MediaMetadataRetriever] and [MediaExtractor]. */
class AndroidVideoMetadataSource(context: Context) : VideoMetadataSource {

    private data class TrackDetails(
        val width: Int,
        val height: Int,
        val hasAudio: Boolean,
        val frameRate: Float?,
    )

    private val appContext = context.applicationContext

    override suspend fun extractMetadata(uri: Uri): VideoMetadata =
        withContext(Dispatchers.IO) {
            val (displayName, fileSizeBytes) = queryDisplayInfo(uri)
            val retriever = MediaMetadataRetriever()

            var durationMs = 0L
            var width = 0
            var height = 0
            var rotation = 0
            var hasAudio = false

            try {
                retriever.setDataSource(appContext, uri)
                durationMs =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                width =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                height =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                rotation =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                hasAudio =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                        ?.equals("yes", ignoreCase = true) == true
            } finally {
                runCatching { retriever.release() }
            }

            val tracks = scanExtractorTracks(uri)
            val resolvedWidth = if (width > 0) width else tracks.width
            val resolvedHeight = if (height > 0) height else tracks.height

            require(resolvedWidth > 0 && resolvedHeight > 0) {
                appContext.getString(R.string.error_read_video_dimensions)
            }

            VideoMetadata(
                uri = uri,
                displayName = displayName,
                durationMs = durationMs.coerceAtLeast(100L),
                width = resolvedWidth,
                height = resolvedHeight,
                rotationDegrees = rotation,
                frameRate = tracks.frameRate,
                hasAudio = hasAudio || tracks.hasAudio,
                fileSizeBytes = fileSizeBytes,
            )
        }

    private fun scanExtractorTracks(uri: Uri): TrackDetails {
        val extractor = MediaExtractor()
        var width = 0
        var height = 0
        var hasAudio = false
        var frameRate: Float? = null

        try {
            runCatching {
                extractor.setDataSource(appContext, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/")) {
                        if (width <= 0 && format.containsKey(MediaFormat.KEY_WIDTH)) {
                            width = format.getInteger(MediaFormat.KEY_WIDTH)
                        }
                        if (height <= 0 && format.containsKey(MediaFormat.KEY_HEIGHT)) {
                            height = format.getInteger(MediaFormat.KEY_HEIGHT)
                        }
                        frameRate = readFrameRate(format) ?: frameRate
                    } else if (mime.startsWith("audio/")) {
                        hasAudio = true
                    }
                }
            }
        } finally {
            runCatching { extractor.release() }
        }

        return TrackDetails(
            width = width,
            height = height,
            hasAudio = hasAudio,
            frameRate = frameRate,
        )
    }

    override suspend fun extractPreviewThumbnail(
        uri: Uri,
        timeUs: Long,
        maxWidth: Int,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(appContext, uri)
                retriever.getScaledFrameAtTime(
                    timeUs.coerceAtLeast(0L),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxWidth,
                    maxWidth,
                )
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    private fun readFrameRate(format: MediaFormat): Float? {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return null
        return runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }
            .recoverCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
            .getOrNull()
    }

    private fun queryDisplayInfo(uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            appContext.contentResolver
                .query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            name = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
        }
        val fallbackName =
            uri.lastPathSegment?.substringAfterLast('/')
                ?: appContext.getString(R.string.default_video_name)
        return (name ?: fallbackName) to size
    }
}
