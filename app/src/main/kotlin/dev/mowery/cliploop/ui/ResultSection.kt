// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.OutputFormat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultSection(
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
