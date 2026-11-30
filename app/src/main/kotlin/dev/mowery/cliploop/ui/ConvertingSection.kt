// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.OutputFormat
import kotlin.math.roundToInt

@Composable
internal fun ConvertingSection(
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
            ConversionEtaText(progress = progress)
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

@Composable
private fun ConversionEtaText(progress: ConversionProgress) {
    val resources = LocalResources.current
    val remainingMs = progress.estimatedRemainingMs
    val visualText =
        when {
            remainingMs != null -> formatRemainingTime(resources, remainingMs)
            progress.totalFrames > 0 && progress.currentFrame >= progress.totalFrames ->
                stringResource(R.string.eta_finishing)
            else -> stringResource(R.string.eta_estimating)
        }
    val spokenText = remainingMs?.let { formatSpokenRemainingTime(resources, it) }
    Text(
        text = visualText,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier.testTag("conversion_eta_text").semantics {
                if (spokenText != null) {
                    contentDescription = spokenText
                }
            },
    )
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
