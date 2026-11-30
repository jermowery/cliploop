// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.OutputEstimate
import dev.mowery.cliploop.conversion.util.OutputSizeEstimator
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipLoopApp(
    state: MainUiState,
    onPickFromPhotos: () -> Unit,
    onBrowseFiles: () -> Unit,
    onFormatChange: (OutputFormat) -> Unit,
    onSettingsChange: (ConversionSettings) -> Unit,
    onStartConversion: () -> Unit,
    onCancelConversion: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShareResult: (ConversionResult) -> Unit,
    onOpenResult: (ConversionResult) -> Unit,
    onEditAgain: () -> Unit,
    onClearVideo: () -> Unit,
    onDismissError: () -> Unit,
    onConsumeSnackbar: () -> Unit,
    onOpenAbout: () -> Unit,
    onDismissAbout: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLicenses: () -> Unit = {},
    onCloseLicenses: () -> Unit = {},
    onNavigateBack: () -> Unit = {},
    onConfirmDiscard: () -> Unit = {},
    onDismissDiscard: () -> Unit = {},
    showNotificationPermissionPrompt: Boolean = false,
    notificationPermissionDeclined: Boolean = false,
    onRequestNotificationPermission: () -> Unit = {},
) {
    if (state.showLicensesPage) {
        OpenSourceLicensesScreen(
            gplLicenseText = state.gplLicenseText,
            apacheLicenseText = state.apacheLicenseText,
            onBack = onCloseLicenses,
            modifier = modifier,
        )
        return
    }

    BackHandler(enabled = state.stage != ScreenStage.HOME) { onNavigateBack() }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnConsumeSnackbar by rememberUpdatedState(onConsumeSnackbar)

    LaunchedEffect(state.snackbarMessage, context) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg.asString(context))
            currentOnConsumeSnackbar()
        }
    }

    val editorEstimate =
        if (state.stage == ScreenStage.EDITOR && state.metadata != null && state.settings != null) {
            OutputSizeEstimator.estimate(state.metadata, state.settings)
        } else {
            null
        }

    Scaffold(
        modifier = modifier,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    if (state.stage != ScreenStage.HOME) {
                        val backDescription =
                            when (state.stage) {
                                ScreenStage.RESULT ->
                                    stringResource(R.string.cd_back_to_edit_settings)
                                ScreenStage.CONVERTING ->
                                    stringResource(R.string.cd_cancel_conversion_and_back)
                                ScreenStage.EDITOR -> stringResource(R.string.cd_back_to_home)
                                ScreenStage.LOADING_VIDEO ->
                                    stringResource(R.string.cd_cancel_loading_and_back)
                                ScreenStage.HOME -> ""
                            }
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("top_bar_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = backDescription,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenAbout,
                        modifier = Modifier.testTag("about_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = stringResource(R.string.cd_about_and_license),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            editorEstimate?.let { estimate -> EstimatedOutputBar(estimate = estimate) }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier.widthIn(max = 640.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.errorMessage?.let { error ->
                    ErrorBanner(message = error, onDismiss = onDismissError)
                }

                when (state.stage) {
                    ScreenStage.HOME ->
                        HomeSection(
                            onPickFromPhotos = onPickFromPhotos,
                            onBrowseFiles = onBrowseFiles,
                            onOpenLicenses = onOpenLicenses,
                        )

                    ScreenStage.LOADING_VIDEO -> LoadingSection()

                    ScreenStage.EDITOR -> {
                        val metadata = state.metadata
                        val settings = state.settings
                        if (metadata != null && settings != null) {
                            EditorSection(
                                metadata = metadata,
                                thumbnail = state.previewThumbnail,
                                settings = settings,
                                showPlaybackWarning =
                                    editorEstimate?.hasPlaybackPerformanceWarning == true,
                                onChangeVideo = onPickFromPhotos,
                                onBrowseFiles = onBrowseFiles,
                                onFormatChange = onFormatChange,
                                onSettingsChange = onSettingsChange,
                                onStartConversion = onStartConversion,
                            )
                        }
                    }

                    ScreenStage.CONVERTING ->
                        ConvertingSection(
                            progress =
                                state.progress
                                    ?: ConversionProgress(
                                        0,
                                        1,
                                        stringResource(R.string.progress_converting),
                                    ),
                            format = state.settings?.format ?: OutputFormat.GIF,
                            showNotificationPermissionPrompt = showNotificationPermissionPrompt,
                            notificationPermissionDeclined = notificationPermissionDeclined,
                            onRequestNotificationPermission = onRequestNotificationPermission,
                            onCancel = onCancelConversion,
                        )

                    ScreenStage.RESULT -> {
                        val result = state.result
                        if (result != null) {
                            ResultSection(
                                result = result,
                                isSaving = state.isSaving,
                                isSaved = state.savedUri != null,
                                onSaveToGallery = onSaveToGallery,
                                onShare = { onShareResult(result) },
                                onOpen = { onOpenResult(result) },
                                onEditAgain = onEditAgain,
                                onPickAnother = onClearVideo,
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.showAboutDialog) {
        AboutLicenseDialog(
            gplLicenseText = state.gplLicenseText,
            onOpenLicenses = onOpenLicenses,
            onDismiss = onDismissAbout,
        )
    }

    state.pendingConfirmation?.let { confirmation ->
        DiscardProgressDialog(
            confirmation = confirmation,
            format = state.result?.format ?: state.settings?.format ?: OutputFormat.GIF,
            onConfirm = onConfirmDiscard,
            onDismiss = onDismissDiscard,
        )
    }
}

@Composable
private fun EstimatedOutputBar(
    estimate: OutputEstimate,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val formattedSize = formatBytes(resources, estimate.estimatedBytes)
    val estimatedSizeText = stringResource(R.string.estimated_size_value, formattedSize)
    val framesLabel =
        pluralStringResource(R.plurals.frame_count, estimate.frameCount, estimate.frameCount)
    val spokenEstimate =
        stringResource(
            R.string.cd_estimated_output,
            formattedSize,
            estimate.width,
            estimate.height,
            framesLabel,
        )
    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier =
                    Modifier.widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("estimated_size_bar")
                        .semantics { contentDescription = spokenEstimate },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.estimated_output_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.estimated_output_details,
                                estimate.width,
                                estimate.height,
                                framesLabel,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = estimatedSizeText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("estimated_size_value"),
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: UiText,
    onDismiss: () -> Unit,
) {
    val resolvedMessage = message.asString()
    val spokenError = stringResource(R.string.cd_error_prefix, resolvedMessage)
    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
        modifier = Modifier.fillMaxWidth().testTag("error_banner"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = resolvedMessage,
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier.weight(1f).semantics {
                        liveRegion = LiveRegionMode.Assertive
                        contentDescription = spokenError
                    },
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_dismiss_error),
                )
            }
        }
    }
}

@Composable
private fun LoadingSection() {
    val inspectingCd = stringResource(R.string.cd_inspecting_video)
    Card(modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.semantics { contentDescription = inspectingCd }
            )
            Text(
                text = stringResource(R.string.loading_inspecting_video),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
