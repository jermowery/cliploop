// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mowery.cliploop.intent.ShareIntentParser
import dev.mowery.cliploop.storage.ShareHelper
import dev.mowery.cliploop.ui.ClipLoopApp
import dev.mowery.cliploop.ui.MainViewModel
import dev.mowery.cliploop.ui.theme.ClipLoopTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.factory(applicationContext)
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.onVideoSelected(uri)
        }
    }

    private val documentPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.onVideoSelected(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            ClipLoopTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ClipLoopApp(
                        state = uiState,
                        onPickFromPhotos = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                            )
                        },
                        onBrowseFiles = {
                            documentPickerLauncher.launch(arrayOf("video/*"))
                        },
                        onFormatSelected = viewModel::onFormatSelected,
                        onTrimRangeChanged = viewModel::onTrimRangeChanged,
                        onFpsChanged = viewModel::onFpsChanged,
                        onMaxDimensionChanged = viewModel::onMaxDimensionChanged,
                        onQualityChanged = viewModel::onQualityChanged,
                        onLoopChanged = viewModel::onLoopChanged,
                        onDitherChanged = viewModel::onDitherChanged,
                        onLosslessWebpChanged = viewModel::onLosslessWebpChanged,
                        onWebmCodecChanged = viewModel::onWebmCodecChanged,
                        onIncludeAudioChanged = viewModel::onIncludeAudioChanged,
                        onStartConversion = viewModel::startConversion,
                        onCancelConversion = viewModel::cancelConversion,
                        onSaveToGallery = viewModel::saveToGallery,
                        onShareResult = { result ->
                            startActivity(ShareHelper.createShareChooserIntent(this, result))
                        },
                        onOpenResult = { result ->
                            runCatching {
                                startActivity(ShareHelper.createViewIntent(this, result))
                            }
                        },
                        onEditAgain = viewModel::editAgain,
                        onClearVideo = viewModel::clearVideo,
                        onDismissError = viewModel::dismissError,
                        onConsumeSnackbar = viewModel::consumeSnackbar,
                        onOpenAbout = viewModel::openAbout,
                        onDismissAbout = viewModel::dismissAbout,
                        onOpenLicenses = viewModel::openLicensesPage,
                        onCloseLicenses = viewModel::closeLicensesPage,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val sharedUri = ShareIntentParser.extractSharedVideoUri(intent, contentResolver)
        if (sharedUri != null) {
            viewModel.onVideoSelected(sharedUri)
        }
    }
}
