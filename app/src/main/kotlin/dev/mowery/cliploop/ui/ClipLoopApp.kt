// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
import androidx.compose.ui.platform.testTag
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
import dev.mowery.cliploop.conversion.util.OutputEstimate
import dev.mowery.cliploop.conversion.util.OutputSizeEstimator
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import java.io.File
import java.util.Locale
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

    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnConsumeSnackbar by rememberUpdatedState(onConsumeSnackbar)

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            currentOnConsumeSnackbar()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "ClipLoop",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    if (state.stage != ScreenStage.HOME) {
                        val backDescription =
                            when (state.stage) {
                                ScreenStage.RESULT -> "Back to edit settings"
                                ScreenStage.CONVERTING -> "Cancel conversion and go back"
                                ScreenStage.EDITOR -> "Back to home"
                                ScreenStage.LOADING_VIDEO -> "Cancel loading and go back"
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
                            contentDescription = "About and License",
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
                            progress = state.progress ?: ConversionProgress(0, 1, "Converting..."),
                            format = state.settings?.format ?: OutputFormat.GIF,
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
    val estimatedSizeText = "~${formatBytes(estimate.estimatedBytes)}"
    val spokenEstimate =
        "Estimated output size about ${formatBytes(estimate.estimatedBytes)}, " +
            "${estimate.width} by ${estimate.height} pixels, ${estimate.frameCount} frames, " +
            "approximate"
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
                        text = "Estimated output",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text =
                            "${estimate.width}×${estimate.height} · " +
                                "${estimate.frameCount} frames · Approx.",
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
    message: String,
    onDismiss: () -> Unit,
) {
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
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier.weight(1f).semantics {
                        liveRegion = LiveRegionMode.Assertive
                        contentDescription = "Error: $message"
                    },
            )
            IconButton(onClick = onDismiss) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Dismiss error")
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
                    text = "Convert Videos Offline",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )

                Text(
                    text =
                        "Turn any video clip into an Animated GIF, Animated WebP, or WebM right on your device — no ads, no tracking, and zero internet access.",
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
                    Text("Pick from Photos & Videos")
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
                    Text("Browse Files")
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
                    text =
                        "Share Menu ready: tap Share on any video in Gallery, Photos, or Files and choose ClipLoop.",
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
                Text("Open Source Licenses (GPLv3)")
            }
        }
    }
}

@Composable
private fun LoadingSection() {
    Card(modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(
                modifier =
                    Modifier.semantics {
                        contentDescription = "Inspecting selected video"
                    }
            )
            Text(
                text = "Inspecting video...",
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@Composable
private fun ConvertingSection(
    progress: ConversionProgress,
    format: OutputFormat,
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
                text = "Converting to ${format.displayName}",
                style = MaterialTheme.typography.titleLarge,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            val pct = (progress.fraction * 100).roundToInt()
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier =
                    Modifier.fillMaxWidth().semantics {
                        contentDescription = "Conversion progress"
                        stateDescription = "$pct percent"
                    },
            )
            Text(
                text = "$pct% · ${progress.statusText}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("cancel_button"),
            ) {
                Text("Cancel")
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
                text = "${result.format.displayName} Ready",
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
                    Text("Preview WebM in Video Player")
                }
            }

            val spokenStats =
                "${result.width} by ${result.height} pixels, ${result.frameCount} frames, " +
                    "duration ${formatSpokenDuration(result.durationMs)}, " +
                    "file size ${formatBytes(result.fileSizeBytes)}"
            Text(
                text =
                    "${result.width}×${result.height} · ${result.frameCount} frames · " +
                        "${formatDuration(result.durationMs)} · ${formatBytes(result.fileSizeBytes)}",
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
                            when {
                                isSaving -> "Saving..."
                                isSaved -> "Saved"
                                else -> "Save"
                            },
                        maxLines = 2,
                    )
                }

                Button(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_button"),
                ) {
                    Icon(imageVector = Icons.Default.Share, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share", maxLines = 2)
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
                    Text("Edit Settings", maxLines = 2)
                }
                OutlinedButton(
                    onClick = onPickAnother,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("New Video", maxLines = 2)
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

    val spokenDescription = "Preview of converted ${format.displayName}"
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
            Text("ClipLoop ${BuildConfig.VERSION_NAME}")
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text =
                        "100% offline video converter for Animated GIF, Animated WebP, and WebM. " +
                            "Zero ads, zero analytics, zero telemetry, and zero network permissions.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
                Text(
                    text = "License: GNU GPL v3.0 or later (GPL-3.0-or-later)",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text =
                        "Includes Kotlin, Coroutines, Serialization, AndroidX, and Jetpack Compose (Apache License 2.0).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { openExternalUrl(context, GITHUB_REPO_URL) }) {
                        Text("Source Code")
                    }
                    TextButton(onClick = { openExternalUrl(context, PRIVACY_POLICY_URL) }) {
                        Text("Privacy Policy")
                    }
                }

                OutlinedButton(
                    onClick = onOpenLicenses,
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("open_licenses_button"),
                ) {
                    Text("Open Source Licenses")
                }

                TextButton(
                    onClick = { showFullGpl = !showFullGpl },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (showFullGpl) "Hide Full GPLv3 Text" else "View Full GPLv3 Text")
                }

                if (showFullGpl) {
                    Text(
                        text = gplLicenseText ?: "Loading GNU General Public License v3.0...",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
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
                    title = "Cancel conversion?",
                    body =
                        "Your ${format.displayName} conversion is still in progress. " +
                            "Stopping now will discard the unfinished output.",
                    confirmLabel = "Stop Conversion",
                    dismissLabel = "Keep Converting",
                )
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR ->
                DiscardDialogCopy(
                    title = "Discard unsaved ${format.displayName}?",
                    body =
                        "You haven't saved this ${format.displayName} to your gallery yet. " +
                            "Going back to edit settings will discard it.",
                    confirmLabel = "Discard",
                    dismissLabel = "Stay",
                )
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME ->
                DiscardDialogCopy(
                    title = "Discard unsaved ${format.displayName}?",
                    body =
                        "You haven't saved this ${format.displayName} to your gallery yet. " +
                            "Choosing a new video will discard it.",
                    confirmLabel = "Discard",
                    dismissLabel = "Stay",
                )
            DiscardConfirmation.LEAVE_EDITOR ->
                DiscardDialogCopy(
                    title = "Leave editor?",
                    body =
                        "Your selected video and trim or encoding changes will be lost if you go back.",
                    confirmLabel = "Leave",
                    dismissLabel = "Keep Editing",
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

internal fun formatDuration(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
}

internal fun formatSpokenDuration(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return if (minutes > 0L) {
        String.format(Locale.US, "%d minutes %d.%d seconds", minutes, seconds, tenths)
    } else {
        String.format(Locale.US, "%d.%d seconds", seconds, tenths)
    }
}

internal fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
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
