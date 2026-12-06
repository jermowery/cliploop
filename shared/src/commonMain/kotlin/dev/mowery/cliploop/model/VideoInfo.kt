// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import dev.mowery.cliploop.conversion.util.GeometryUtils

/** Platform-agnostic video metadata properties shared between Android and Web targets. */
interface VideoDescriptor {
    val displayName: String
    val durationMs: Long
    val width: Int
    val height: Int
    val rotationDegrees: Int
    val frameRate: Float?
    val hasAudio: Boolean
    val fileSizeBytes: Long?
}

/**
 * Pure-Kotlin source video metadata used by
 * [dev.mowery.cliploop.conversion.util.OutputSizeEstimator].
 */
data class VideoInfo(
    override val displayName: String,
    override val durationMs: Long,
    override val width: Int,
    override val height: Int,
    override val rotationDegrees: Int = 0,
    override val frameRate: Float? = null,
    override val hasAudio: Boolean = false,
    override val fileSizeBytes: Long? = null,
) : VideoDescriptor {
    /** Display width after applying [rotationDegrees]. */
    val orientedWidth: Int
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).first

    /** Display height after applying [rotationDegrees]. */
    val orientedHeight: Int
        get() = GeometryUtils.effectiveDimensions(width, height, rotationDegrees).second
}
