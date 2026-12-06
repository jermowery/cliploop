// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.gif.GifEncoder
import dev.mowery.cliploop.conversion.io.asByteSink
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.conversion.webp.WebpAnimFrame
import dev.mowery.cliploop.conversion.webp.WebpAnimMuxer
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Converts a video described by [VideoMetadata] according to [ConversionSettings]. */
interface VideoConverter {
    suspend fun convert(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult
}

/**
 * Pure Kotlin + Android Framework implementation of [VideoConverter]. Produces Animated GIF,
 * Animated WebP, and WebM files inside `cacheDir/converted/`.
 */
class AndroidVideoConverter(context: Context) : VideoConverter {

    private val appContext = context.applicationContext
    private val webmTranscoder = WebmTranscoder(appContext)

    override suspend fun convert(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult =
        withContext(Dispatchers.Default) {
            val validSettings = settings.validated(metadata.durationMs)
            val outputDir = File(appContext.cacheDir, "converted").apply { mkdirs() }
            pruneOldOutputs(outputDir)

            val baseName =
                metadata.displayName
                    .substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .take(40)
                    .ifBlank { "cliploop" }
            val outputFile =
                File(
                    outputDir,
                    "${baseName}_${UUID.randomUUID().toString().take(8)}.${validSettings.format.fileExtension}",
                )

            when (validSettings.format) {
                OutputFormat.GIF -> convertToGif(metadata, validSettings, outputFile, onProgress)
                OutputFormat.WEBP -> convertToWebp(metadata, validSettings, outputFile, onProgress)
                OutputFormat.WEBM ->
                    webmTranscoder.transcode(metadata, validSettings, outputFile, onProgress)
            }
        }

    private suspend fun convertToGif(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        outputFile: File,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult =
        withOutputCleanup(outputFile) {
            val (targetWidth, targetHeight) = targetDimensions(metadata, settings)
            val timestampsUs =
                GeometryUtils.computeSampleTimestampsUs(
                    settings.startMs,
                    settings.endMs,
                    settings.fps,
                )
            val clipDurationMs = (settings.endMs - settings.startMs).coerceAtLeast(100L)
            val frameDelaysMs =
                GeometryUtils.computeGifFrameDelaysMs(clipDurationMs, timestampsUs.size)
            val argbPixels = IntArray(targetWidth * targetHeight)

            BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
                GifEncoder(out.asByteSink(), targetWidth, targetHeight, settings.loopCount).use {
                    encoder ->
                    VideoFrameExtractor.extractFrames(
                        context = appContext,
                        uri = metadata.uri,
                        timestampsUs = timestampsUs,
                        targetWidth = targetWidth,
                        targetHeight = targetHeight,
                        rotationDegrees = metadata.rotationDegrees,
                    ) { index, total, bitmap ->
                        currentCoroutineContext().ensureActive()
                        bitmap.getPixels(
                            argbPixels,
                            0,
                            targetWidth,
                            0,
                            0,
                            targetWidth,
                            targetHeight,
                        )
                        encoder.addFrame(
                            argbPixels,
                            targetWidth,
                            targetHeight,
                            frameDelaysMs[index],
                            settings.dither,
                        )
                        onProgress(
                            buildFrameProgress(
                                index + 1,
                                total,
                                R.string.progress_encoding_gif_frame,
                            )
                        )
                    }
                }
            }

            buildResult(
                outputFile,
                OutputFormat.GIF,
                targetWidth,
                targetHeight,
                timestampsUs.size,
                settings,
            )
        }

    private suspend fun convertToWebp(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        outputFile: File,
        onProgress: (ConversionProgress) -> Unit,
    ): ConversionResult =
        withOutputCleanup(outputFile) {
            val (targetWidth, targetHeight) = targetDimensions(metadata, settings)
            val timestampsUs =
                GeometryUtils.computeSampleTimestampsUs(
                    settings.startMs,
                    settings.endMs,
                    settings.fps,
                )
            val frames =
                collectWebpFrames(
                    metadata,
                    settings,
                    timestampsUs,
                    targetWidth,
                    targetHeight,
                    onProgress,
                )

            onProgress(
                ConversionProgress(
                    currentFrame = timestampsUs.size,
                    totalFrames = timestampsUs.size,
                    statusText = appContext.getString(R.string.progress_muxing_webp),
                )
            )
            BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
                WebpAnimMuxer.mux(
                    canvasWidth = targetWidth,
                    canvasHeight = targetHeight,
                    loopCount = settings.loopCount,
                    frames = frames,
                    output = out.asByteSink(),
                )
            }

            buildResult(
                outputFile,
                OutputFormat.WEBP,
                targetWidth,
                targetHeight,
                timestampsUs.size,
                settings,
            )
        }

