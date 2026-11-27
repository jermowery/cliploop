// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

import java.io.File

/** Output artifact metadata produced by a completed conversion. */
data class ConversionResult(
    val file: File,
    val format: OutputFormat,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val audioIncluded: Boolean = false,
    val audioOmittedNotice: String? = null,
)
