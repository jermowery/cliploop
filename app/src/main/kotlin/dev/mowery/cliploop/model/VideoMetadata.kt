// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import android.net.Uri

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
) : VideoDescriptor
