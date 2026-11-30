// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.mowery.cliploop.conversion.android.ActiveConversionSnapshot
import dev.mowery.cliploop.conversion.android.AndroidVideoMetadataSource
import dev.mowery.cliploop.conversion.android.ConversionSessionStore
import dev.mowery.cliploop.conversion.android.ServiceConversionHost
import dev.mowery.cliploop.conversion.android.VideoFrameExtractor
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversionPipelineE2ETest {

    @get:Rule val composeRule = createEmptyComposeRule()

    private val createdFiles = mutableListOf<File>()

    private fun targetContext(): Context =
        InstrumentationRegistry.getInstrumentation().targetContext

    private fun createTempVideoFile(name: String): File {
        val dir = File(targetContext().cacheDir, "converted").apply { mkdirs() }
        return File(dir, name).also { createdFiles += it }
    }

    private fun contentUriFor(file: File): Uri =
        FileProvider.getUriForFile(targetContext(), "dev.mowery.cliploop.fileprovider", file)

    @After
    fun tearDown() {
        ConversionSessionStore.cancelActive()
        ConversionSessionStore.clearTerminal()
        createdFiles.forEach { file -> runCatching { file.delete() } }
        createdFiles.clear()
    }

    @Test
    fun sparseGopVideo_sequentialSurfaceExtractor_decodesDistinctRightSideUpFrames() = runBlocking {
        val context = targetContext()
        val videoFile = createTempVideoFile("e2e_sparse_gop.mp4")
        val width = 320
        val height = 240
        val frameCount = 30

        TestVideoGenerator.generateMp4(
            outputFile = videoFile,
            width = width,
            height = height,
            fps = 15,
            frameCount = frameCount,
            iFrameIntervalSec = 10,
        ) { frameIndex, pixels ->
            val t = frameIndex.toFloat() / (frameCount - 1).toFloat()
            val topColor =
                Color.rgb(
                    (255f * t).toInt().coerceIn(0, 255),
                    (255f * (1f - t)).toInt().coerceIn(0, 255),
                    0,
                )
            for (y in 0 until height) {
                val color = if (y < height / 2) topColor else Color.BLUE
                val rowOffset = y * width
                for (x in 0 until width) {
                    pixels[rowOffset + x] = color
                }
            }
        }

        val targetTimestampsUs = listOf(0L, 400_000L, 800_000L, 1_200_000L, 1_600_000L)
        val decodedSnapshots = mutableListOf<Bitmap>()
        try {
            VideoFrameExtractor.extractFrames(
                context = context,
                uri = contentUriFor(videoFile),
                timestampsUs = targetTimestampsUs,
                targetWidth = 160,
                targetHeight = 120,
                rotationDegrees = 0,
            ) { _, _, bitmap ->
                decodedSnapshots += bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }

            assertEquals(5, decodedSnapshots.size)
            decodedSnapshots.forEach { bmp ->
                assertEquals(160, bmp.width)
                assertEquals(120, bmp.height)
                assertEquals(Bitmap.Config.ARGB_8888, bmp.config)
            }

            val firstTop = decodedSnapshots.first().getPixel(80, 30)
            assertTrue(
                "Expected frame 0 top to be green, was #${Integer.toHexString(firstTop)}",
                Color.green(firstTop) > Color.red(firstTop) + 80,
            )

            val lastTop = decodedSnapshots.last().getPixel(80, 30)
            assertTrue(
                "Expected frame 4 top to be red (no keyframe snapping), was #${Integer.toHexString(lastTop)}",
                Color.red(lastTop) > Color.green(lastTop) + 80,
            )

            val lastBottom = decodedSnapshots.last().getPixel(80, 90)
            assertTrue(
                "Expected frame 4 bottom to remain blue (right-side-up), was #${Integer.toHexString(lastBottom)}",
                Color.blue(lastBottom) > Color.red(lastBottom) + 80 &&
                    Color.blue(lastBottom) > Color.green(lastBottom) + 80,
            )
        } finally {
            decodedSnapshots.forEach { it.recycle() }
        }
    }

    @Test
    fun rotated90Video_sequentialSurfaceExtractor_preservesPortraitOrientation() = runBlocking {
        val context = targetContext()
        val videoFile = createTempVideoFile("e2e_rotated90.mp4")
        val rawWidth = 320
        val rawHeight = 240

        TestVideoGenerator.generateMp4(
            outputFile = videoFile,
            width = rawWidth,
            height = rawHeight,
            fps = 10,
            frameCount = 10,
            iFrameIntervalSec = 5,
            orientationHint = 90,
        ) { _, pixels ->
            for (y in 0 until rawHeight) {
                val rowOffset = y * rawWidth
                for (x in 0 until rawWidth) {
                    // Rotating 90° clockwise puts raw left (red) at portrait top, raw right (blue)
                    // at bottom.
                    pixels[rowOffset + x] = if (x < rawWidth / 2) Color.RED else Color.BLUE
                }
            }
        }

        val uri = contentUriFor(videoFile)
        val metadata = AndroidVideoMetadataSource(context).extractMetadata(uri)
        assertEquals(90, metadata.rotationDegrees)

        val decodedSnapshots = mutableListOf<Bitmap>()
        try {
            VideoFrameExtractor.extractFrames(
                context = context,
                uri = uri,
                timestampsUs = listOf(0L, 500_000L),
                targetWidth = 120,
                targetHeight = 160,
                rotationDegrees = metadata.rotationDegrees,
            ) { _, _, bitmap ->
                decodedSnapshots += bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }

            assertEquals(2, decodedSnapshots.size)
            val portrait = decodedSnapshots.last()
            assertEquals(120, portrait.width)
            assertEquals(160, portrait.height)

            val topCenter = portrait.getPixel(60, 40)
            val bottomCenter = portrait.getPixel(60, 120)
            assertTrue(
                "Expected portrait top half to be red, was #${Integer.toHexString(topCenter)}",
                Color.red(topCenter) > Color.blue(topCenter) + 80,
            )
            assertTrue(
                "Expected portrait bottom half to be blue, was #${Integer.toHexString(bottomCenter)}",
                Color.blue(bottomCenter) > Color.red(bottomCenter) + 80,
            )
        } finally {
            decodedSnapshots.forEach { it.recycle() }
        }
    }

    @Test
    fun foregroundService_convertsSparseGopVideoToGif() = runBlocking {
        val context = targetContext()
        val videoFile = createTempVideoFile("e2e_fgs_gif.mp4")
        generateColorSweepVideo(videoFile)
        val metadata = AndroidVideoMetadataSource(context).extractMetadata(contentUriFor(videoFile))

        val outFile = runForegroundConversion(context, metadata, OutputFormat.GIF)

        assertTrue("GIF output missing or empty", outFile.length() > 0L)
        val header = outFile.inputStream().use { it.readNBytes(6) }
        assertEquals("GIF89a", String(header, Charsets.US_ASCII))
        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(outFile))
        assertTrue(drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0)
    }

    @Test
    fun foregroundService_convertsSparseGopVideoToWebp() = runBlocking {
        val context = targetContext()
        val videoFile = createTempVideoFile("e2e_fgs_webp.mp4")
        generateColorSweepVideo(videoFile)
        val metadata = AndroidVideoMetadataSource(context).extractMetadata(contentUriFor(videoFile))

        val outFile = runForegroundConversion(context, metadata, OutputFormat.WEBP)

        assertTrue("WEBP output missing or empty", outFile.length() > 0L)
        val header = outFile.inputStream().use { it.readNBytes(12) }
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WEBP", String(header, 8, 4, Charsets.US_ASCII))
        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(outFile))
        assertTrue(drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0)
    }

    @Test
    fun shareIntentToForegroundServiceConversion_displaysResultScreen() {
        val context = targetContext()
        val videoFile = createTempVideoFile("e2e_ui_share.mp4")
        generateColorSweepVideo(videoFile)
        val uri = contentUriFor(videoFile)

        val shareIntent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

        ActivityScenario.launch<MainActivity>(shareIntent).use {
            composeRule.waitUntil(timeoutMillis = 15_000L) {
                composeRule.onAllNodesWithTag("convert_button").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("convert_button").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 30_000L) {
                composeRule.onAllNodesWithTag("save_button").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("save_button").assertIsDisplayed()
            composeRule.onNodeWithTag("share_button").assertIsDisplayed()
        }
    }

    private suspend fun runForegroundConversion(
        context: Context,
        metadata: VideoMetadata,
        format: OutputFormat,
    ): File {
        var outFile: File? = null
        ActivityScenario.launch(MainActivity::class.java).use {
            val host = ServiceConversionHost(context)
            val settings =
                ConversionSettings.defaultsFor(
                        format = format,
                        durationMs = metadata.durationMs,
                        hasAudio = metadata.hasAudio,
                    )
                    .copy(maxDimensionPx = 240, fps = 8)

            host.startConversion(metadata, settings)
            val terminal =
                withTimeout(30_000L) {
                    host.snapshot.first {
                        it is ActiveConversionSnapshot.Completed ||
                            it is ActiveConversionSnapshot.Failed ||
                            it is ActiveConversionSnapshot.Cancelled
                    }
                }
            host.clearTerminal()
            check(terminal is ActiveConversionSnapshot.Completed) {
                "Expected Completed for $format, got $terminal"
            }
            outFile = terminal.result.file.also { createdFiles += it }
        }
        return checkNotNull(outFile)
    }

    private fun generateColorSweepVideo(outputFile: File) {
        val width = 240
        val height = 180
        val frameCount = 15
        TestVideoGenerator.generateMp4(
            outputFile = outputFile,
            width = width,
            height = height,
            fps = 15,
            frameCount = frameCount,
            iFrameIntervalSec = 10,
        ) { frameIndex, pixels ->
            val t = frameIndex.toFloat() / (frameCount - 1).toFloat()
            val color =
                Color.rgb(
                    (255f * t).toInt().coerceIn(0, 255),
                    64,
                    (255f * (1f - t)).toInt().coerceIn(0, 255),
                )
            pixels.fill(color)
        }
    }
}
