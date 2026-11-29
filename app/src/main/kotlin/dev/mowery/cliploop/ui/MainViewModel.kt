// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.android.ActiveConversionSnapshot
import dev.mowery.cliploop.conversion.android.AndroidVideoConverter
import dev.mowery.cliploop.conversion.android.AndroidVideoMetadataSource
import dev.mowery.cliploop.conversion.android.ConversionHost
import dev.mowery.cliploop.conversion.android.ServiceConversionHost
import dev.mowery.cliploop.conversion.android.VideoConverter
import dev.mowery.cliploop.conversion.android.VideoMetadataSource
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.storage.GallerySaver
import dev.mowery.cliploop.storage.MediaStoreSaver
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates video selection, conversion settings, execution, cancellation, and gallery
 * persistence without holding Activity references.
 */
class MainViewModel(
    private val metadataSource: VideoMetadataSource,
    private val videoConverter: VideoConverter,
    private val gallerySaver: GallerySaver,
    private val gplLicenseLoader: suspend () -> String,
    private val apacheLicenseLoader: suspend () -> String = { "" },
    private val conversionHost: ConversionHost? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var saveJob: Job? = null
    private var thumbnailLoadJob: Job? = null
    private var loadingThumbnailUri: Uri? = null
    private var handledTerminalConversionId: Long? = null

    init {
        conversionHost?.let { host ->
            viewModelScope.launch {
                host.snapshot.collect { snap ->
                    applyConversionSnapshot(snap, host)
                }
            }
        }
    }

    fun onVideoSelected(uri: Uri) {
        conversionHost?.cancelConversion()
        conversionHost?.clearTerminal()
        activeJob?.cancel()
        saveJob?.cancel()
        saveJob = null
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    stage = ScreenStage.LOADING_VIDEO,
                    errorMessage = null,
                    result = null,
                    savedUri = null,
                    pendingConfirmation = null,
                )
            }
            runCatchingStageError(
                onFailure = { msg ->
                    _uiState.update {
                        it.copy(
                            stage = ScreenStage.HOME,
                            errorMessage =
                                UiText.fromMessageOrResource(msg, R.string.error_read_video),
                            pendingConfirmation = null,
                        )
                    }
                }
            ) {
                val metadata = metadataSource.extractMetadata(uri)
                val thumb = metadataSource.extractPreviewThumbnail(uri, timeUs = 0L, maxWidth = 640)
                val defaults =
                    ConversionSettings.defaultsFor(
                        format = OutputFormat.GIF,
                        durationMs = metadata.durationMs,
                        hasAudio = metadata.hasAudio,
                    )
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.EDITOR,
                        metadata = metadata,
                        previewThumbnail = thumb,
                        settings = defaults,
                        progress = null,
                        result = null,
                        savedUri = null,
                        errorMessage = null,
                        pendingConfirmation = null,
                    )
                }
            }
        }
    }

    fun onFormatSelected(format: OutputFormat) {
        val meta = _uiState.value.metadata ?: return
        val current = _uiState.value.settings
        val freshDefaults = ConversionSettings.defaultsFor(format, meta.durationMs, meta.hasAudio)
        val updated =
            if (current != null) {
                freshDefaults
                    .copy(
                        startMs = current.startMs,
                        endMs = current.endMs,
                        loopCount = current.loopCount,
                    )
                    .validated(meta.durationMs)
            } else {
                freshDefaults
            }
        _uiState.update { it.copy(settings = updated, errorMessage = null) }
    }

    fun onSettingsChange(updated: ConversionSettings) {
        val meta = _uiState.value.metadata ?: return
        _uiState.update { it.copy(settings = updated.validated(meta.durationMs)) }
    }

    fun startConversion() {
        val meta = _uiState.value.metadata ?: return
        val settings = _uiState.value.settings?.validated(meta.durationMs) ?: return

        activeJob?.cancel()
        if (conversionHost != null) {
            activeJob = null
            conversionHost.startConversion(meta, settings)
        } else {
            activeJob = viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.CONVERTING,
                        progress = ConversionProgress(0, 1, ""),
                        result = null,
                        savedUri = null,
                        errorMessage = null,
                        pendingConfirmation = null,
                    )
                }
                try {
                    executeConversion(meta, settings)
                } catch (_: CancellationException) {
                    _uiState.update {
                        it.copy(
                            stage = ScreenStage.EDITOR,
                            progress = null,
                            pendingConfirmation = null,
                            snackbarMessage =
                                UiText.StringResource(R.string.snackbar_conversion_cancelled),
                        )
                    }
                }
            }
        }
    }

    private suspend fun executeConversion(
        meta: VideoMetadata,
        settings: ConversionSettings,
    ) {
        runCatchingStageError(
            onFailure = { msg ->
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.EDITOR,
                        progress = null,
                        errorMessage =
                            UiText.fromMessageOrResource(msg, R.string.error_conversion_failed),
                        pendingConfirmation = null,
                    )
                }
            }
        ) {
            val result =
                videoConverter.convert(meta, settings) { progress ->
                    _uiState.update { state ->
                        if (state.stage == ScreenStage.CONVERTING) {
                            state.copy(progress = progress)
                        } else {
                            state
                        }
                    }
                }
            _uiState.update {
                it.copy(
                    stage = ScreenStage.RESULT,
                    result = result,
                    progress = null,
                    pendingConfirmation = null,
                )
            }
        }
    }

    fun cancelConversion() {
        if (_uiState.value.stage != ScreenStage.CONVERTING) return
        _uiState.update { it.copy(pendingConfirmation = DiscardConfirmation.CANCEL_CONVERSION) }
    }

    fun saveToGallery() {
        val result = _uiState.value.result ?: return
        if (_uiState.value.isSaving || _uiState.value.savedUri != null) return

        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            runCatchingStageError(
                onFailure = { msg ->
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage =
                                UiText.fromMessageOrResource(
                                    msg,
                                    R.string.error_save_to_gallery,
                                ),
                        )
                    }
                }
            ) {
                val savedUri = gallerySaver.save(result)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        savedUri = savedUri,
                        pendingConfirmation = null,
                        snackbarMessage =
                            UiText.FormattedStringResource(
                                R.string.snackbar_saved_to_gallery,
                                result.format.displayName,
                            ),
                    )
                }
            }
        }
    }

    fun editAgain() {
        val current = _uiState.value
        if (current.stage == ScreenStage.RESULT && current.savedUri == null) {
            _uiState.update {
                it.copy(pendingConfirmation = DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR)
            }
        } else {
            performEditAgain()
        }
    }

    /**
     * Steps backwards through the creation flow and returns `true` when navigation was handled
     * in-app instead of exiting.
     */
    fun navigateBack(): Boolean {
        val current = _uiState.value
        return when {
            current.pendingConfirmation != null -> {
                dismissDiscardConfirmation()
                true
            }
            current.showLicensesPage -> {
                closeLicensesPage()
                true
            }
            current.showAboutDialog -> {
                dismissAbout()
                true
            }
            current.stage == ScreenStage.RESULT -> {
                editAgain()
                true
            }
            current.stage == ScreenStage.CONVERTING -> {
                cancelConversion()
                true
            }
            current.stage == ScreenStage.EDITOR || current.stage == ScreenStage.LOADING_VIDEO -> {
                clearVideo()
                true
            }
            else -> false
        }
    }

    fun clearVideo() {
        val current = _uiState.value
        when {
            current.stage == ScreenStage.RESULT && current.savedUri == null ->
                _uiState.update {
                    it.copy(
                        pendingConfirmation = DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME
                    )
                }
            current.stage == ScreenStage.EDITOR && hasModifiedEditorSettings(current) ->
                _uiState.update { it.copy(pendingConfirmation = DiscardConfirmation.LEAVE_EDITOR) }
            else -> performClearVideo()
        }
    }

    fun confirmDiscard() {
        val confirmation = _uiState.value.pendingConfirmation ?: return
        _uiState.update { it.copy(pendingConfirmation = null) }
        when (confirmation) {
            DiscardConfirmation.CANCEL_CONVERSION -> performCancelConversion()
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR -> performEditAgain()
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME,
            DiscardConfirmation.LEAVE_EDITOR -> performClearVideo()
        }
    }

    fun dismissDiscardConfirmation() {
        _uiState.update { it.copy(pendingConfirmation = null) }
    }

    fun refreshConversionNotification() {
        conversionHost?.refreshNotification()
    }

    private fun performCancelConversion() {
        if (conversionHost != null) {
            conversionHost.cancelConversion()
        } else {
            activeJob?.cancel()
            activeJob = null
        }
    }

    private fun performEditAgain() {
        conversionHost?.clearTerminal()
        saveJob?.cancel()
        saveJob = null
        _uiState.update {
            it.copy(
                stage = ScreenStage.EDITOR,
                result = null,
                savedUri = null,
                isSaving = false,
                errorMessage = null,
                pendingConfirmation = null,
            )
        }
    }

    private fun performClearVideo() {
        conversionHost?.cancelConversion()
        conversionHost?.clearTerminal()
        activeJob?.cancel()
        activeJob = null
        saveJob?.cancel()
        saveJob = null
        _uiState.update {
            MainUiState(
                showAboutDialog = it.showAboutDialog,
                showLicensesPage = it.showLicensesPage,
                gplLicenseText = it.gplLicenseText,
                apacheLicenseText = it.apacheLicenseText,
            )
        }
    }

    private fun hasModifiedEditorSettings(state: MainUiState): Boolean {
        val meta = state.metadata
        val settings = state.settings
        return if (meta != null && settings != null) {
            val baseline =
                ConversionSettings.defaultsFor(
                    format = OutputFormat.GIF,
                    durationMs = meta.durationMs,
                    hasAudio = meta.hasAudio,
                )
            settings != baseline
        } else {
            false
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun openAbout() {
        _uiState.update { it.copy(showAboutDialog = true) }
        ensureLicensesLoaded()
    }

    fun dismissAbout() {
        _uiState.update { it.copy(showAboutDialog = false) }
    }

    fun openLicensesPage() {
        _uiState.update { it.copy(showAboutDialog = false, showLicensesPage = true) }
        ensureLicensesLoaded()
    }

    fun closeLicensesPage() {
        _uiState.update { it.copy(showLicensesPage = false) }
    }

    private fun ensureLicensesLoaded() {
        val current = _uiState.value
        if (current.gplLicenseText != null && current.apacheLicenseText != null) return
        viewModelScope.launch {
            val gpl =
                current.gplLicenseText
                    ?: loadLicenseOrDefault(loader = gplLicenseLoader, fallback = "")
            val apache =
                current.apacheLicenseText
                    ?: loadLicenseOrDefault(loader = apacheLicenseLoader, fallback = "")
            _uiState.update { it.copy(gplLicenseText = gpl, apacheLicenseText = apache) }
        }
    }

    private suspend fun loadLicenseOrDefault(
        loader: suspend () -> String,
        fallback: String,
    ): String = runCatching {
        loader()
    }
        .onFailure { if (it is CancellationException) throw it }
        .getOrDefault(fallback)

    private suspend inline fun runCatchingStageError(
        crossinline onFailure: (String?) -> Unit,
        crossinline block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            onFailure(e.message)
        } catch (e: IllegalStateException) {
            onFailure(e.message)
        } catch (e: IllegalArgumentException) {
            onFailure(e.message)
        } catch (e: SecurityException) {
            onFailure(e.message)
        } catch (e: UnsupportedOperationException) {
            onFailure(e.message)
        }
    }

    private fun applyConversionSnapshot(
        snap: ActiveConversionSnapshot,
        host: ConversionHost,
    ) {
        when (snap) {
            ActiveConversionSnapshot.Idle -> Unit
            is ActiveConversionSnapshot.Running ->
                updateSnapshotMetadata(snap.metadata) { current ->
                    current.copy(
                        stage = ScreenStage.CONVERTING,
                        settings = snap.settings,
                        progress = snap.progress,
                        result = null,
                        savedUri = null,
                        errorMessage = null,
                    )
                }
            is ActiveConversionSnapshot.Completed ->
                applyTerminalSnapshot(snap.id, snap.metadata) { current ->
                    current.copy(
                        stage = ScreenStage.RESULT,
                        settings = snap.settings,
                        result = snap.result,
                        progress = null,
                        pendingConfirmation = null,
                    )
                }
            is ActiveConversionSnapshot.Cancelled ->
                applyTerminalSnapshot(snap.id, snap.metadata, clearHostAfter = host) { current ->
                    current.copy(
                        stage = ScreenStage.EDITOR,
                        settings = snap.settings,
                        progress = null,
                        pendingConfirmation = null,
                        snackbarMessage =
                            UiText.StringResource(R.string.snackbar_conversion_cancelled),
                    )
                }
            is ActiveConversionSnapshot.Failed ->
                applyTerminalSnapshot(snap.id, snap.metadata, clearHostAfter = host) { current ->
                    current.copy(
                        stage = ScreenStage.EDITOR,
                        settings = snap.settings,
                        progress = null,
                        errorMessage = snap.message,
                        pendingConfirmation = null,
                    )
                }
        }
    }

    private fun applyTerminalSnapshot(
        id: Long,
        metadata: VideoMetadata,
        clearHostAfter: ConversionHost? = null,
        transform: (MainUiState) -> MainUiState,
    ) {
        if (handledTerminalConversionId != id) {
            handledTerminalConversionId = id
            updateSnapshotMetadata(metadata, transform)
            clearHostAfter?.clearTerminal()
        }
    }

    private fun updateSnapshotMetadata(
        metadata: VideoMetadata,
        transform: (MainUiState) -> MainUiState,
    ) {
        _uiState.update { current ->
            val sameVideo = current.metadata?.uri == metadata.uri
            transform(
                current.copy(
                    metadata = metadata,
                    previewThumbnail = if (sameVideo) current.previewThumbnail else null,
                )
            )
        }
        ensurePreviewThumbnail(metadata.uri)
    }

    private fun ensurePreviewThumbnail(uri: Uri) {
        if (_uiState.value.previewThumbnail != null) return
        if (thumbnailLoadJob?.isActive == true && loadingThumbnailUri == uri) return
        loadingThumbnailUri = uri
        thumbnailLoadJob?.cancel()
        thumbnailLoadJob = viewModelScope.launch {
            val thumb = runCatching {
                metadataSource.extractPreviewThumbnail(uri, timeUs = 0L, maxWidth = 640)
            }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            if (thumb != null) {
                _uiState.update { state ->
                    if (state.metadata?.uri == uri && state.previewThumbnail == null) {
                        state.copy(previewThumbnail = thumb)
                    } else {
                        state
                    }
                }
            }
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(
                        metadataSource = AndroidVideoMetadataSource(appContext),
                        videoConverter = AndroidVideoConverter(appContext),
                        gallerySaver = MediaStoreSaver(appContext),
                        conversionHost = ServiceConversionHost(appContext),
                        gplLicenseLoader = {
                            withContext(Dispatchers.IO) {
                                appContext.resources
                                    .openRawResource(R.raw.gpl_v3)
                                    .bufferedReader()
                                    .use { it.readText() }
                            }
                        },
                        apacheLicenseLoader = {
                            withContext(Dispatchers.IO) {
                                appContext.resources
                                    .openRawResource(R.raw.apache_2_0)
                                    .bufferedReader()
                                    .use { it.readText() }
                            }
                        },
                    )
                        as T
                }
            }
        }
    }
}
