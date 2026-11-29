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
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import dev.mowery.cliploop.BuildConfig
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.model.WebmCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val GITHUB_REPO_URL = "https://github.com/jermowery/cliploop"
internal const val PRIVACY_POLICY_URL = "https://mowery.dev/cliploop/privacy-policy.html"
private const val TRIM_STEP_MS = 500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipLoopApp(
    state: MainUiState,
    onPickFromPhotos: () -> Unit,
    onBrowseFiles: () -> Unit,
    onFormatSelected: (OutputFormat) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onFpsChanged: (Int) -> Unit,
    onMaxDimensionChanged: (Int?) -> Unit,
    onQualityChanged: (Int) -> Unit,
    onLoopChanged: (Boolean) -> Unit,
    onDitherChanged: (Boolean) -> Unit,
    onLosslessWebpChanged: (Boolean) -> Unit,
    onWebmCodecChanged: (WebmCodec) -> Unit,
    onIncludeAudioChanged: (Boolean) -> Unit,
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

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onConsumeSnackbar()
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
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.errorMessage?.let { error ->
                    ErrorBanner(message = error, onDismiss = onDismissError)
                }

                when (state.stage) {
                    ScreenStage.HOME -> HomeSection(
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
                                onFormatSelected = onFormatSelected,
                                onTrimRangeChanged = onTrimRangeChanged,
                                onFpsChanged = onFpsChanged,
                                onMaxDimensionChanged = onMaxDimensionChanged,
                                onQualityChanged = onQualityChanged,
                                onLoopChanged = onLoopChanged,
                                onDitherChanged = onDitherChanged,
                                onLosslessWebpChanged = onLosslessWebpChanged,
                                onWebmCodecChanged = onWebmCodecChanged,
                                onIncludeAudioChanged = onIncludeAudioChanged,
                                onStartConversion = onStartConversion,
                            )
                        }
                    }

                    ScreenStage.CONVERTING -> ConvertingSection(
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
}

