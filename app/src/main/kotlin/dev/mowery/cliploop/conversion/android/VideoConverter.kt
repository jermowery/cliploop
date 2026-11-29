// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.createBitmap
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.gif.GifEncoder
import dev.mowery.cliploop.conversion.gif.GifFrameScratch
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.conversion.util.YuvConverter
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
 * Animated WebP, and WebM files inside `cacheDir/converted/` using multi-core pipelined encoding.
 */
class AndroidVideoConverter(context: Context) : VideoConverter {

    private val appContext = context.applicationContext
    private val webmTranscoder = WebmTranscoder(appContext)
    private val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    private class EncodedGifFrame(
        val index: Int,
        val bytes: ByteArray,
    )

    private class WebpJobConfig(
        val results: Array<WebpAnimFrame?>,
        val completed: AtomicInteger,
        val targetWidth: Int,
        val targetHeight: Int,
        val compressFormat: Bitmap.CompressFormat,
        val compressQuality: Int,
        val frameDurationMs: Int,
        val total: Int,
        val onProgress: (ConversionProgress) -> Unit,
    )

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

    private class GifJobConfig(
        val targetWidth: Int,
        val targetHeight: Int,
        val delayMs: Int,
        val dither: Boolean,
        val total: Int,
        val onProgress: (ConversionProgress) -> Unit,
    )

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
            val delayMs = (1000.0 / settings.fps.toDouble()).roundToInt().coerceAtLeast(20)
            val jobConfig =
                GifJobConfig(
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    delayMs = delayMs,
                    dither = settings.dither,
                    total = timestampsUs.size,
                    onProgress = onProgress,
                )

            BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
                GifEncoder(out, targetWidth, targetHeight, settings.loopCount).use { encoder ->
                    runGifPipeline(metadata, timestampsUs, jobConfig, encoder)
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

    private suspend fun runGifPipeline(
        metadata: VideoMetadata,
        timestampsUs: List<Long>,
        config: GifJobConfig,
        encoder: GifEncoder,
    ) = coroutineScope {
        val pixelCount = config.targetWidth.toLong() * config.targetHeight.toLong()
        val maxWorkers = if (pixelCount > 2_500_000L) 4 else 6
        val workers =
            Runtime.getRuntime()
                .availableProcessors()
                .coerceIn(2, maxWorkers)
                .coerceAtMost(config.total)
        val yuvPool = YuvPlanePool(maxPooled = workers + 2)
        val rawFrames = Channel<ExtractedVideoFrame>(capacity = workers)
        val encodedFrames = Channel<EncodedGifFrame>(capacity = workers * 2)
        val activeWorkers = AtomicInteger(workers)

        launch {
            streamFramesToChannel(
                metadata = metadata,
                timestampsUs = timestampsUs,
                targetWidth = config.targetWidth,
                targetHeight = config.targetHeight,
                rawFrames = rawFrames,
                planePool = yuvPool,
                emitDuplicatesAsMarkers = true,
            )
        }
        repeat(workers) {
            launch(Dispatchers.Default) {
                runGifWorker(rawFrames, encodedFrames, activeWorkers, yuvPool, config)
            }
        }
        writeGifFramesInOrder(encodedFrames, encoder, config.total, config.onProgress)
    }

    private suspend fun runGifWorker(
        rawFrames: Channel<ExtractedVideoFrame>,
        encodedFrames: Channel<EncodedGifFrame>,
        activeWorkers: AtomicInteger,
        yuvPool: YuvPlanePool,
        config: GifJobConfig,
    ) {
        val gifScratch = GifFrameScratch()
        try {
            for (frame in rawFrames) {
                val bytes =
                    try {
                        when {
                            frame.isDuplicate ->
                                GifEncoder.encodeDuplicateFrameBytes(config.delayMs)
                            frame.yuv != null ->
                                GifEncoder.encodeYuvFrameBytes(
                                    planes = frame.yuv,
                                    width = config.targetWidth,
                                    height = config.targetHeight,
                                    delayMs = config.delayMs,
                                    dither = config.dither,
                                    scratch = gifScratch,
                                )

                            else ->
                                GifEncoder.encodeFrameBytes(
                                    argb = checkNotNull(frame.fallbackArgb),
                                    width = config.targetWidth,
                                    height = config.targetHeight,
                                    delayMs = config.delayMs,
                                    dither = config.dither,
                                    scratch = gifScratch,
                                )
                        }
                    } finally {
                        frame.yuv?.let { yuvPool.release(it) }
                    }
                encodedFrames.send(EncodedGifFrame(frame.index, bytes))
            }
        } finally {
            if (activeWorkers.decrementAndGet() == 0) {
                encodedFrames.close()
            }
        }
    }

    private suspend fun writeGifFramesInOrder(
        encodedFrames: Channel<EncodedGifFrame>,
        encoder: GifEncoder,
        total: Int,
        onProgress: (ConversionProgress) -> Unit,
    ) {
        val pending = HashMap<Int, ByteArray>()
        var nextWriteIndex = 0
        for (item in encodedFrames) {
            pending[item.index] = item.bytes
            while (pending.containsKey(nextWriteIndex)) {
                val frameBytes = checkNotNull(pending.remove(nextWriteIndex))
                encoder.writeEncodedFrame(frameBytes)
                nextWriteIndex++
                onProgress(
                    ConversionProgress(
                        currentFrame = nextWriteIndex,
                        totalFrames = total,
                        statusText =
                            appContext.getString(
                                R.string.progress_encoding_gif_frame,
                                nextWriteIndex,
                                total,
                            ),
                    )
                )
            }
        }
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
                    output = out,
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
        val total = timestampsUs.size
        val frameDurationMs = (1000.0 / settings.fps.toDouble()).roundToInt().coerceAtLeast(16)
        val compressFormat = resolveWebpCompressFormat(settings.losslessWebp)
        val compressQuality = if (settings.losslessWebp) 100 else settings.quality
        val results = arrayOfNulls<WebpAnimFrame>(total)
        val completed = AtomicInteger(0)

        val jobConfig =
            WebpJobConfig(
                results = results,
                completed = completed,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                compressFormat = compressFormat,
                compressQuality = compressQuality,
                frameDurationMs = frameDurationMs,
                total = total,
                onProgress = onProgress,
            )

        coroutineScope {
            val workers = workerCount.coerceAtMost(total)
            val rawFrames = Channel<ExtractedVideoFrame>(capacity = workers)
            launch {
                streamFramesToChannel(metadata, timestampsUs, targetWidth, targetHeight, rawFrames)
            }
            repeat(workers) {
                launch(Dispatchers.Default) { runWebpWorker(rawFrames, jobConfig) }
            }
        }

        return results.map { checkNotNull(it) { "Missing encoded WebP frame" } }
    }

    private suspend fun runWebpWorker(
        rawFrames: Channel<ExtractedVideoFrame>,
        config: WebpJobConfig,
    ) {
        val w = config.targetWidth
        val h = config.targetHeight
        val argbScratch = IntArray(w * h)
        val bitmap = createBitmap(w, h)
        val byteOut = ByteArrayOutputStream(32 * 1024)
        try {
            for (frame in rawFrames) {
                val argb = resolveArgb(frame, w, h, argbScratch)
                bitmap.setPixels(argb, 0, w, 0, 0, w, h)
                byteOut.reset()
                check(bitmap.compress(config.compressFormat, config.compressQuality, byteOut)) {
                    "Bitmap.compress failed for WebP frame ${frame.index + 1}"
                }
                val extracted = WebpAnimMuxer.extractFrameBitstream(byteOut.toByteArray())
                config.results[frame.index] =
                    WebpAnimFrame(bitstream = extracted, durationMs = config.frameDurationMs)
                val done = config.completed.incrementAndGet()
                config.onProgress(
                    ConversionProgress(
                        currentFrame = done,
                        totalFrames = config.total,
                        statusText =
                            appContext.getString(
                                R.string.progress_encoding_webp_frame,
                                done,
                                config.total,
                            ),
                    )
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun streamFramesToChannel(
        metadata: VideoMetadata,
        timestampsUs: List<Long>,
        targetWidth: Int,
        targetHeight: Int,
        rawFrames: Channel<ExtractedVideoFrame>,
        planePool: YuvPlanePool? = null,
        emitDuplicatesAsMarkers: Boolean = false,
    ) {
        var completed = false
        try {
            VideoFrameExtractor.extractVideoFrames(
                context = appContext,
                uri = metadata.uri,
                timestampsUs = timestampsUs,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                rotationDegrees = metadata.rotationDegrees,
                planePool = planePool,
                emitDuplicatesAsMarkers = emitDuplicatesAsMarkers,
            ) { frame ->
                rawFrames.send(frame)
            }
            completed = true
        } finally {
            rawFrames.close(
                if (completed) null else CancellationException("Frame extraction aborted")
            )
        }
    }

    private fun resolveArgb(
        frame: ExtractedVideoFrame,
        targetWidth: Int,
        targetHeight: Int,
        argbScratch: IntArray,
    ): IntArray =
        frame.fallbackArgb
            ?: argbScratch.also { out ->
                YuvConverter.yuv420ToScaledArgb(
                    planes = checkNotNull(frame.yuv),
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    outArgb = out,
                )
            }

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
