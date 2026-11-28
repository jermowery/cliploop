// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.BuildConfig
import dev.mowery.cliploop.model.OpenSourceCatalog
import dev.mowery.cliploop.model.OpenSourceLibrary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenSourceLicensesScreen(
    gplLicenseText: String?,
    apacheLicenseText: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var showGplText by remember { mutableStateOf(false) }
    var showApacheText by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Open Source Licenses", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("licenses_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .testTag("licenses_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "cliploop_header") {
                    val app = OpenSourceCatalog.appEntry
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${app.name} ${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                AssistChip(
                                    onClick = { showGplText = !showGplText },
                                    label = { Text(app.license.spdxId) },
                                )
                            }
                            Text(
                                text = app.copyrightHolder,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "ClipLoop is free software licensed under the ${app.license.displayName} or later. " +
                                    "All video encoding and muxing run offline using Android OS APIs and pure Kotlin.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { openExternalUrl(context, app.url) }) {
                                    Text("Source Code")
                                }
                                TextButton(
                                    onClick = { openExternalUrl(context, "https://mowery.dev/cliploop/privacy-policy.html") },
                                ) {
                                    Text("Privacy Policy")
                                }
                                TextButton(
                                    onClick = { showGplText = !showGplText },
                                    modifier = Modifier.testTag("toggle_gpl_text"),
                                ) {
                                    Text(if (showGplText) "Hide GPLv3" else "View GPLv3")
                                }
                            }
                            if (showGplText) {
                                HorizontalDivider()
                                Text(
                                    text = gplLicenseText ?: "Loading GNU General Public License v3.0...",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.testTag("gpl_license_full_text"),
                                )
                            }
                        }
                    }
                }

                item(key = "third_party_heading") {
                    Text(
                        text = "Third-Party Open Source Libraries",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                items(
                    items = OpenSourceCatalog.thirdPartyLibraries,
                    key = { it.name },
                ) { library ->
                    LibraryNoticeCard(
                        library = library,
                        onOpenWebsite = { openExternalUrl(context, library.url) },
                        onViewApache = { showApacheText = true },
                    )
                }

                item(key = "apache_license_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Apache License, Version 2.0",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                TextButton(
                                    onClick = { showApacheText = !showApacheText },
                                    modifier = Modifier.testTag("toggle_apache_text"),
                                ) {
                                    Text(if (showApacheText) "Hide Full Text" else "View Full Text")
                                }
                            }
                            if (showApacheText) {
                                HorizontalDivider()
                                Text(
                                    text = apacheLicenseText ?: "Loading Apache License 2.0...",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.testTag("apache_license_full_text"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryNoticeCard(
    library: OpenSourceLibrary,
    onOpenWebsite: () -> Unit,
    onViewApache: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = library.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = onViewApache,
                    label = { Text(library.license.spdxId) },
                )
            }
            Text(
                text = library.copyrightHolder,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = library.coordinates,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenWebsite) {
                    Text("Project")
                }
                TextButton(onClick = onViewApache) {
                    Text(library.license.displayName)
                }
            }
        }
    }
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}
