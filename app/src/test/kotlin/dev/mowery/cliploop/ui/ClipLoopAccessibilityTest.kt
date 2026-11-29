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
class ClipLoopAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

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
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(
                        stage = ScreenStage.HOME,
                        errorMessage = "Could not open video.",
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

        composeRule.onNodeWithText("Convert Videos Offline").assert(hasHeading())
        composeRule.onNodeWithContentDescription("Error: Could not open video.")
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
        composeRule.onNodeWithContentDescription("About and License").assertExists()
    }

    @Test
    fun editorScreen_mergesSwitchesExposesSliderDescriptionsAndSupportsTrimButtons() {
        var trimmedStart = -1L
        var trimmedEnd = -1L
        var loopValue = true
        val metadata = VideoMetadata(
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
        val settings = ConversionSettings.defaultsFor(OutputFormat.WEBP, metadata.durationMs, metadata.hasAudio)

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
                    onFormatSelected = {},
                    onTrimRangeChanged = { s, e ->
                        trimmedStart = s
                        trimmedEnd = e
                    },
                    onFpsChanged = {},
                    onMaxDimensionChanged = {},
                    onQualityChanged = {},
                    onLoopChanged = { loopValue = it },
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

        // Section headings
        composeRule.onNodeWithText("Output Format").assert(hasHeading())
        composeRule.onNodeWithText("Trim Clip").assert(hasHeading())

        // Slider semantic labels & state descriptions
        composeRule.onNodeWithTag("trim_range_slider")
            .performScrollTo()
            .assert(hasContentDescription("Trim clip range"))
        composeRule.onNodeWithTag("fps_slider")
            .performScrollTo()
            .assert(hasContentDescription("Frame rate"))
            .assert(hasStateDescription("15 frames per second"))
        composeRule.onNodeWithTag("quality_slider")
            .performScrollTo()
            .assert(hasContentDescription("Quality"))
            .assert(hasStateDescription("75 percent"))

        // Discrete trim controls for Switch Access / Voice Access / TalkBack
        composeRule.onNodeWithTag("trim_start_inc").performScrollTo().performClick()
        assertEquals(500L, trimmedStart)
        assertEquals(5_000L, trimmedEnd)

        composeRule.onNodeWithTag("trim_end_dec").performScrollTo().performClick()
        assertEquals(0L, trimmedStart)
        assertEquals(4_500L, trimmedEnd)

        // SwitchRow merged as a single Role.Switch toggleable node
        composeRule.onNodeWithText("Loop infinitely")
            .performScrollTo()
            .assert(hasRole(Role.Switch))
            .performClick()
        assertTrue(!loopValue)
    }

    @Test
    fun licensesScreen_exposesHeadingsAndUniqueLibraryLabels() {
        composeRule.setContent {
            ClipLoopTheme(dynamicColor = false) {
                ClipLoopApp(
                    state = MainUiState(
                        stage = ScreenStage.HOME,
                        showLicensesPage = true,
                        gplLicenseText = "GNU GPL v3",
                        apacheLicenseText = "Apache License, Version 2.0",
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
                    onOpenLicenses = {},
                    onCloseLicenses = {},
                )
            }
        }

        composeRule.onNodeWithTag("licenses_list")
            .performScrollToNode(hasContentDescription("Open Kotlin Standard Library project website"))
        composeRule.onNodeWithContentDescription("Open Kotlin Standard Library project website")
            .assertExists()
    }
}
