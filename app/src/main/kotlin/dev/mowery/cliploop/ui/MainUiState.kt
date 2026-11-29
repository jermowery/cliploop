// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.graphics.Bitmap
import android.net.Uri
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.VideoMetadata

/** Confirmation prompt shown before discarding active work, unsaved output, or edits. */
enum class DiscardConfirmation {
    CANCEL_CONVERSION,
    DISCARD_UNSAVED_RESULT_TO_EDITOR,
    DISCARD_UNSAVED_RESULT_TO_HOME,
    LEAVE_EDITOR,
}

/** Active screen state in ClipLoop's unidirectional UI flow. */
enum class ScreenStage {
    HOME,
    LOADING_VIDEO,
    EDITOR,
    CONVERTING,
    RESULT,
}

/** Immutable UI state rendered by [ClipLoopApp]. */
data class MainUiState(
    val stage: ScreenStage = ScreenStage.HOME,
    val metadata: VideoMetadata? = null,
    val previewThumbnail: Bitmap? = null,
    val settings: ConversionSettings? = null,
    val progress: ConversionProgress? = null,
    val result: ConversionResult? = null,
    val savedUri: Uri? = null,
    val isSaving: Boolean = false,
    val errorMessage: UiText? = null,
    val snackbarMessage: UiText? = null,
    val pendingConfirmation: DiscardConfirmation? = null,
    val showAboutDialog: Boolean = false,
    val showLicensesPage: Boolean = false,
    val gplLicenseText: String? = null,
    val apacheLicenseText: String? = null,
)
