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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

        Button(
            onClick = onStartConversion,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("convert_button"),
        ) {
            Text("Convert to ${settings.format.displayName}")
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
                val spokenMeta =
                    "${metadata.orientedWidth} by ${metadata.orientedHeight} pixels, " +
                        "duration ${formatSpokenDuration(metadata.durationMs)}" +
                        (metadata.fileSizeBytes?.let { ", size ${formatBytes(it)}" } ?: "")
                Text(
                    text =
                        "${metadata.orientedWidth}×${metadata.orientedHeight} · " +
                            formatDuration(metadata.durationMs) +
                            (metadata.fileSizeBytes?.let { " · ${formatBytes(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = spokenMeta },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onChangeVideo,
                        modifier =
                            Modifier.semantics {
                                contentDescription = "Change video from Photos"
                            },
                    ) {
                        Text("Photos")
                    }
                    TextButton(
                        onClick = onBrowseFiles,
                        modifier =
                            Modifier.semantics {
                                contentDescription = "Change video from Files"
                            },
                    ) {
                        Text("Files")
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
            text = "Output Format",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics { heading() },
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            OutputFormat.entries.forEachIndexed { index, format ->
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
                            contentDescription = "Output format ${format.displayName}"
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val totalDuration = durationMs.toFloat().coerceAtLeast(100f)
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
                    text =
                        "${formatDuration(settings.startMs)} – ${formatDuration(settings.endMs)} " +
                            "(${formatDuration(clipDurationMs)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier =
                        Modifier.semantics {
                            contentDescription =
                                "From ${formatSpokenDuration(settings.startMs)} to " +
                                    "${formatSpokenDuration(settings.endMs)}, " +
                                    "clip length ${formatSpokenDuration(clipDurationMs)}"
                        },
                )
            }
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
                        contentDescription = "Trim clip range"
                        stateDescription =
                            "From ${formatSpokenDuration(settings.startMs)} to " +
                                "${formatSpokenDuration(settings.endMs)}, " +
                                "clip length ${formatSpokenDuration(clipDurationMs)}"
                    },
            )
            // Accessible discrete trim controls for Switch Access, Voice Access, and TalkBack
            // users.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                startMs = (settings.startMs - TRIM_STEP_MS).coerceAtLeast(0L)
                            )
                        )
                    },
                    enabled = settings.startMs > 0L,
                    modifier =
                        Modifier.heightIn(min = 48.dp).testTag("trim_start_dec").semantics {
                            contentDescription = "Decrease start time by 0.5 seconds"
                        },
                ) {
                    Text("Start -0.5s")
                }
                OutlinedButton(
                    onClick = {
                        val maxStart = (settings.endMs - 100L).coerceAtLeast(0L)
                        onSettingsChange(
                            settings.copy(
                                startMs = (settings.startMs + TRIM_STEP_MS).coerceAtMost(maxStart)
                            )
                        )
                    },
                    enabled = settings.startMs + 100L < settings.endMs,
                    modifier =
                        Modifier.heightIn(min = 48.dp).testTag("trim_start_inc").semantics {
                            contentDescription = "Increase start time by 0.5 seconds"
                        },
                ) {
                    Text("Start +0.5s")
                }
                OutlinedButton(
                    onClick = {
                        val minEnd = (settings.startMs + 100L).coerceAtMost(durationMs)
                        onSettingsChange(
                            settings.copy(
                                endMs = (settings.endMs - TRIM_STEP_MS).coerceAtLeast(minEnd)
                            )
                        )
                    },
                    enabled = settings.endMs - 100L > settings.startMs,
                    modifier =
                        Modifier.heightIn(min = 48.dp).testTag("trim_end_dec").semantics {
                            contentDescription = "Decrease end time by 0.5 seconds"
                        },
                ) {
                    Text("End -0.5s")
                }
                OutlinedButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                endMs = (settings.endMs + TRIM_STEP_MS).coerceAtMost(durationMs)
                            )
                        )
                    },
                    enabled = settings.endMs < durationMs,
                    modifier =
                        Modifier.heightIn(min = 48.dp).testTag("trim_end_inc").semantics {
                            contentDescription = "Increase end time by 0.5 seconds"
                        },
                ) {
                    Text("End +0.5s")
                }
            }
        }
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
                    text = "${outW}×$outH",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier =
                        Modifier.semantics {
                            contentDescription = "Output resolution $outW by $outH pixels"
                        },
                )
            }

            val presets: List<Pair<String, Int?>> =
                listOf(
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
                        onClick = { onSettingsChange(settings.copy(maxDimensionPx = dim)) },
                        label = { Text(label) },
                        modifier =
                            Modifier.semantics {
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
                    modifier =
                        Modifier.semantics {
                            contentDescription = "${settings.fps} frames per second"
                        },
                )
            }
            Slider(
                value = settings.fps.toFloat(),
                onValueChange = { onSettingsChange(settings.copy(fps = it.roundToInt())) },
                valueRange = 1f..maxFps,
                steps = (maxFps.toInt() - 2).coerceAtLeast(0),
                modifier =
                    Modifier.testTag("fps_slider").semantics {
                        contentDescription = "Frame rate"
                        stateDescription = "${settings.fps} frames per second"
                    },
            )

            if (
                settings.format != OutputFormat.GIF &&
                    !(settings.format == OutputFormat.WEBP && settings.losslessWebp)
            ) {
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
                    onValueChange = { onSettingsChange(settings.copy(quality = it.roundToInt())) },
                    valueRange = 20f..100f,
                    steps = 15,
                    modifier =
                        Modifier.testTag("quality_slider").semantics {
                            contentDescription = "Quality"
                            stateDescription = "${settings.quality} percent"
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
                    onCheckedChange = { loopInfinitely ->
                        onSettingsChange(settings.copy(loopCount = if (loopInfinitely) 0 else 1))
                    },
                )
            }

            when (settings.format) {
                OutputFormat.GIF -> {
                    SwitchRow(
                        title = "Floyd-Steinberg dithering",
                        subtitle = "Reduces color banding on smooth gradients",
                        checked = settings.dither,
                        onCheckedChange = { onSettingsChange(settings.copy(dither = it)) },
                    )
                }

                OutputFormat.WEBP -> {
                    SwitchRow(
                        title = "Lossless WebP",
                        subtitle = "Exact pixel quality with larger file sizes",
                        checked = settings.losslessWebp,
                        onCheckedChange = { onSettingsChange(settings.copy(losslessWebp = it)) },
                    )
                }

                OutputFormat.WEBM -> {
                    Text("Video Codec", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WebmCodec.entries.forEach { codec ->
                            FilterChip(
                                selected = settings.webmCodec == codec,
                                onClick = { onSettingsChange(settings.copy(webmCodec = codec)) },
                                label = { Text(codec.name) },
                                modifier =
                                    Modifier.semantics {
                                        contentDescription = "WebM codec ${codec.displayName}"
                                    },
                            )
                        }
                    }
                    SwitchRow(
                        title = "Include audio",
                        subtitle =
                            if (hasAudio) {
                                "Keep audio track in WebM when supported"
                            } else {
                                "Source video has no audio track"
                            },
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