    private suspend fun collectWebpFrames(
        metadata: VideoMetadata,
        settings: ConversionSettings,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        onProgress: (ConversionProgress) -> Unit,
    ): List<WebpAnimFrame> {
        val frameDurationMs = (1000.0 / settings.fps.toDouble()).roundToInt().coerceAtLeast(16)
        val compressFormat = resolveWebpCompressFormat(settings.losslessWebp)
        val compressQuality = if (settings.losslessWebp) 100 else settings.quality
        val frames = ArrayList<WebpAnimFrame>(timestampsUs.size)

        VideoFrameExtractor.extractFrames(
            context = appContext,
            uri = metadata.uri,
            timestampsUs = timestampsUs,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            rotationDegrees = metadata.rotationDegrees,
        ) { index, total, bitmap ->
            currentCoroutineContext().ensureActive()
            val singleFrameOut = ByteArrayOutputStream(32 * 1024)
            check(bitmap.compress(compressFormat, compressQuality, singleFrameOut)) {
                "Bitmap.compress failed for WebP frame ${index + 1}"
            }
            val extracted = WebpAnimMuxer.extractFrameBitstream(singleFrameOut.toByteArray())
            frames.add(WebpAnimFrame(bitstream = extracted, durationMs = frameDurationMs))
            onProgress(buildFrameProgress(index + 1, total, R.string.progress_encoding_webp_frame))
        }
        return frames
    }

    private fun buildFrameProgress(
        currentFrame: Int,
        totalFrames: Int,
        statusResId: Int,
    ): ConversionProgress =
        ConversionProgress(
            currentFrame = currentFrame,
            totalFrames = totalFrames,
            statusText = appContext.getString(statusResId, currentFrame, totalFrames),
        )

    private fun targetDimensions(
        metadata: VideoMetadata,
        settings: ConversionSettings,
    ): Pair<Int, Int> =
        GeometryUtils.computeScaledDimensions(
            sourceWidth = metadata.width,
            sourceHeight = metadata.height,
            rotationDegrees = metadata.rotationDegrees,
            maxDimensionPx = settings.maxDimensionPx,
            alignment = 2,
        )

    private fun buildResult(
        outputFile: File,
        format: OutputFormat,
        width: Int,
        height: Int,
        frameCount: Int,
        settings: ConversionSettings,
    ): ConversionResult =
        ConversionResult(
            file = outputFile,
            format = format,
            width = width,
            height = height,
            frameCount = frameCount,
            durationMs = (settings.endMs - settings.startMs).coerceAtLeast(100L),
            fileSizeBytes = outputFile.length(),
        )

    private inline fun <T> withOutputCleanup(
        outputFile: File,
        block: () -> T,
    ): T {
        var succeeded = false
        return try {
            val result = block()
            succeeded = true
            result
        } finally {
            if (!succeeded) {
                runCatching { outputFile.delete() }
            }
        }
    }

    private fun resolveWebpCompressFormat(lossless: Boolean): Bitmap.CompressFormat {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }
    }

    private fun pruneOldOutputs(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        files.forEachIndexed { index, file ->
            if (index >= 10 || file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }
}
