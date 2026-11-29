// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import android.net.Uri
import dev.mowery.cliploop.conversion.util.GeometryUtils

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
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).first

    /** Display height after applying [rotationDegrees]. */
    val orientedHeight: Int
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).second
}
