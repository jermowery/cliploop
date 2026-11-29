// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.graphics.scale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Extracts normalized `ARGB_8888` frames of exact `[targetWidth] x [targetHeight]` at the given
 * microsecond timestamps, recycling intermediate bitmaps promptly.
 */
object VideoFrameExtractor {

    suspend fun extractFrames(
        context: Context,
        uri: Uri,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        onFrame: suspend (index: Int, total: Int, bitmap: Bitmap) -> Unit,
    ) {
        require(timestampsUs.isNotEmpty()) { "At least one timestamp is required" }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val total = timestampsUs.size
            for ((index, timeUs) in timestampsUs.withIndex()) {
                currentCoroutineContext().ensureActive()

                val rawFrame =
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
                        ?: throw IllegalStateException(
                            "Failed to decode frame at ${timeUs / 1000L} ms"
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
