// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mowery.cliploop.BuildConfig
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.LicenseType
import dev.mowery.cliploop.model.OpenSourceCatalog
import dev.mowery.cliploop.model.OpenSourceLibrary
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OpenSourceLicensesScreen(
    gplLicenseText: String?,
    apacheLicenseText: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showGplText by rememberSaveable { mutableStateOf(false) }
    var showApacheText by rememberSaveable { mutableStateOf(false) }

    val openAndScrollToApache = {
        showApacheText = true
        scope.launch {
            listState.animateScrollToItem(OpenSourceCatalog.thirdPartyLibraries.size + 2)
        }
        Unit
    }

    BackHandler(onBack = onBack)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.action_open_source_licenses),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("licenses_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize().testTag("licenses_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "cliploop_header") {
                    val app = OpenSourceCatalog.appEntry
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val appLicenseName = stringResource(app.license.labelResId())
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.app_name_version,
                                            app.name,
                                            BuildConfig.VERSION_NAME,
                                        ),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                val toggleGplDesc = stringResource(R.string.cd_toggle_gpl_license)
                                AssistChip(
                                    onClick = { showGplText = !showGplText },
                                    label = { Text(app.license.spdxId) },
                                    modifier =
                                        Modifier.semantics { contentDescription = toggleGplDesc },
                                )
                            }
                            Text(
                                text = app.copyrightHolder,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text =
                                    stringResource(R.string.licenses_app_summary, appLicenseName),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            val sourceCodeCd = stringResource(R.string.cd_open_source_code)
                            val privacyPolicyCd = stringResource(R.string.cd_open_privacy_policy)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = { openExternalUrl(context, app.url) },
                                    modifier =
                                        Modifier.heightIn(min = 48.dp).semantics {
                                            contentDescription = sourceCodeCd
                                        },
                                ) {
                                    Text(stringResource(R.string.action_source_code))
                                }
                                TextButton(
                                    onClick = { openExternalUrl(context, PRIVACY_POLICY_URL) },
                                    modifier =
                                        Modifier.heightIn(min = 48.dp).semantics {
                                            contentDescription = privacyPolicyCd
                                        },
                                ) {
                                    Text(stringResource(R.string.action_privacy_policy))
                                }
                                TextButton(
                                    onClick = { showGplText = !showGplText },
                                    modifier =
                                        Modifier.heightIn(min = 48.dp).testTag("toggle_gpl_text"),
                                ) {
                                    Text(
                                        stringResource(
                                            if (showGplText) {
                                                R.string.action_hide_gpl
                                            } else {
                                                R.string.action_view_gpl
                                            }
                                        )
                                    )
                                }
                            }
                            if (showGplText) {
                                HorizontalDivider()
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
                                    modifier = Modifier.testTag("gpl_license_full_text"),
                                )
                            }
                        }
                    }
                }

                item(key = "third_party_heading") {
                    Text(
                        text = stringResource(R.string.licenses_third_party_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                    )
                }

                items(
                    items = OpenSourceCatalog.thirdPartyLibraries,
                    key = { it.name },
                ) { library ->
                    LibraryNoticeCard(
                        library = library,
                        onOpenWebsite = { openExternalUrl(context, library.url) },
                        onViewApache = openAndScrollToApache,
                    )
                }

                item(key = "apache_license_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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
                                    text = stringResource(R.string.license_apache_2_0_name),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                TextButton(
                                    onClick = { showApacheText = !showApacheText },
                                    modifier =
                                        Modifier.heightIn(min = 48.dp)
                                            .testTag("toggle_apache_text"),
                                ) {
                                    Text(
                                        stringResource(
                                            if (showApacheText) {
                                                R.string.action_hide_full_text
                                            } else {
                                                R.string.action_view_full_text
                                            }
                                        )
                                    )
                                }
                            }
                            if (showApacheText) {
                                HorizontalDivider()
                                Text(
                                    text =
                                        when {
                                            apacheLicenseText == null ->
                                                stringResource(R.string.loading_apache_license)
                                            apacheLicenseText.isBlank() ->
                                                stringResource(R.string.license_apache_fallback)
                                            else -> apacheLicenseText
                                        },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryNoticeCard(
    library: OpenSourceLibrary,
    onOpenWebsite: () -> Unit,
    onViewApache: () -> Unit,
) {
    val licenseName = stringResource(library.license.labelResId())
    val chipCd = stringResource(R.string.cd_view_license_for_library, licenseName, library.name)
    val websiteCd = stringResource(R.string.cd_open_library_website, library.name)
    val fullTextCd =
        stringResource(R.string.cd_view_license_full_text_for_library, licenseName, library.name)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                    modifier = Modifier.semantics { contentDescription = chipCd },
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onOpenWebsite,
                    modifier =
                        Modifier.heightIn(min = 48.dp).semantics {
                            contentDescription = websiteCd
                        },
                ) {
                    Text(stringResource(R.string.action_project))
                }
                TextButton(
                    onClick = onViewApache,
                    modifier =
                        Modifier.heightIn(min = 48.dp).semantics {
                            contentDescription = fullTextCd
                        },
                ) {
                    Text(licenseName)
                }
            }
        }
    }
}

private fun LicenseType.labelResId(): Int =
    when (this) {
        LicenseType.GPL_3_0 -> R.string.license_gpl_3_0_name
        LicenseType.APACHE_2_0 -> R.string.license_apache_2_0_name
    }
