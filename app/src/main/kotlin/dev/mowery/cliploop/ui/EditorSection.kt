// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.GeometryUtils
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.model.WebmCodec
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TRIM_STEP_MS = 500L

@Composable
internal fun EditorSection(
    metadata: VideoMetadata,
    thumbnail: Bitmap?,
    settings: ConversionSettings,
    showPlaybackWarning: Boolean,
    onChangeVideo: () -> Unit,
    onBrowseFiles: () -> Unit,
    onFormatChange: (OutputFormat) -> Unit,
    onSettingsChange: (ConversionSettings) -> Unit,
    onStartConversion: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SourceVideoCard(
            metadata = metadata,
            thumbnail = thumbnail,
            onChangeVideo = onChangeVideo,
            onBrowseFiles = onBrowseFiles,
        )

        FormatSelectorSection(
            selectedFormat = settings.format,
            onFormatChange = onFormatChange,
        )

        TrimClipCard(
            durationMs = metadata.durationMs,
            settings = settings,
            onSettingsChange = onSettingsChange,
        )

        EncodingQualityCard(
            metadata = metadata,
            settings = settings,
            onSettingsChange = onSettingsChange,
        )

        FormatOptionsCard(
            hasAudio = metadata.hasAudio,
            settings = settings,
            onSettingsChange = onSettingsChange,
        )

        if (showPlaybackWarning) {
            PlaybackPerformanceWarningCard()
        }

        Button(
            onClick = onStartConversion,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("convert_button"),
        ) {
            Text(stringResource(R.string.action_convert_to_format, settings.format.displayName))
        }
    }
}

