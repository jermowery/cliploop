// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

/** Supported output formats for ClipLoop conversions. */
enum class OutputFormat(
    val displayName: String,
    val fileExtension: String,
    val mimeType: String,
) {
    GIF(
        displayName = "GIF",
        fileExtension = "gif",
        mimeType = "image/gif",
    ),
    WEBP(
        displayName = "WebP",
        fileExtension = "webp",
        mimeType = "image/webp",
    ),
    WEBM(
        displayName = "WebM",
        fileExtension = "webm",
        mimeType = "video/webm",
    ),
}
