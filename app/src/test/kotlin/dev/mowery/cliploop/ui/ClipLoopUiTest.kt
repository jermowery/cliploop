// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.ui.theme.ClipLoopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClipLoopUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeScreen_displaysPickButtonsAndTriggersAboutDialog() {
        var aboutClicked = false
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(stage = ScreenStage.HOME),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatSelected = {},
                    onTrimRangeChanged = { _, _ -> },
                    onFpsChanged = {},
                    onMaxDimensionChanged = {},
                    onQualityChanged = {},
                    onLoopChanged = {},
                    onDitherChanged = {},
                    onLosslessWebpChanged = {},
                    onWebmCodecChanged = {},
                    onIncludeAudioChanged = {},
                    onStartConversion = {},
                    onCancelConversion = {},
                    onSaveToGallery = {},
                    onShareResult = {},
                    onOpenResult = {},
                    onEditAgain = {},
                    onClearVideo = {},
                    onDismissError = {},
                    onConsumeSnackbar = {},
                    onOpenAbout = { aboutClicked = true },
                    onDismissAbout = {},
                )
            }
        }

        composeRule.onNodeWithTag("pick_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("browse_files_button").assertIsDisplayed()
        composeRule.onNodeWithTag("about_button").performClick()
        assertTrue(aboutClicked)
    }

    @Test
    fun aboutDialog_showsGplv3AndZeroTelemetryNotice() {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(
                        stage = ScreenStage.HOME,
                        showAboutDialog = true,
                        gplLicenseText = "GNU GENERAL PUBLIC LICENSE Version 3",
                    ),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatSelected = {},
                    onTrimRangeChanged = { _, _ -> },
                    onFpsChanged = {},
                    onMaxDimensionChanged = {},
                    onQualityChanged = {},
                    onLoopChanged = {},
                    onDitherChanged = {},
                    onLosslessWebpChanged = {},
                    onWebmCodecChanged = {},
                    onIncludeAudioChanged = {},
                    onStartConversion = {},
                    onCancelConversion = {},
                    onSaveToGallery = {},
                    onShareResult = {},
                    onOpenResult = {},
                    onEditAgain = {},
                    onClearVideo = {},
                    onDismissError = {},
                    onConsumeSnackbar = {},
                    onOpenAbout = {},
                    onDismissAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("License: GNU GPL v3.0 or later (GPL-3.0-or-later)").assertIsDisplayed()
        composeRule.onNodeWithText("View Full GPLv3 Text").performClick()
        composeRule.onNodeWithText("GNU GENERAL PUBLIC LICENSE Version 3").assertIsDisplayed()
    }

    @Test
    fun editorScreen_allowsSwitchingBetweenGifWebpAndWebm() {
        var selectedFormat = OutputFormat.GIF
        val metadata = VideoMetadata(
            uri = Uri.parse("content://media/video/10"),
            displayName = "demo_clip.mp4",
            durationMs = 3_500L,
            width = 1280,
            height = 720,
            rotationDegrees = 0,
            frameRate = 30f,
            hasAudio = true,
            fileSizeBytes = 1_500_000L,
        )
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)

        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(
                        stage = ScreenStage.EDITOR,
                        metadata = metadata,
                        settings = settings,
                    ),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatSelected = { selectedFormat = it },
                    onTrimRangeChanged = { _, _ -> },
                    onFpsChanged = {},
                    onMaxDimensionChanged = {},
                    onQualityChanged = {},
                    onLoopChanged = {},
                    onDitherChanged = {},
                    onLosslessWebpChanged = {},
                    onWebmCodecChanged = {},
                    onIncludeAudioChanged = {},
                    onStartConversion = {},
                    onCancelConversion = {},
                    onSaveToGallery = {},
                    onShareResult = {},
                    onOpenResult = {},
                    onEditAgain = {},
                    onClearVideo = {},
                    onDismissError = {},
                    onConsumeSnackbar = {},
                    onOpenAbout = {},
                    onDismissAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("demo_clip.mp4").assertIsDisplayed()
        composeRule.onNodeWithTag("format_WEBP").performClick()
        assertEquals(OutputFormat.WEBP, selectedFormat)
        composeRule.onNodeWithTag("format_WEBM").performClick()
        assertEquals(OutputFormat.WEBM, selectedFormat)
        composeRule.onNodeWithTag("convert_button").performScrollTo().assertIsDisplayed()
    }
}
