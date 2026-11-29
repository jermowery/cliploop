// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.android.AndroidVideoConverter
import dev.mowery.cliploop.conversion.android.AndroidVideoMetadataSource
import dev.mowery.cliploop.conversion.android.VideoConverter
import dev.mowery.cliploop.conversion.android.VideoMetadataSource
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.WebmCodec
import dev.mowery.cliploop.storage.GallerySaver
import dev.mowery.cliploop.storage.MediaStoreSaver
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
 * Coordinates video selection, conversion settings, execution, cancellation,
 * and gallery persistence without holding Activity references.
 */
class MainViewModel(
    private val metadataSource: VideoMetadataSource,
    private val videoConverter: VideoConverter,
    private val gallerySaver: GallerySaver,
    private val gplLicenseLoader: suspend () -> String,
    private val apacheLicenseLoader: suspend () -> String = { "" },
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var saveJob: Job? = null

    fun onVideoSelected(uri: Uri) {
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
                )
            }
            try {
                val metadata = metadataSource.extractMetadata(uri)
                val thumb = metadataSource.extractPreviewThumbnail(uri, timeUs = 0L, maxWidth = 640)
                val defaults = ConversionSettings.defaultsFor(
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
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.HOME,
                        errorMessage = t.message ?: "Unable to read the selected video.",
                    )
                }
            }
        }
    }

    fun onFormatSelected(format: OutputFormat) {
        val meta = _uiState.value.metadata ?: return
        val current = _uiState.value.settings
        val freshDefaults = ConversionSettings.defaultsFor(format, meta.durationMs, meta.hasAudio)
        val updated = if (current != null) {
            freshDefaults.copy(
                startMs = current.startMs,
                endMs = current.endMs,
                loopCount = current.loopCount,
            ).validated(meta.durationMs)
        } else {
            freshDefaults
        }
        _uiState.update { it.copy(settings = updated, errorMessage = null) }
    }

    fun onTrimRangeChanged(startMs: Long, endMs: Long) {
        updateSettings { it.copy(startMs = startMs, endMs = endMs) }
    }

    fun onFpsChanged(fps: Int) {
        updateSettings { it.copy(fps = fps) }
    }

    fun onMaxDimensionChanged(maxDimensionPx: Int?) {
        updateSettings { it.copy(maxDimensionPx = maxDimensionPx) }
    }

    fun onQualityChanged(quality: Int) {
        updateSettings { it.copy(quality = quality) }
    }

    fun onLoopChanged(loopInfinitely: Boolean) {
        updateSettings { it.copy(loopCount = if (loopInfinitely) 0 else 1) }
    }

    fun onDitherChanged(dither: Boolean) {
        updateSettings { it.copy(dither = dither) }
    }

    fun onLosslessWebpChanged(lossless: Boolean) {
        updateSettings { it.copy(losslessWebp = lossless) }
    }

    fun onWebmCodecChanged(codec: WebmCodec) {
        updateSettings { it.copy(webmCodec = codec) }
    }

    fun onIncludeAudioChanged(includeAudio: Boolean) {
        updateSettings { it.copy(includeAudio = includeAudio) }
    }

    fun startConversion() {
        val meta = _uiState.value.metadata ?: return
        val settings = _uiState.value.settings?.validated(meta.durationMs) ?: return

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    stage = ScreenStage.CONVERTING,
                    progress = ConversionProgress(0, 1, "Preparing frames..."),
                    result = null,
                    savedUri = null,
                    errorMessage = null,
                )
            }
            try {
                val result = videoConverter.convert(meta, settings) { progress ->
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
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.EDITOR,
                        progress = null,
                        snackbarMessage = "Conversion cancelled.",
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        stage = ScreenStage.EDITOR,
                        progress = null,
                        errorMessage = t.message ?: "Conversion failed.",
                    )
                }
            }
        }
    }

    fun cancelConversion() {
        activeJob?.cancel()
        activeJob = null
    }

    fun saveToGallery() {
        val result = _uiState.value.result ?: return
        if (_uiState.value.isSaving || _uiState.value.savedUri != null) return

        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val savedUri = gallerySaver.save(result)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        savedUri = savedUri,
                        snackbarMessage = "Saved to gallery (${result.format.displayName}).",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = t.message ?: "Could not save file to gallery.",
                    )
                }
            }
        }
    }

    fun editAgain() {
        _uiState.update {
            it.copy(
                stage = ScreenStage.EDITOR,
                result = null,
                savedUri = null,
                errorMessage = null,
            )
        }
    }

    fun clearVideo() {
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
            val gpl = current.gplLicenseText ?: loadLicenseOrDefault(
                loader = gplLicenseLoader,
                fallback = "GNU General Public License v3.0 (see LICENSE in source repository).",
            )
            val apache = current.apacheLicenseText ?: loadLicenseOrDefault(
                loader = apacheLicenseLoader,
                fallback = "Apache License, Version 2.0 (see https://www.apache.org/licenses/LICENSE-2.0.txt).",
            )
            _uiState.update { it.copy(gplLicenseText = gpl, apacheLicenseText = apache) }
        }
    }

    private suspend fun loadLicenseOrDefault(
        loader: suspend () -> String,
        fallback: String,
    ): String {
        return try {
            loader()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            fallback
        }
    }

    private inline fun updateSettings(transform: (ConversionSettings) -> ConversionSettings) {
        val meta = _uiState.value.metadata ?: return
        _uiState.update { state ->
            val current = state.settings ?: return@update state
            state.copy(settings = transform(current).validated(meta.durationMs))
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
                        gplLicenseLoader = {
                            withContext(Dispatchers.IO) {
                                appContext.resources.openRawResource(R.raw.gpl_v3)
                                    .bufferedReader()
                                    .use { it.readText() }
                            }
                        },
                        apacheLicenseLoader = {
                            withContext(Dispatchers.IO) {
                                appContext.resources.openRawResource(R.raw.apache_2_0)
                                    .bufferedReader()
                                    .use { it.readText() }
                            }
                        },
                    ) as T
                }
            }
        }
    }
}
