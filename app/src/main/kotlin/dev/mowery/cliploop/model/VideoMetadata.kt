// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import android.net.Uri

/** Metadata extracted from a selected source video. */
data class VideoMetadata(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frameRate: Float?,
    val hasAudio: Boolean,
    val fileSizeBytes: Long?,
) {
    /** Display width after applying [rotationDegrees]. */
    val orientedWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    /** Display height after applying [rotationDegrees]. */
    val orientedHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height
}
