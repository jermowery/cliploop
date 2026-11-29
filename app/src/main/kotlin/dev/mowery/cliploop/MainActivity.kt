// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mowery.cliploop.conversion.android.ConversionForegroundService
import dev.mowery.cliploop.conversion.android.ConversionSessionStore
import dev.mowery.cliploop.intent.ShareIntentParser
import dev.mowery.cliploop.storage.ShareHelper
import dev.mowery.cliploop.ui.ClipLoopApp
import dev.mowery.cliploop.ui.MainViewModel
import dev.mowery.cliploop.ui.theme.ClipLoopTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.factory(applicationContext)
    }

    private var hasNotificationPermission by mutableStateOf(false)
    private var notificationPermissionDeclined by mutableStateOf(false)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasNotificationPermission = granted || checkNotificationPermission()
            if (granted) {
                notificationPermissionDeclined = false
                viewModel.refreshConversionNotification()
            } else {
                notificationPermissionDeclined = true
            }
        }

    private val photoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                viewModel.onVideoSelected(uri)
            }
        }

    private val documentPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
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
        hasNotificationPermission = checkNotificationPermission()

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            MainScreenHost(uiState = uiState)
        }
    }

    @Composable
    private fun MainScreenHost(uiState: dev.mowery.cliploop.ui.MainUiState) {
        ClipLoopTheme {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ClipLoopApp(
                    state = uiState,
                    onPickFromPhotos = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.VideoOnly
                            )
                        )
                    },
                    onBrowseFiles = {
                        documentPickerLauncher.launch(arrayOf("video/*"))
                    },
                    onFormatChange = viewModel::onFormatSelected,
                    onSettingsChange = viewModel::onSettingsChange,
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
                    onNavigateBack = { viewModel.navigateBack() },
                    onConfirmDiscard = viewModel::confirmDiscard,
                    onDismissDiscard = viewModel::dismissDiscardConfirmation,
                    showNotificationPermissionPrompt =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !hasNotificationPermission,
                    notificationPermissionDeclined = notificationPermissionDeclined,
                    onRequestNotificationPermission = ::requestNotificationPermission,
                )
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onStart() {
        super.onStart()
        ConversionSessionStore.isAppInForeground = true
        ConversionForegroundService.clearCompletionNotification(this)
        val granted = checkNotificationPermission()
        hasNotificationPermission = granted
        if (granted) {
            notificationPermissionDeclined = false
        }
    }

    override fun onStop() {
        ConversionSessionStore.isAppInForeground = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun checkNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

    private fun handleIncomingIntent(intent: Intent?) {
        val sharedUri = ShareIntentParser.extractSharedVideoUri(intent, contentResolver)
        if (sharedUri != null) {
            viewModel.onVideoSelected(sharedUri)
        }
    }
}
