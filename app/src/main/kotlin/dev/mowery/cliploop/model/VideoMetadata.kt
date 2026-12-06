// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import android.net.Uri
import dev.mowery.cliploop.conversion.util.GeometryUtils

/** Metadata extracted from a selected source video. */
data class VideoMetadata(
    val uri: Uri,
    override val displayName: String,
    override val durationMs: Long,
    override val width: Int,
    override val height: Int,
    override val rotationDegrees: Int,
    override val frameRate: Float?,
    override val hasAudio: Boolean,
    override val fileSizeBytes: Long?,
) : VideoDescriptor {
    /** Display width after applying [rotationDegrees]. */
    val orientedWidth: Int
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).first

    /** Display height after applying [rotationDegrees]. */
    val orientedHeight: Int
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).second

    /** Converts this Android video metadata into a platform-neutral [VideoInfo]. */
    fun toVideoInfo(): VideoInfo =
        VideoInfo(
            displayName = displayName,
            durationMs = durationMs,
            width = width,
            height = height,
            rotationDegrees = rotationDegrees,
            frameRate = frameRate,
            hasAudio = hasAudio,
            fileSizeBytes = fileSizeBytes,
        )
}
