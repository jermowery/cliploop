// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

/** Video codec choice for WebM output. */
enum class WebmCodec(
    val displayName: String,
    val mimeType: String,
) {
    VP8(
        displayName = "VP8 (Broad compatibility)",
        mimeType = "video/x-vnd.on2.vp8",
    ),
    VP9(
        displayName = "VP9 (Smaller files)",
        mimeType = "video/x-vnd.on2.vp9",
    ),
}

/** User-configurable conversion parameters. */
data class ConversionSettings(
    val format: OutputFormat,
    val fps: Int,
    val maxDimensionPx: Int?,
    val quality: Int,
    val loopCount: Int,
    val startMs: Long,
    val endMs: Long,
    val dither: Boolean = true,
    val losslessWebp: Boolean = false,
    val webmCodec: WebmCodec = WebmCodec.VP8,
    val includeAudio: Boolean = true,
) {
    /** Returns a copy clamped to safe bounds for the given source [durationMs]. */
    fun validated(durationMs: Long): ConversionSettings {
        val safeDuration = durationMs.coerceAtLeast(0L)
        val clampedStart = startMs.coerceIn(0L, safeDuration)
        val minEnd =
            if (safeDuration > 100L) (clampedStart + 100L).coerceAtMost(safeDuration)
            else safeDuration
        val clampedEnd = endMs.coerceIn(minEnd, safeDuration)
        val maxFps = if (format == OutputFormat.WEBM) 60 else 30

        return copy(
            fps = fps.coerceIn(1, maxFps),
            maxDimensionPx = maxDimensionPx?.coerceIn(64, 4096),
            quality = quality.coerceIn(1, 100),
            loopCount = loopCount.coerceAtLeast(0),
            startMs = clampedStart,
            endMs = clampedEnd,
        )
    }

    companion object {
        /** Sensible defaults tailored to the chosen [format] and source video. */
        fun defaultsFor(
            format: OutputFormat,
            durationMs: Long,
            hasAudio: Boolean,
        ): ConversionSettings {
            val safeDuration = durationMs.coerceAtLeast(0L)
            return when (format) {
                OutputFormat.GIF ->
                    ConversionSettings(
                        format = OutputFormat.GIF,
                        fps = 12,
                        maxDimensionPx = null,
                        quality = 80,
                        loopCount = 0,
                        startMs = 0L,
                        endMs = safeDuration,
                        dither = true,
                    )

                OutputFormat.WEBP ->
                    ConversionSettings(
                        format = OutputFormat.WEBP,
                        fps = 15,
                        maxDimensionPx = null,
                        quality = 75,
                        loopCount = 0,
                        startMs = 0L,
                        endMs = safeDuration,
                        losslessWebp = false,
                    )

                OutputFormat.WEBM ->
                    ConversionSettings(
                        format = OutputFormat.WEBM,
                        fps = 24,
                        maxDimensionPx = null,
                        quality = 75,
                        loopCount = 0,
                        startMs = 0L,
                        endMs = safeDuration,
                        webmCodec = WebmCodec.VP8,
                        includeAudio = hasAudio,
                    )
            }.validated(safeDuration)
        }
    }
}
