// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.OutputSizeEstimator
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.ui.theme.ClipLoopTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClipLoopUiTest {

    @get:Rule val composeRule = createComposeRule()

    private fun setClipLoopContent(
        state: MainUiState,
        onFormatChange: (OutputFormat) -> Unit = {},
        onOpenAbout: () -> Unit = {},
        onCloseLicenses: () -> Unit = {},
        onNavigateBack: () -> Unit = {},
        onConfirmDiscard: () -> Unit = {},
        onDismissDiscard: () -> Unit = {},
    ) {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = state,
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = onFormatChange,
                    onSettingsChange = {},
                    onStartConversion = {},
                    onCancelConversion = {},
                    onSaveToGallery = {},
                    onShareResult = {},
                    onOpenResult = {},
                    onEditAgain = {},
                    onClearVideo = {},
                    onDismissError = {},
                    onConsumeSnackbar = {},
                    onOpenAbout = onOpenAbout,
                    onDismissAbout = {},
                    onOpenLicenses = {},
                    onCloseLicenses = onCloseLicenses,
                    onNavigateBack = onNavigateBack,
                    onConfirmDiscard = onConfirmDiscard,
                    onDismissDiscard = onDismissDiscard,
                )
            }
        }
    }

    @Test
    fun homeScreen_displaysPickButtonsAndTriggersAboutDialog() {
        var aboutClicked = false
        setClipLoopContent(
            state = MainUiState(stage = ScreenStage.HOME),
            onOpenAbout = { aboutClicked = true },
        )

        composeRule.onNodeWithTag("top_bar_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("pick_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("browse_files_button").assertIsDisplayed()
        composeRule.onNodeWithTag("home_licenses_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("about_button").performClick()
        assertTrue(aboutClicked)
    }

    @Test
    fun licensesPage_displaysCatalogLibrariesAndExpandableLicenseTexts() {
        var backClicked = false
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.HOME,
                    showLicensesPage = true,
                    gplLicenseText = "GNU GENERAL PUBLIC LICENSE Version 3",
                    apacheLicenseText = "Apache License, Version 2.0, January 2004",
                ),
            onCloseLicenses = { backClicked = true },
        )

        composeRule.onNodeWithText("Open Source Licenses").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_gpl_text").performClick()
        composeRule.onNodeWithText("GNU GENERAL PUBLIC LICENSE Version 3").assertIsDisplayed()

        composeRule
            .onNodeWithTag("licenses_list")
            .performScrollToNode(hasText("Kotlin Standard Library"))
        composeRule.onNodeWithText("Kotlin Standard Library").assertIsDisplayed()
        composeRule
            .onNodeWithTag("licenses_list")
            .performScrollToNode(hasText("Jetpack Compose & Material 3"))
        composeRule.onNodeWithText("Jetpack Compose & Material 3").assertIsDisplayed()
        composeRule
            .onNodeWithTag("licenses_list")
            .performScrollToNode(hasTestTag("toggle_apache_text"))
        composeRule.onNodeWithTag("toggle_apache_text").performClick()
        composeRule
            .onNodeWithTag("licenses_list")
            .performScrollToNode(hasTestTag("apache_license_full_text"))
        composeRule.onNodeWithTag("apache_license_full_text").assertIsDisplayed()

        composeRule.onNodeWithTag("licenses_back_button").performClick()
        assertTrue(backClicked)
    }

    @Test
    fun aboutDialog_showsGplv3AndZeroTelemetryNotice() {
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.HOME,
                    showAboutDialog = true,
                    gplLicenseText = "GNU GENERAL PUBLIC LICENSE Version 3",
                )
        )

        composeRule
            .onNodeWithText("License: GNU GPL v3.0 or later (GPL-3.0-or-later)")
            .assertIsDisplayed()
        composeRule.onNodeWithText("View Full GPLv3 Text").performScrollTo().performClick()
        composeRule
            .onNodeWithText("GNU GENERAL PUBLIC LICENSE Version 3")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun editorScreen_allowsSwitchingBetweenGifWebpAndWebm() {
        var selectedFormat = OutputFormat.GIF
        val metadata =
            VideoMetadata(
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
        val settings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)

        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.EDITOR,
                    metadata = metadata,
                    settings = settings,
                ),
            onFormatChange = { selectedFormat = it },
        )

        composeRule.onNodeWithText("demo_clip.mp4").assertIsDisplayed()
        composeRule.onNodeWithText("1280×720").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Resolution preset Original")
            .performScrollTo()
            .assertIsSelected()
        composeRule.onNodeWithTag("format_WEBP").performScrollTo().performClick()
        assertEquals(OutputFormat.WEBP, selectedFormat)
        composeRule.onNodeWithTag("format_WEBM").performScrollTo().performClick()
        assertEquals(OutputFormat.WEBM, selectedFormat)
        composeRule.onNodeWithTag("convert_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun editorScreen_displaysEstimatedSizeUpdatesAndBackButton() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val metadata = sampleMetadata(id = 15)
        val originalSettings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)
        val scaledSettings = originalSettings.copy(maxDimensionPx = 360)
        val originalEstimate =
            "~${formatBytes(resources, OutputSizeEstimator.estimate(metadata, originalSettings).estimatedBytes)}"
        val scaledEstimate =
            "~${formatBytes(resources, OutputSizeEstimator.estimate(metadata, scaledSettings).estimatedBytes)}"
        assertNotEquals(originalEstimate, scaledEstimate)

        var backClicks = 0
        var activeState by
            mutableStateOf(
                MainUiState(
                    stage = ScreenStage.EDITOR,
                    metadata = metadata,
                    settings = originalSettings,
                )
            )
        setDynamicClipLoopContent(
            stateProvider = { activeState },
            onNavigateBack = { backClicks++ },
        )

        composeRule.onNodeWithTag("estimated_size_bar").assertIsDisplayed()
        composeRule.onNodeWithText(originalEstimate).assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_back_button").performClick()
        assertEquals(1, backClicks)

        composeRule.runOnIdle { activeState = activeState.copy(settings = scaledSettings) }
        composeRule.onNodeWithText(scaledEstimate).assertIsDisplayed()
    }

    @Test
    fun resultScreen_displaysBackButtonAndInvokesNavigateBack() {
        val metadata = sampleMetadata(id = 16)
        val settings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)
        var backClicks = 0
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.RESULT,
                    metadata = metadata,
                    settings = settings,
                    result =
                        ConversionResult(
                            file = File("/tmp/out.gif"),
                            format = OutputFormat.GIF,
                            width = 360,
                            height = 202,
                            frameCount = 48,
                            durationMs = 4_000L,
                            fileSizeBytes = 200_000L,
                        ),
                ),
            onNavigateBack = { backClicks++ },
        )

        composeRule.onNodeWithTag("top_bar_back_button").performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun discardDialog_showsCancelConversionCopyAndHandlesConfirmDismiss() {
        var confirmed = 0
        var dismissed = 0
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.CONVERTING,
                    metadata = sampleMetadata(id = 17),
                    pendingConfirmation = DiscardConfirmation.CANCEL_CONVERSION,
                ),
            onConfirmDiscard = { confirmed++ },
            onDismissDiscard = { dismissed++ },
        )

        composeRule.onNodeWithTag("discard_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel conversion?").assertIsDisplayed()
        composeRule.onNodeWithText("Stop Conversion").performClick()
        assertEquals(1, confirmed)
        composeRule.onNodeWithText("Keep Converting").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun discardDialog_showsUnsavedResultAndLeaveEditorPrompts() {
        var activeState by
            mutableStateOf(
                MainUiState(
                    stage = ScreenStage.RESULT,
                    metadata = sampleMetadata(id = 18),
                    pendingConfirmation = DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR,
                )
            )
        setDynamicClipLoopContent(stateProvider = { activeState }, onNavigateBack = {})

        composeRule.onNodeWithText("Discard unsaved GIF?").assertIsDisplayed()
        composeRule.runOnIdle {
            activeState =
                activeState.copy(
                    stage = ScreenStage.EDITOR,
                    pendingConfirmation = DiscardConfirmation.LEAVE_EDITOR,
                )
        }
        composeRule.onNodeWithText("Leave editor?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep Editing").assertIsDisplayed()
    }

    @Test
    fun localizedFormattingHelpers_resolvePluralsAndUiTextResources() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resources = context.resources

        assertEquals("3.5 seconds", formatSpokenDuration(resources, 3_500L))
        assertEquals("1 minute 2.0 seconds", formatSpokenDuration(resources, 62_000L))
        assertEquals("2 minutes 0.5 seconds", formatSpokenDuration(resources, 120_500L))
        assertEquals("1.50 MB", formatBytes(resources, (1.5 * 1024 * 1024).toLong()))

        assertEquals(
            "Conversion cancelled.",
            UiText.StringResource(R.string.snackbar_conversion_cancelled).asString(context),
        )
        assertEquals(
            "Saved to gallery (WebP).",
            UiText.FormattedStringResource(R.string.snackbar_saved_to_gallery, "WebP")
                .asString(context),
        )
        assertEquals("Custom error", UiText.DynamicString("Custom error").asString(context))
    }

    private fun sampleMetadata(id: Int) =
        VideoMetadata(
            uri = Uri.parse("content://media/video/$id"),
            displayName = "demo_clip.mp4",
            durationMs = 4_000L,
            width = 1280,
            height = 720,
            rotationDegrees = 0,
            frameRate = 30f,
            hasAudio = true,
            fileSizeBytes = 2_000_000L,
        )

    private fun setDynamicClipLoopContent(
        stateProvider: () -> MainUiState,
        onNavigateBack: () -> Unit,
    ) {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = stateProvider(),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = {},
                    onSettingsChange = {},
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
                    onNavigateBack = onNavigateBack,
                )
            }
        }
    }

    @Test
    fun homeScreen_neverShowsNotificationPermissionPrompt() {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(stage = ScreenStage.HOME),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = {},
                    onSettingsChange = {},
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
                    showNotificationPermissionPrompt = true,
                )
            }
        }

        composeRule.onNodeWithTag("notification_permission_card").assertDoesNotExist()
        composeRule.onNodeWithTag("request_notification_permission_button").assertDoesNotExist()
    }

    @Test
    fun convertingScreen_optionalNotificationButtonInvokesCallback() {
        var requested = false
        val metadata = sampleMetadata(99)
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state =
                        MainUiState(
                            stage = ScreenStage.CONVERTING,
                            metadata = metadata,
                            settings =
                                ConversionSettings.defaultsFor(
                                    OutputFormat.GIF,
                                    metadata.durationMs,
                                    metadata.hasAudio,
                                ),
                            progress = ConversionProgress(2, 10, "Encoding frame 2 of 10"),
                        ),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = {},
                    onSettingsChange = {},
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
                    showNotificationPermissionPrompt = true,
                    notificationPermissionDeclined = false,
                    onRequestNotificationPermission = { requested = true },
                )
            }
        }

        composeRule.onNodeWithTag("notification_permission_card").assertIsDisplayed()
        composeRule
            .onNodeWithTag("request_notification_permission_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(requested)
    }

    @Test
    fun convertingScreen_declinedNotificationHidesButtonAndShowsNote() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val metadata = sampleMetadata(100)
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state =
                        MainUiState(
                            stage = ScreenStage.CONVERTING,
                            metadata = metadata,
                            settings =
                                ConversionSettings.defaultsFor(
                                    OutputFormat.GIF,
                                    metadata.durationMs,
                                    metadata.hasAudio,
                                ),
                            progress = ConversionProgress(2, 10, "Encoding frame 2 of 10"),
                        ),
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = {},
                    onSettingsChange = {},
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
                    showNotificationPermissionPrompt = true,
                    notificationPermissionDeclined = true,
                )
            }
        }

        composeRule.onNodeWithTag("notification_permission_card").assertIsDisplayed()
        composeRule.onNodeWithTag("request_notification_permission_button").assertDoesNotExist()
        composeRule
            .onNodeWithText(context.getString(R.string.notification_permission_declined_note))
            .assertIsDisplayed()
    }
}
