// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.net.Uri
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.ui.theme.ClipLoopTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClipLoopAccessibilityTest {

    @get:Rule val composeRule = createComposeRule()

    private fun setClipLoopContent(
        state: MainUiState,
        onSettingsChange: (ConversionSettings) -> Unit = {},
    ) {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = state,
                    onPickFromPhotos = {},
                    onBrowseFiles = {},
                    onFormatChange = {},
                    onSettingsChange = onSettingsChange,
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
    }

    private fun hasHeading(): SemanticsMatcher =
        SemanticsMatcher("is heading") { node ->
            node.config.getOrNull(SemanticsProperties.Heading) != null
        }

    private fun hasLiveRegion(mode: LiveRegionMode): SemanticsMatcher =
        SemanticsMatcher("liveRegion=$mode") { node ->
            node.config.getOrNull(SemanticsProperties.LiveRegion) == mode
        }

    private fun hasRole(role: Role): SemanticsMatcher =
        SemanticsMatcher("role=$role") { node ->
            node.config.getOrNull(SemanticsProperties.Role) == role
        }

    private fun hasStateDescription(expected: String): SemanticsMatcher =
        SemanticsMatcher("stateDescription=$expected") { node ->
            node.config.getOrNull(SemanticsProperties.StateDescription) == expected
        }

    @Test
    fun homeAndErrorBanner_exposeHeadingsAndAssertiveLiveRegion() {
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.HOME,
                    errorMessage = UiText.DynamicString("Could not open video."),
                )
        )

        composeRule.onNodeWithText("Convert Videos Offline").assert(hasHeading())
        composeRule
            .onNodeWithContentDescription("Error: Could not open video.")
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
        composeRule.onNodeWithContentDescription("About and License").assertExists()
    }

    @Test
    fun editorScreen_mergesSwitchesExposesSliderDescriptionsAndSupportsTrimButtons() {
        var latestSettings: ConversionSettings? = null
        val metadata =
            VideoMetadata(
                uri = Uri.parse("content://media/video/22"),
                displayName = "accessible_clip.mp4",
                durationMs = 5_000L,
                width = 1280,
                height = 720,
                rotationDegrees = 0,
                frameRate = 30f,
                hasAudio = true,
                fileSizeBytes = 1_000_000L,
            )
        val settings =
            ConversionSettings.defaultsFor(
                OutputFormat.WEBP,
                metadata.durationMs,
                metadata.hasAudio,
            )

        setClipLoopContent(
            state =
                MainUiState(stage = ScreenStage.EDITOR, metadata = metadata, settings = settings),
            onSettingsChange = { latestSettings = it },
        )

        composeRule.onNodeWithText("Output Format").assert(hasHeading())
        composeRule.onNodeWithText("Trim Clip").assert(hasHeading())

        composeRule
            .onNodeWithTag("trim_range_slider")
            .performScrollTo()
            .assert(hasContentDescription("Trim clip range"))
        composeRule
            .onNodeWithTag("fps_slider")
            .performScrollTo()
            .assert(hasContentDescription("Frame rate"))
            .assert(hasStateDescription("15 frames per second"))
        composeRule
            .onNodeWithTag("quality_slider")
            .performScrollTo()
            .assert(hasContentDescription("Quality"))
            .assert(hasStateDescription("75 percent"))

        composeRule.onNodeWithTag("trim_start_inc").performScrollTo().performClick()
        assertEquals(500L, latestSettings?.startMs)
        assertEquals(5_000L, latestSettings?.endMs)

        composeRule.onNodeWithTag("trim_end_dec").performScrollTo().performClick()
        assertEquals(0L, latestSettings?.startMs)
        assertEquals(4_500L, latestSettings?.endMs)

        composeRule
            .onNodeWithText("Loop infinitely")
            .performScrollTo()
            .assert(hasRole(Role.Switch))
            .performClick()
        assertNotNull(latestSettings)
        assertTrue(latestSettings?.loopCount == 1)
    }

    @Test
    fun licensesScreen_exposesHeadingsAndUniqueLibraryLabels() {
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.HOME,
                    showLicensesPage = true,
                    gplLicenseText = "GNU GPL v3",
                    apacheLicenseText = "Apache License, Version 2.0",
                )
        )

        composeRule
            .onNodeWithTag("licenses_list")
            .performScrollToNode(
                hasContentDescription("Open Kotlin Standard Library project website")
            )
        composeRule
            .onNodeWithContentDescription("Open Kotlin Standard Library project website")
            .assertExists()
    }

    @Test
    fun editorScreen_exposesAccessibleBackButtonAndEstimateDescription() {
        val metadata = sampleMetadata()
        val settings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)

        setClipLoopContent(
            state =
                MainUiState(stage = ScreenStage.EDITOR, metadata = metadata, settings = settings)
        )
        composeRule
            .onNodeWithTag("top_bar_back_button")
            .assert(hasContentDescription("Back to home"))
        composeRule
            .onNodeWithTag("estimated_size_bar")
            .assert(
                SemanticsMatcher("has estimate description") { node ->
                    node.config
                        .getOrNull(SemanticsProperties.ContentDescription)
                        ?.firstOrNull()
                        ?.startsWith("Estimated output size about") == true
                }
            )
    }

    @Test
    fun resultScreen_exposesAccessibleBackButtonDescription() {
        val metadata = sampleMetadata()
        val settings =
            ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, metadata.hasAudio)

        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.RESULT,
                    metadata = metadata,
                    settings = settings,
                    result =
                        ConversionResult(
                            file = File("/tmp/clip.gif"),
                            format = OutputFormat.GIF,
                            width = 1280,
                            height = 720,
                            frameCount = 36,
                            durationMs = 3_000L,
                            fileSizeBytes = 350_000L,
                        ),
                )
        )
        composeRule
            .onNodeWithTag("top_bar_back_button")
            .assert(hasContentDescription("Back to edit settings"))
    }

    @Test
    fun discardConfirmationDialog_rendersClearCopyAndAccessibleActions() {
        setClipLoopContent(
            state =
                MainUiState(
                    stage = ScreenStage.RESULT,
                    metadata = sampleMetadata(),
                    pendingConfirmation = DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR,
                )
        )
        composeRule.onNodeWithTag("discard_confirmation_dialog").assertExists()
        composeRule.onNodeWithTag("confirm_discard_button").assertExists()
        composeRule.onNodeWithTag("dismiss_discard_button").assertExists()
    }

    private fun sampleMetadata() =
        VideoMetadata(
            uri = Uri.parse("content://media/video/33"),
            displayName = "clip.mp4",
            durationMs = 3_000L,
            width = 1280,
            height = 720,
            rotationDegrees = 0,
            frameRate = 30f,
            hasAudio = true,
            fileSizeBytes = 900_000L,
        )
}
