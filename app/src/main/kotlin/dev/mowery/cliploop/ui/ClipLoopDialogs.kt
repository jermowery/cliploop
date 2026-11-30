// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.BuildConfig
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.OutputFormat

internal const val GITHUB_REPO_URL = "https://github.com/jermowery/cliploop"
internal const val PRIVACY_POLICY_URL = "https://mowery.dev/cliploop/privacy-policy.html"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AboutLicenseDialog(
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
internal fun DiscardProgressDialog(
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