@Composable
private fun PlaybackPerformanceWarningCard() {
    val warningCd = stringResource(R.string.cd_high_quality_playback_warning)
    Card(
        modifier =
            Modifier.fillMaxWidth().testTag("playback_performance_warning").semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = warningCd
            },
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Default.WarningAmber, contentDescription = null)
            Text(
                text = stringResource(R.string.warning_high_quality_playback),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceVideoCard(
    metadata: VideoMetadata,
    thumbnail: Bitmap?,
    onChangeVideo: () -> Unit,
    onBrowseFiles: () -> Unit,
) {
    val resources = LocalResources.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier.size(72.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription =
                            stringResource(R.string.cd_preview_thumbnail, metadata.displayName),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Movie,
                        contentDescription = stringResource(R.string.cd_video_file_icon),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = metadata.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val durationShort = formatDuration(resources, metadata.durationMs)
                val spokenDuration = formatSpokenDuration(resources, metadata.durationMs)
                val sizeText = metadata.fileSizeBytes?.let { formatBytes(resources, it) }
                val spokenMeta =
                    if (sizeText != null) {
                        stringResource(
                            R.string.cd_video_metadata_with_size,
                            metadata.orientedWidth,
                            metadata.orientedHeight,
                            spokenDuration,
                            sizeText,
                        )
                    } else {
                        stringResource(
                            R.string.cd_video_metadata,
                            metadata.orientedWidth,
                            metadata.orientedHeight,
                            spokenDuration,
                        )
                    }
                val metaText =
                    if (sizeText != null) {
                        stringResource(
                            R.string.video_metadata_with_size,
                            metadata.orientedWidth,
                            metadata.orientedHeight,
                            durationShort,
                            sizeText,
                        )
                    } else {
                        stringResource(
                            R.string.video_metadata,
                            metadata.orientedWidth,
                            metadata.orientedHeight,
                            durationShort,
                        )
                    }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = spokenMeta },
                )
                val changePhotosCd = stringResource(R.string.cd_change_video_photos)
                val changeFilesCd = stringResource(R.string.cd_change_video_files)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onChangeVideo,
                        modifier = Modifier.semantics { contentDescription = changePhotosCd },
                    ) {
                        Text(stringResource(R.string.action_photos))
                    }
                    TextButton(
                        onClick = onBrowseFiles,
                        modifier = Modifier.semantics { contentDescription = changeFilesCd },
                    ) {
                        Text(stringResource(R.string.action_files))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormatSelectorSection(
    selectedFormat: OutputFormat,
    onFormatChange: (OutputFormat) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.section_output_format),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics { heading() },
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            OutputFormat.entries.forEachIndexed { index, format ->
                val formatCd = stringResource(R.string.cd_output_format, format.displayName)
                SegmentedButton(
                    selected = selectedFormat == format,
                    onClick = { onFormatChange(format) },
                    shape =
                        SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = OutputFormat.entries.size,
                        ),
                    modifier =
                        Modifier.testTag("format_${format.name}").semantics {
                            contentDescription = formatCd
                        },
                ) {
                    Text(format.displayName)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrimClipCard(
    durationMs: Long,
    settings: ConversionSettings,
    onSettingsChange: (ConversionSettings) -> Unit,
) {
    val resources = LocalResources.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val totalDuration = durationMs.toFloat().coerceAtLeast(100f)
            val clipDurationMs = (settings.endMs - settings.startMs).coerceAtLeast(0L)
            val spokenTrimState =
                stringResource(
                    R.string.cd_trim_range_state,
                    formatSpokenDuration(resources, settings.startMs),
                    formatSpokenDuration(resources, settings.endMs),
                    formatSpokenDuration(resources, clipDurationMs),
                )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.section_trim_clip),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text =
                        stringResource(
                            R.string.trim_range_display,
                            formatDuration(resources, settings.startMs),
                            formatDuration(resources, settings.endMs),
                            formatDuration(resources, clipDurationMs),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { contentDescription = spokenTrimState },
                )
            }
            val trimRangeCd = stringResource(R.string.cd_trim_range_slider)
            RangeSlider(
                value = settings.startMs.toFloat()..settings.endMs.toFloat(),
                onValueChange = { range ->
                    onSettingsChange(
                        settings.copy(
                            startMs = range.start.roundToLong(),
                            endMs = range.endInclusive.roundToLong(),
                        )
                    )
                },
                valueRange = 0f..totalDuration,
                modifier =
                    Modifier.testTag("trim_range_slider").semantics {
                        contentDescription = trimRangeCd
                        stateDescription = spokenTrimState
                    },
            )
            // Accessible discrete trim controls for Switch Access, Voice Access, and TalkBack
            // users.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TrimStepButton(
                    label = stringResource(R.string.action_trim_start_dec),
                    contentDescription = stringResource(R.string.cd_trim_start_dec),
                    testTag = "trim_start_dec",
                    enabled = settings.startMs > 0L,
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                startMs = (settings.startMs - TRIM_STEP_MS).coerceAtLeast(0L)
                            )
                        )
                    },
                )
                TrimStepButton(
                    label = stringResource(R.string.action_trim_start_inc),
                    contentDescription = stringResource(R.string.cd_trim_start_inc),
                    testTag = "trim_start_inc",
                    enabled = settings.startMs + 100L < settings.endMs,
                    onClick = {
                        val maxStart = (settings.endMs - 100L).coerceAtLeast(0L)
                        onSettingsChange(
                            settings.copy(
                                startMs = (settings.startMs + TRIM_STEP_MS).coerceAtMost(maxStart)
                            )
                        )
                    },
                )
                TrimStepButton(
                    label = stringResource(R.string.action_trim_end_dec),
                    contentDescription = stringResource(R.string.cd_trim_end_dec),
                    testTag = "trim_end_dec",
                    enabled = settings.endMs - 100L > settings.startMs,
                    onClick = {
                        val minEnd = (settings.startMs + 100L).coerceAtMost(durationMs)
                        onSettingsChange(
                            settings.copy(
                                endMs = (settings.endMs - TRIM_STEP_MS).coerceAtLeast(minEnd)
                            )
                        )
                    },
                )
                TrimStepButton(
                    label = stringResource(R.string.action_trim_end_inc),
                    contentDescription = stringResource(R.string.cd_trim_end_inc),
                    testTag = "trim_end_inc",
                    enabled = settings.endMs < durationMs,
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                endMs = (settings.endMs + TRIM_STEP_MS).coerceAtMost(durationMs)
                            )
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun TrimStepButton(
    label: String,
    contentDescription: String,
    testTag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier.heightIn(min = 48.dp).testTag(testTag).semantics {
                this.contentDescription = contentDescription
            },
    ) {
        Text(label)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EncodingQualityCard(
    metadata: VideoMetadata,
    settings: ConversionSettings,
    onSettingsChange: (ConversionSettings) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (outW, outH) =
                GeometryUtils.computeScaledDimensions(
                    sourceWidth = metadata.width,
                    sourceHeight = metadata.height,
                    rotationDegrees = metadata.rotationDegrees,
                    maxDimensionPx = settings.maxDimensionPx,
                    alignment = 2,
                )
            val outputResolutionCd = stringResource(R.string.cd_output_resolution, outW, outH)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.section_resolution),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.resolution_dimensions, outW, outH),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { contentDescription = outputResolutionCd },
                )
            }

            val presets: List<Pair<String, Int?>> =
                listOf(
                    stringResource(R.string.resolution_preset_original) to null,
                    stringResource(R.string.resolution_preset_px, 1080) to 1080,
                    stringResource(R.string.resolution_preset_px, 720) to 720,
                    stringResource(R.string.resolution_preset_px, 480) to 480,
                    stringResource(R.string.resolution_preset_px, 360) to 360,
                )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                presets.forEach { (label, dim) ->
                    val presetCd = stringResource(R.string.cd_resolution_preset, label)
                    FilterChip(
                        selected = settings.maxDimensionPx == dim,
                        onClick = { onSettingsChange(settings.copy(maxDimensionPx = dim)) },
                        label = { Text(label) },
                        modifier = Modifier.semantics { contentDescription = presetCd },
                    )
                }
            }

            val maxFps = if (settings.format == OutputFormat.WEBM) 60f else 30f
            val fpsSpoken = pluralStringResource(R.plurals.fps_spoken, settings.fps, settings.fps)
            val frameRateCd = stringResource(R.string.cd_frame_rate)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.section_frame_rate),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.fps_value, settings.fps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { contentDescription = fpsSpoken },
                )
            }
            Slider(
                value = settings.fps.toFloat(),
                onValueChange = { onSettingsChange(settings.copy(fps = it.roundToInt())) },
                valueRange = 1f..maxFps,
                steps = (maxFps.toInt() - 2).coerceAtLeast(0),
                modifier =
                    Modifier.testTag("fps_slider").semantics {
                        contentDescription = frameRateCd
                        stateDescription = fpsSpoken
                    },
            )

            if (
                settings.format != OutputFormat.GIF &&
                    !(settings.format == OutputFormat.WEBP && settings.losslessWebp)
            ) {
                val qualityCd = stringResource(R.string.section_quality)
                val qualityState = stringResource(R.string.cd_percent_value, settings.quality)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = qualityCd,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.percent_value, settings.quality),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = settings.quality.toFloat(),
                    onValueChange = { onSettingsChange(settings.copy(quality = it.roundToInt())) },
                    valueRange = 20f..100f,
                    steps = 15,
                    modifier =
                        Modifier.testTag("quality_slider").semantics {
                            contentDescription = qualityCd
                            stateDescription = qualityState
                        },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormatOptionsCard(
    hasAudio: Boolean,
    settings: ConversionSettings,
    onSettingsChange: (ConversionSettings) -> Unit,
) {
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
                    text =
                        stringResource(
                            R.string.section_format_options,
                            settings.format.displayName,
                        ),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
            }

            if (settings.format == OutputFormat.GIF || settings.format == OutputFormat.WEBP) {
                SwitchRow(
                    title = stringResource(R.string.option_loop_infinitely_title),
                    subtitle = stringResource(R.string.option_loop_infinitely_subtitle),
                    checked = settings.loopCount == 0,
                    onCheckedChange = { loopInfinitely ->
                        onSettingsChange(settings.copy(loopCount = if (loopInfinitely) 0 else 1))
                    },
                )
            }

            when (settings.format) {
                OutputFormat.GIF -> {
                    SwitchRow(
                        title = stringResource(R.string.option_dithering_title),
                        subtitle = stringResource(R.string.option_dithering_subtitle),
                        checked = settings.dither,
                        onCheckedChange = { onSettingsChange(settings.copy(dither = it)) },
                    )
                }

                OutputFormat.WEBP -> {
                    SwitchRow(
                        title = stringResource(R.string.option_lossless_webp_title),
                        subtitle = stringResource(R.string.option_lossless_webp_subtitle),
                        checked = settings.losslessWebp,
                        onCheckedChange = { onSettingsChange(settings.copy(losslessWebp = it)) },
                    )
                }

                OutputFormat.WEBM -> {
                    Text(
                        text = stringResource(R.string.option_video_codec),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WebmCodec.entries.forEach { codec ->
                            val codecDesc = stringResource(codec.descriptionResId())
                            val codecCd = stringResource(R.string.cd_webm_codec, codecDesc)
                            FilterChip(
                                selected = settings.webmCodec == codec,
                                onClick = { onSettingsChange(settings.copy(webmCodec = codec)) },
                                label = { Text(codec.name) },
                                modifier = Modifier.semantics { contentDescription = codecCd },
                            )
                        }
                    }
                    SwitchRow(
                        title = stringResource(R.string.option_include_audio_title),
                        subtitle =
                            stringResource(
                                if (hasAudio) {
                                    R.string.option_include_audio_subtitle
                                } else {
                                    R.string.option_no_audio_subtitle
                                }
                            ),
                        checked = settings.includeAudio && hasAudio,
                        enabled = hasAudio,
                        onCheckedChange = { onSettingsChange(settings.copy(includeAudio = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier =
            modifier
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

private fun WebmCodec.descriptionResId(): Int =
    when (this) {
        WebmCodec.VP8 -> R.string.webm_codec_vp8_description
        WebmCodec.VP9 -> R.string.webm_codec_vp9_description
    }
