// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import dev.mowery.cliploop.BuildConfig
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.OutputEstimate
import dev.mowery.cliploop.conversion.util.OutputSizeEstimator
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val GITHUB_REPO_URL = "https://github.com/jermowery/cliploop"
internal const val PRIVACY_POLICY_URL = "https://mowery.dev/cliploop/privacy-policy.html"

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
            if (
                state.stage == ScreenStage.EDITOR &&
                    state.metadata != null &&
                    state.settings != null
            ) {
                val estimate = OutputSizeEstimator.estimate(state.metadata, state.settings)
                EstimatedOutputBar(estimate = estimate)
            }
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
private fun HomeSection(
    onPickFromPhotos: () -> Unit,
    onBrowseFiles: () -> Unit,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.AllInclusive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.home_headline),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )

                Text(
                    text = stringResource(R.string.home_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onPickFromPhotos,
                    modifier =
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pick_video_button"),
                ) {
                    Icon(imageVector = Icons.Default.VideoLibrary, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_pick_from_photos))
                }

                OutlinedButton(
                    onClick = onBrowseFiles,
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("browse_files_button"),
                ) {
                    Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_browse_files))
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(imageVector = Icons.Default.Share, contentDescription = null)
                Text(
                    text = stringResource(R.string.home_share_tip),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(
                onClick = onOpenLicenses,
                modifier = Modifier.heightIn(min = 48.dp).testTag("home_licenses_button"),
            ) {
                Text(stringResource(R.string.home_open_source_licenses))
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

@Composable
private fun ConvertingSection(
    progress: ConversionProgress,
    format: OutputFormat,
    showNotificationPermissionPrompt: Boolean,
    notificationPermissionDeclined: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.converting_to_format, format.displayName),
                style = MaterialTheme.typography.titleLarge,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            val pct = (progress.fraction * 100).roundToInt()
            val progressCd = stringResource(R.string.cd_conversion_progress)
            val progressState = stringResource(R.string.cd_percent_value, pct)
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier =
                    Modifier.fillMaxWidth().semantics {
                        contentDescription = progressCd
                        stateDescription = progressState
                    },
            )
            val statusText =
                progress.statusText.ifBlank {
                    stringResource(R.string.progress_preparing_frames)
                }
            Text(
                text = stringResource(R.string.converting_progress_status, pct, statusText),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("cancel_button"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
            if (showNotificationPermissionPrompt) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("notification_permission_card"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text =
                                stringResource(
                                    if (notificationPermissionDeclined) {
                                        R.string.notification_permission_declined_note
                                    } else {
                                        R.string.notification_permission_optional_body
                                    }
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!notificationPermissionDeclined) {
                            OutlinedButton(
                                onClick = onRequestNotificationPermission,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("request_notification_permission_button"),
                            ) {
                                Text(stringResource(R.string.action_show_progress_notification))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultSection(
    result: ConversionResult,
    isSaving: Boolean,
    isSaved: Boolean,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onEditAgain: () -> Unit,
    onPickAnother: () -> Unit,
) {
    val resources = LocalResources.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.result_ready_title, result.format.displayName),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )

            if (result.format == OutputFormat.GIF || result.format == OutputFormat.WEBP) {
                AnimatedImagePreview(
                    file = result.file,
                    format = result.format,
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 180.dp, max = 320.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            } else {
                OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_preview_webm))
                }
            }

            val framesLabel =
                pluralStringResource(R.plurals.frame_count, result.frameCount, result.frameCount)
            val sizeText = formatBytes(resources, result.fileSizeBytes)
            val spokenStats =
                stringResource(
                    R.string.cd_result_stats,
                    result.width,
                    result.height,
                    framesLabel,
                    formatSpokenDuration(resources, result.durationMs),
                    sizeText,
                )
            Text(
                text =
                    stringResource(
                        R.string.result_stats_summary,
                        result.width,
                        result.height,
                        framesLabel,
                        formatDuration(resources, result.durationMs),
                        sizeText,
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = spokenStats },
            )

            result.audioOmittedNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onSaveToGallery,
                    enabled = !isSaving && !isSaved,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_button"),
                ) {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.Check else Icons.Default.SaveAlt,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text =
                            stringResource(
                                when {
                                    isSaving -> R.string.action_saving
                                    isSaved -> R.string.action_saved
                                    else -> R.string.action_save
                                }
                            ),
                        maxLines = 2,
                    )
                }

                Button(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_button"),
                ) {
                    Icon(imageVector = Icons.Default.Share, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_share), maxLines = 2)
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onEditAgain,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_edit_settings), maxLines = 2)
                }
                OutlinedButton(
                    onClick = onPickAnother,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_new_video), maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun AnimatedImagePreview(
    file: File,
    format: OutputFormat,
    modifier: Modifier = Modifier,
) {
    var decodedDrawable by remember(file) { mutableStateOf<Drawable?>(null) }
    var decodeFailed by remember(file) { mutableStateOf(false) }

    LaunchedEffect(file) {
        decodedDrawable = null
        decodeFailed = false
        val loaded = runCatching {
            withContext(Dispatchers.IO) {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeDrawable(source)
            }
        }
        if (loaded.isSuccess) {
            decodedDrawable = loaded.getOrNull()
        } else {
            decodeFailed = true
        }
    }

    DisposableEffect(decodedDrawable) {
        onDispose {
            (decodedDrawable as? AnimatedImageDrawable)?.stop()
        }
    }

    if (decodeFailed) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }

    val spokenDescription = stringResource(R.string.cd_preview_converted, format.displayName)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = spokenDescription
            }
        },
        update = { imageView ->
            imageView.contentDescription = spokenDescription
            val drawable = decodedDrawable
            if (imageView.drawable !== drawable) {
                (imageView.drawable as? AnimatedImageDrawable)?.stop()
                imageView.setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.start()
            }
        },
        onRelease = { imageView ->
            (imageView.drawable as? AnimatedImageDrawable)?.stop()
            imageView.setImageDrawable(null)
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutLicenseDialog(
    gplLicenseText: String?,
    onOpenLicenses: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var showFullGpl by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    R.string.app_name_version,
                    stringResource(R.string.app_name),
                    BuildConfig.VERSION_NAME,
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.about_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.about_license_heading),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.about_third_party_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { openExternalUrl(context, GITHUB_REPO_URL) }) {
                        Text(stringResource(R.string.action_source_code))
                    }
                    TextButton(onClick = { openExternalUrl(context, PRIVACY_POLICY_URL) }) {
                        Text(stringResource(R.string.action_privacy_policy))
                    }
                }

                OutlinedButton(
                    onClick = onOpenLicenses,
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("open_licenses_button"),
                ) {
                    Text(stringResource(R.string.action_open_source_licenses))
                }

                TextButton(
                    onClick = { showFullGpl = !showFullGpl },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(
                            if (showFullGpl) {
                                R.string.action_hide_full_gpl
                            } else {
                                R.string.action_view_full_gpl
                            }
                        )
                    )
                }

                if (showFullGpl) {
                    Text(
                        text =
                            when {
                                gplLicenseText == null ->
                                    stringResource(R.string.loading_gpl_license)
                                gplLicenseText.isBlank() ->
                                    stringResource(R.string.license_gpl_fallback)
                                else -> gplLicenseText
                            },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun DiscardProgressDialog(
    confirmation: DiscardConfirmation,
    format: OutputFormat,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dialogCopy =
        when (confirmation) {
            DiscardConfirmation.CANCEL_CONVERSION ->
                DiscardDialogCopy(
                    title = stringResource(R.string.discard_cancel_conversion_title),
                    body =
                        stringResource(
                            R.string.discard_cancel_conversion_body,
                            format.displayName,
                        ),
                    confirmLabel = stringResource(R.string.discard_cancel_conversion_confirm),
                    dismissLabel = stringResource(R.string.discard_cancel_conversion_dismiss),
                )
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR ->
                DiscardDialogCopy(
                    title =
                        stringResource(R.string.discard_unsaved_result_title, format.displayName),
                    body =
                        stringResource(
                            R.string.discard_unsaved_to_editor_body,
                            format.displayName,
                        ),
                    confirmLabel = stringResource(R.string.action_discard),
                    dismissLabel = stringResource(R.string.action_stay),
                )
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME ->
                DiscardDialogCopy(
                    title =
                        stringResource(R.string.discard_unsaved_result_title, format.displayName),
                    body =
                        stringResource(R.string.discard_unsaved_to_home_body, format.displayName),
                    confirmLabel = stringResource(R.string.action_discard),
                    dismissLabel = stringResource(R.string.action_stay),
                )
            DiscardConfirmation.LEAVE_EDITOR ->
                DiscardDialogCopy(
                    title = stringResource(R.string.discard_leave_editor_title),
                    body = stringResource(R.string.discard_leave_editor_body),
                    confirmLabel = stringResource(R.string.action_leave),
                    dismissLabel = stringResource(R.string.action_keep_editing),
                )
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("discard_confirmation_dialog"),
        icon = { Icon(imageVector = Icons.Default.WarningAmber, contentDescription = null) },
        title = { Text(dialogCopy.title) },
        text = { Text(dialogCopy.body) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_discard_button"),
            ) {
                Text(text = dialogCopy.confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("dismiss_discard_button"),
            ) {
                Text(dialogCopy.dismissLabel)
            }
        },
    )
}

private data class DiscardDialogCopy(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val dismissLabel: String,
)

internal fun formatDuration(
    resources: Resources,
    ms: Long,
): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return resources.getString(R.string.duration_short, minutes, seconds, tenths)
}

internal fun formatSpokenDuration(
    resources: Resources,
    ms: Long,
): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    val secondsText = resources.getString(R.string.duration_spoken_seconds, seconds, tenths)
    return if (minutes > 0L) {
        val minutesText =
            resources.getQuantityString(
                R.plurals.duration_spoken_minutes,
                minutes.toInt(),
                minutes.toInt(),
            )
        resources.getString(
            R.string.duration_spoken_minutes_and_seconds,
            minutesText,
            secondsText,
        )
    } else {
        secondsText
    }
}

internal fun formatBytes(
    resources: Resources,
    bytes: Long,
): String {
    return when {
        bytes < 1024L -> resources.getString(R.string.size_bytes, bytes)
        bytes < 1024L * 1024L -> resources.getString(R.string.size_kilobytes, bytes / 1024.0)
        else -> resources.getString(R.string.size_megabytes, bytes / (1024.0 * 1024.0))
    }
}

internal fun openExternalUrl(
    context: Context,
    url: String,
) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