@Composable
private fun ErrorBanner(
    message: String,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("error_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .semantics {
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
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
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
                text = "Turn any video clip into an Animated GIF, Animated WebP, or WebM right on your device — no ads, no tracking, and zero internet access.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onPickFromPhotos,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("pick_video_button"),
            ) {
                Icon(imageVector = Icons.Default.VideoLibrary, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Pick from Photos & Videos")
            }

            OutlinedButton(
                onClick = onBrowseFiles,
                modifier = Modifier
                    .fillMaxWidth()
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
        colors = CardDefaults.cardColors(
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
                text = "Share Menu ready: tap Share on any video in Gallery, Photos, or Files and choose ClipLoop.",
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
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("home_licenses_button"),
        ) {
            Text("Open Source Licenses (GPLv3)")
        }
    }
}

@Composable
private fun LoadingSection() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.semantics {
                    contentDescription = "Inspecting selected video"
                },
            )
            Text(
                text = "Inspecting video...",
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorSection(
    metadata: VideoMetadata,
    thumbnail: android.graphics.Bitmap?,
    settings: ConversionSettings,
    onChangeVideo: () -> Unit,
    onBrowseFiles: () -> Unit,
    onFormatSelected: (OutputFormat) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onFpsChanged: (Int) -> Unit,
    onMaxDimensionChanged: (Int?) -> Unit,
    onQualityChanged: (Int) -> Unit,
    onLoopChanged: (Boolean) -> Unit,
    onDitherChanged: (Boolean) -> Unit,
    onLosslessWebpChanged: (Boolean) -> Unit,
    onWebmCodecChanged: (WebmCodec) -> Unit,
    onIncludeAudioChanged: (Boolean) -> Unit,
    onStartConversion: () -> Unit,
) {
    // Source Video Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = "Preview thumbnail of ${metadata.displayName}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Movie,
                        contentDescription = "Video file icon",
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = metadata.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val spokenMeta = "${metadata.orientedWidth} by ${metadata.orientedHeight} pixels, " +
                    "duration ${formatSpokenDuration(metadata.durationMs)}" +
                    (metadata.fileSizeBytes?.let { ", size ${formatBytes(it)}" } ?: "")
                Text(
                    text = "${metadata.orientedWidth}×${metadata.orientedHeight} · ${formatDuration(metadata.durationMs)}" +
                        (metadata.fileSizeBytes?.let { " · ${formatBytes(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = spokenMeta },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onChangeVideo,
                        modifier = Modifier.semantics {
                            contentDescription = "Change video from Photos"
                        },
                    ) { Text("Photos") }
                    TextButton(
                        onClick = onBrowseFiles,
                        modifier = Modifier.semantics {
                            contentDescription = "Change video from Files"
                        },
                    ) { Text("Files") }
                }
            }
        }
    }

    // Output Format Selector
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Output Format",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics { heading() },
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            OutputFormat.entries.forEachIndexed { index, format ->
                SegmentedButton(
                    selected = settings.format == format,
                    onClick = { onFormatSelected(format) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = OutputFormat.entries.size,
                    ),
                    modifier = Modifier
                        .testTag("format_${format.name}")
                        .semantics {
                            contentDescription = "Output format ${format.displayName}"
                        },
                ) {
                    Text(format.displayName)
                }
            }
        }
    }

    // Trim Range
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val totalDuration = metadata.durationMs.toFloat().coerceAtLeast(100f)
            val clipDurationMs = (settings.endMs - settings.startMs).coerceAtLeast(0L)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Trim Clip",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${formatDuration(settings.startMs)} – ${formatDuration(settings.endMs)} " +
                        "(${formatDuration(clipDurationMs)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics {
                        contentDescription = "From ${formatSpokenDuration(settings.startMs)} to " +
                            "${formatSpokenDuration(settings.endMs)}, clip length ${formatSpokenDuration(clipDurationMs)}"
                    },
                )
            }
            RangeSlider(
                value = settings.startMs.toFloat()..settings.endMs.toFloat(),
                onValueChange = { range ->
                    onTrimRangeChanged(range.start.roundToLong(), range.endInclusive.roundToLong())
                },
                valueRange = 0f..totalDuration,
                modifier = Modifier
                    .testTag("trim_range_slider")
                    .semantics {
                        contentDescription = "Trim clip range"
                        stateDescription = "From ${formatSpokenDuration(settings.startMs)} to " +
                            "${formatSpokenDuration(settings.endMs)}, clip length ${formatSpokenDuration(clipDurationMs)}"
                    },
            )
            // Accessible discrete trim controls for Switch Access, Voice Access, and TalkBack users.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onTrimRangeChanged((settings.startMs - TRIM_STEP_MS).coerceAtLeast(0L), settings.endMs)
                    },
                    enabled = settings.startMs > 0L,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("trim_start_dec")
                        .semantics { contentDescription = "Decrease start time by 0.5 seconds" },
                ) {
                    Text("Start -0.5s")
                }
                OutlinedButton(
                    onClick = {
                        val maxStart = (settings.endMs - 100L).coerceAtLeast(0L)
                        onTrimRangeChanged((settings.startMs + TRIM_STEP_MS).coerceAtMost(maxStart), settings.endMs)
                    },
                    enabled = settings.startMs + 100L < settings.endMs,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("trim_start_inc")
                        .semantics { contentDescription = "Increase start time by 0.5 seconds" },
                ) {
                    Text("Start +0.5s")
                }
                OutlinedButton(
                    onClick = {
                        val minEnd = (settings.startMs + 100L).coerceAtMost(metadata.durationMs)
                        onTrimRangeChanged(settings.startMs, (settings.endMs - TRIM_STEP_MS).coerceAtLeast(minEnd))
                    },
                    enabled = settings.endMs - 100L > settings.startMs,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("trim_end_dec")
                        .semantics { contentDescription = "Decrease end time by 0.5 seconds" },
                ) {
                    Text("End -0.5s")
                }
                OutlinedButton(
                    onClick = {
                        onTrimRangeChanged(settings.startMs, (settings.endMs + TRIM_STEP_MS).coerceAtMost(metadata.durationMs))
                    },
                    enabled = settings.endMs < metadata.durationMs,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("trim_end_inc")
                        .semantics { contentDescription = "Increase end time by 0.5 seconds" },
                ) {
                    Text("End +0.5s")
                }
            }
        }
    }

    // Resolution, FPS & Quality
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (outW, outH) = GeometryUtils.computeScaledDimensions(
                sourceWidth = metadata.width,
                sourceHeight = metadata.height,
                rotationDegrees = metadata.rotationDegrees,
                maxDimensionPx = settings.maxDimensionPx,
                alignment = 2,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Resolution",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${outW}×${outH}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics {
                        contentDescription = "Output resolution $outW by $outH pixels"
                    },
                )
            }

            val presets: List<Pair<String, Int?>> = listOf(
                "Original" to null,
                "1080p" to 1080,
                "720p" to 720,
                "480p" to 480,
                "360p" to 360,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                presets.forEach { (label, dim) ->
                    FilterChip(
                        selected = settings.maxDimensionPx == dim,
                        onClick = { onMaxDimensionChanged(dim) },
                        label = { Text(label) },
                        modifier = Modifier.semantics {
                            contentDescription = "Resolution preset $label"
                        },
                    )
                }
            }

            val maxFps = if (settings.format == OutputFormat.WEBM) 60f else 30f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Frame Rate",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${settings.fps} fps",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics {
                        contentDescription = "${settings.fps} frames per second"
                    },
                )
            }
            Slider(
                value = settings.fps.toFloat(),
                onValueChange = { onFpsChanged(it.roundToInt()) },
                valueRange = 1f..maxFps,
                steps = (maxFps.toInt() - 2).coerceAtLeast(0),
                modifier = Modifier
                    .testTag("fps_slider")
                    .semantics {
                        contentDescription = "Frame rate"
                        stateDescription = "${settings.fps} frames per second"
                    },
            )

            if (settings.format != OutputFormat.GIF && !(settings.format == OutputFormat.WEBP && settings.losslessWebp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Quality",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "${settings.quality}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = settings.quality.toFloat(),
                    onValueChange = { onQualityChanged(it.roundToInt()) },
                    valueRange = 20f..100f,
                    steps = 15,
                    modifier = Modifier
                        .testTag("quality_slider")
                        .semantics {
                            contentDescription = "Quality"
                            stateDescription = "${settings.quality} percent"
                        },
                )
            }
        }
    }

    // Format-specific options
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "${settings.format.displayName} Options",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
            }

            if (settings.format == OutputFormat.GIF || settings.format == OutputFormat.WEBP) {
                SwitchRow(
                    title = "Loop infinitely",
                    subtitle = "Play continuously instead of stopping after 1 loop",
                    checked = settings.loopCount == 0,
                    onCheckedChange = onLoopChanged,
                )
            }

            when (settings.format) {
                OutputFormat.GIF -> {
                    SwitchRow(
                        title = "Floyd-Steinberg dithering",
                        subtitle = "Reduces color banding on smooth gradients",
                        checked = settings.dither,
                        onCheckedChange = onDitherChanged,
                    )
                }

                OutputFormat.WEBP -> {
                    SwitchRow(
                        title = "Lossless WebP",
                        subtitle = "Exact pixel quality with larger file sizes",
                        checked = settings.losslessWebp,
                        onCheckedChange = onLosslessWebpChanged,
                    )
                }

                OutputFormat.WEBM -> {
                    Text("Video Codec", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WebmCodec.entries.forEach { codec ->
                            FilterChip(
                                selected = settings.webmCodec == codec,
                                onClick = { onWebmCodecChanged(codec) },
                                label = { Text(codec.name) },
                                modifier = Modifier.semantics {
                                    contentDescription = "WebM codec ${codec.displayName}"
                                },
                            )
                        }
                    }
                    SwitchRow(
                        title = "Include audio",
                        subtitle = if (metadata.hasAudio) {
                            "Keep audio track in WebM when supported"
                        } else {
                            "Source video has no audio track"
                        },
                        checked = settings.includeAudio && metadata.hasAudio,
                        enabled = metadata.hasAudio,
                        onCheckedChange = onIncludeAudioChanged,
                    )
                }
            }
        }
    }

    Button(
        onClick = onStartConversion,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("convert_button"),
    ) {
        Text("Convert to ${settings.format.displayName}")
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.clearAndSetSemantics {},
        )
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Converting to ${format.displayName}",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            val pct = (progress.fraction * 100).roundToInt()
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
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
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_button"),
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "${result.format.displayName} Ready",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )

            if (result.format == OutputFormat.GIF || result.format == OutputFormat.WEBP) {
                AnimatedImagePreview(
                    file = result.file,
                    format = result.format,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 320.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            } else {
                OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Preview WebM in Video Player")
                }
            }

            val spokenStats = "${result.width} by ${result.height} pixels, ${result.frameCount} frames, " +
                "duration ${formatSpokenDuration(result.durationMs)}, file size ${formatBytes(result.fileSizeBytes)}"
            Text(
                text = "${result.width}×${result.height} · ${result.frameCount} frames · " +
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("save_button"),
                ) {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.Check else Icons.Default.SaveAlt,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            isSaving -> "Saving..."
                            isSaved -> "Saved"
                            else -> "Save"
                        },
                        maxLines = 2,
                    )
                }

                Button(
                    onClick = onShare,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("share_button"),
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("Edit Settings", maxLines = 2)
                }
                OutlinedButton(
                    onClick = onPickAnother,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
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
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "100% offline video converter for Animated GIF, Animated WebP, and WebM. " +
                        "Zero ads, zero analytics, zero telemetry, and zero network permissions.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
                Text(
                    text = "License: GNU GPL v3.0 or later (GPL-3.0-or-later)",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Includes Kotlin, Coroutines, Serialization, AndroidX, and Jetpack Compose (Apache License 2.0).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { openExternalUrl(context, GITHUB_REPO_URL) },
                    ) {
                        Text("Source Code")
                    }
                    TextButton(
                        onClick = { openExternalUrl(context, PRIVACY_POLICY_URL) },
                    ) {
                        Text("Privacy Policy")
                    }
                }

                OutlinedButton(
                    onClick = onOpenLicenses,
                    modifier = Modifier
                        .fillMaxWidth()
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

private fun formatDuration(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
}

private fun formatSpokenDuration(ms: Long): String {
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

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

internal fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
