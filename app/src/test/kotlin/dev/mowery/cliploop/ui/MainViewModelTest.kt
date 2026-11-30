// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.graphics.Bitmap
import android.net.Uri
import dev.mowery.cliploop.conversion.android.ActiveConversionSnapshot
import dev.mowery.cliploop.conversion.android.ConversionHost
import dev.mowery.cliploop.conversion.android.VideoMetadataSource
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.storage.GallerySaver
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectingVideo_populatesEditorWithGifDefaults() = runTest {
        val viewModel = createViewModel()

        viewModel.onVideoSelected(Uri.parse("content://media/video/1"))

        val state = viewModel.uiState.value
        assertEquals(ScreenStage.EDITOR, state.stage)
        assertEquals("sample.mp4", state.metadata?.displayName)
        assertEquals(OutputFormat.GIF, state.settings?.format)
    }

    @Test
    fun selectingVideo_whenMetadataExtractionFails_returnsHomeWithError() = runTest {
        val viewModel = createViewModel(metadataSource = FakeMetadataSource(shouldFail = true))

        viewModel.onVideoSelected(Uri.parse("content://media/video/bad"))

        val state = viewModel.uiState.value
        assertEquals(ScreenStage.HOME, state.stage)
        assertNotNull(state.errorMessage)
        assertNull(state.metadata)
    }

    @Test
    fun selectingFormat_updatesFormatAndFpsDefaultsCleanly() = runTest {
        val viewModel = createViewModel()
        viewModel.onVideoSelected(Uri.parse("content://media/video/2"))

        viewModel.onFormatSelected(OutputFormat.WEBP)
        assertEquals(OutputFormat.WEBP, viewModel.uiState.value.settings?.format)
        assertEquals(15, viewModel.uiState.value.settings?.fps)

        viewModel.onFormatSelected(OutputFormat.WEBM)
        assertEquals(OutputFormat.WEBM, viewModel.uiState.value.settings?.format)
        assertEquals(24, viewModel.uiState.value.settings?.fps)
    }

    @Test
    fun conversionSuccessAndSaveToGallery_updatesResultAndSavedUri() = runTest {
        val host = FakeConversionHost(autoComplete = true)
        val gallerySaver = FakeGallerySaver()
        val viewModel = createViewModel(conversionHost = host, gallerySaver = gallerySaver)

        viewModel.onVideoSelected(Uri.parse("content://media/video/3"))
        viewModel.onFormatSelected(OutputFormat.WEBP)
        viewModel.startConversion()

        val resultState = viewModel.uiState.value
        assertEquals(ScreenStage.RESULT, resultState.stage)
        assertEquals(OutputFormat.WEBP, resultState.result?.format)

        viewModel.saveToGallery()
        assertNotNull(viewModel.uiState.value.savedUri)
        assertEquals(1, gallerySaver.saveCount)
    }

    @Test
    fun clearVideo_cancelsInFlightSaveAndResetsToHome() = runTest {
        val saveGate = CompletableDeferred<Unit>()
        val gatedSaver =
            object : GallerySaver {
                override suspend fun save(result: ConversionResult): Uri {
                    saveGate.await()
                    return Uri.parse("content://media/external/images/media/99")
                }
            }
        val viewModel =
            createViewModel(
                conversionHost = FakeConversionHost(autoComplete = true),
                gallerySaver = gatedSaver,
            )

        viewModel.onVideoSelected(Uri.parse("content://media/video/4"))
        viewModel.startConversion()
        assertEquals(ScreenStage.RESULT, viewModel.uiState.value.stage)

        viewModel.saveToGallery()
        assertTrue(viewModel.uiState.value.isSaving)

        viewModel.clearVideo()
        assertEquals(
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME,
            viewModel.uiState.value.pendingConfirmation,
        )
        assertEquals(ScreenStage.RESULT, viewModel.uiState.value.stage)

        viewModel.confirmDiscard()
        saveGate.complete(Unit)

        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.savedUri)
        assertNull(viewModel.uiState.value.result)
        assertNull(viewModel.uiState.value.pendingConfirmation)
    }

    @Test
    fun cancelConversion_promptsDismissalThenCancelsOnConfirm() = runTest {
        val host = FakeConversionHost(autoComplete = false)
        val viewModel = createViewModel(conversionHost = host)

        viewModel.onVideoSelected(Uri.parse("content://media/video/5"))
        viewModel.startConversion()
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

        viewModel.cancelConversion()
        assertEquals(
            DiscardConfirmation.CANCEL_CONVERSION,
            viewModel.uiState.value.pendingConfirmation,
        )

        viewModel.dismissDiscardConfirmation()
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

        viewModel.cancelConversion()
        viewModel.confirmDiscard()
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.result)
        assertNull(viewModel.uiState.value.pendingConfirmation)
    }

    @Test
    fun openAbout_loadsGplLicenseText() = runTest {
        val viewModel = createViewModel()

        viewModel.openAbout()

        val state = viewModel.uiState.value
        assertTrue(state.showAboutDialog)
        assertTrue(state.gplLicenseText?.contains("GNU GENERAL PUBLIC LICENSE") == true)
    }

    @Test
    fun openLicensesPage_loadsBothLicensesAndPreservesEditorStage() = runTest {
        val viewModel = createViewModel()
        viewModel.onVideoSelected(Uri.parse("content://media/video/6"))

        viewModel.openLicensesPage()
        val openState = viewModel.uiState.value
        assertTrue(openState.showLicensesPage)
        assertTrue(openState.gplLicenseText?.contains("GNU GENERAL PUBLIC LICENSE") == true)
        assertTrue(openState.apacheLicenseText?.contains("Apache License, Version 2.0") == true)

        viewModel.closeLicensesPage()
        val closedState = viewModel.uiState.value
        assertFalse(closedState.showLicensesPage)
        assertEquals(ScreenStage.EDITOR, closedState.stage)
    }

    @Test
    fun navigateBack_atHome_returnsFalse() = runTest {
        val viewModel = createViewModel()

        assertFalse(viewModel.navigateBack())
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)
    }

    @Test
    fun navigateBack_duringConverting_promptsCancelAndDismissesOnSecondBack() = runTest {
        val viewModel = createViewModel(conversionHost = FakeConversionHost(autoComplete = false))
        viewModel.onVideoSelected(Uri.parse("content://media/video/7"))
        viewModel.startConversion()

        assertTrue(viewModel.navigateBack())
        assertEquals(
            DiscardConfirmation.CANCEL_CONVERSION,
            viewModel.uiState.value.pendingConfirmation,
        )

        assertTrue(viewModel.navigateBack())
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

        assertTrue(viewModel.navigateBack())
        viewModel.confirmDiscard()
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
    }

    @Test
    fun navigateBack_onUnsavedResult_promptsDiscardAndReturnsToEditorOnConfirm() = runTest {
        val viewModel = createViewModel(conversionHost = FakeConversionHost(autoComplete = true))
        viewModel.onVideoSelected(Uri.parse("content://media/video/8"))
        viewModel.onFormatSelected(OutputFormat.WEBP)
        viewModel.startConversion()
        assertEquals(ScreenStage.RESULT, viewModel.uiState.value.stage)

        assertTrue(viewModel.navigateBack())
        assertEquals(
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_EDITOR,
            viewModel.uiState.value.pendingConfirmation,
        )

        viewModel.confirmDiscard()
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.result)
        assertNotNull(viewModel.uiState.value.metadata)
    }

    @Test
    fun navigateBack_onEditedEditor_promptsDiscardAndReturnsHomeOnConfirm() = runTest {
        val viewModel = createViewModel()
        viewModel.onVideoSelected(Uri.parse("content://media/video/9"))
        viewModel.onFormatSelected(OutputFormat.WEBP)

        assertTrue(viewModel.navigateBack())
        assertEquals(DiscardConfirmation.LEAVE_EDITOR, viewModel.uiState.value.pendingConfirmation)

        viewModel.confirmDiscard()
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.metadata)
        assertNull(viewModel.uiState.value.settings)
    }

    @Test
    fun navigateBack_onUneditedEditor_returnsHomeWithoutConfirmation() = runTest {
        val viewModel = createViewModel()
        viewModel.onVideoSelected(Uri.parse("content://media/video/10"))

        assertTrue(viewModel.navigateBack())
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)
    }

    @Test
    fun navigateBack_onSavedResult_returnsToEditorWithoutConfirmation() = runTest {
        val viewModel = createViewModel(conversionHost = FakeConversionHost(autoComplete = true))
        viewModel.onVideoSelected(Uri.parse("content://media/video/11"))
        viewModel.startConversion()
        viewModel.saveToGallery()
        assertNotNull(viewModel.uiState.value.savedUri)

        assertTrue(viewModel.navigateBack())
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
    }

    @Test
    fun navigateBack_closesAboutAndLicensesBeforeLeavingEditor() = runTest {
        val viewModel = createViewModel()
        viewModel.onVideoSelected(Uri.parse("content://media/video/12"))

        viewModel.openAbout()
        assertTrue(viewModel.navigateBack())
        assertFalse(viewModel.uiState.value.showAboutDialog)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)

        viewModel.openLicensesPage()
        assertTrue(viewModel.navigateBack())
        assertFalse(viewModel.uiState.value.showLicensesPage)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
    }

    @Test
    fun conversionCompletingWhileCancelPromptOpen_clearsStaleConfirmation() = runTest {
        val host = FakeConversionHost(autoComplete = false)
        val viewModel = createViewModel(conversionHost = host)

        viewModel.onVideoSelected(Uri.parse("content://media/video/13"))
        viewModel.startConversion()
        viewModel.cancelConversion()
        assertEquals(
            DiscardConfirmation.CANCEL_CONVERSION,
            viewModel.uiState.value.pendingConfirmation,
        )

        host.completeActive()
        assertEquals(ScreenStage.RESULT, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.pendingConfirmation)
    }

    @Test
    fun newViewModel_reattachesToRunningAndCompletedHostSnapshots() = runTest {
        val uri = Uri.parse("content://media/video/14")
        val metadataSource =
            FakeMetadataSource(thumbnail = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        val metadata = metadataSource.extractMetadata(uri)
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, true)
        val host =
            FakeConversionHost(
                initial =
                    ActiveConversionSnapshot.Running(
                        id = 42L,
                        metadata = metadata,
                        settings = settings,
                        progress = ConversionProgress(3, 10, "Encoding frame 3 of 10"),
                    )
            )

        val reattachedViewModel =
            createViewModel(metadataSource = metadataSource, conversionHost = host)

        assertEquals(ScreenStage.CONVERTING, reattachedViewModel.uiState.value.stage)
        assertEquals(3, reattachedViewModel.uiState.value.progress?.currentFrame)
        assertNotNull(reattachedViewModel.uiState.value.previewThumbnail)

        val completedResult =
            ConversionResult(
                file = File("/tmp/reattach.gif"),
                format = OutputFormat.GIF,
                width = 480,
                height = 270,
                frameCount = 10,
                durationMs = 1_000L,
                fileSizeBytes = 3L,
            )
        host.completeActive(completedResult)

        assertEquals(ScreenStage.RESULT, reattachedViewModel.uiState.value.stage)
        assertEquals(completedResult, reattachedViewModel.uiState.value.result)
    }

    @Test
    fun conversionActions_delegateStartCancelClearAndRefreshToHost() = runTest {
        val host = FakeConversionHost(autoComplete = false)
        val viewModel = createViewModel(conversionHost = host)

        viewModel.onVideoSelected(Uri.parse("content://media/video/15"))
        viewModel.startConversion()
        assertEquals(1, host.startCount)
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

        viewModel.refreshConversionNotification()
        assertEquals(1, host.refreshCount)

        viewModel.cancelConversion()
        viewModel.confirmDiscard()
        assertEquals(2, host.cancelCount)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
        assertEquals(2, host.clearTerminalCount)
    }

    private fun createViewModel(
        metadataSource: VideoMetadataSource = FakeMetadataSource(),
        conversionHost: ConversionHost = FakeConversionHost(),
        gallerySaver: GallerySaver = FakeGallerySaver(),
    ): MainViewModel =
        MainViewModel(
            metadataSource = metadataSource,
            conversionHost = conversionHost,
            gallerySaver = gallerySaver,
            gplLicenseLoader = { "GNU GENERAL PUBLIC LICENSE Version 3" },
            apacheLicenseLoader = { "Apache License, Version 2.0" },
        )

    private class FakeMetadataSource(
        private val shouldFail: Boolean = false,
        private val thumbnail: Bitmap? = null,
    ) : VideoMetadataSource {
        override suspend fun extractMetadata(uri: Uri): VideoMetadata {
            if (shouldFail) throw IllegalStateException("Corrupt video")
            return VideoMetadata(
                uri = uri,
                displayName = "sample.mp4",
                durationMs = 4_000L,
                width = 1920,
                height = 1080,
                rotationDegrees = 0,
                frameRate = 30f,
                hasAudio = true,
                fileSizeBytes = 2_000_000L,
            )
        }

        override suspend fun extractPreviewThumbnail(
            uri: Uri,
            timeUs: Long,
            maxWidth: Int,
        ): Bitmap? = thumbnail
    }

    private class FakeGallerySaver : GallerySaver {
        var saveCount = 0

        override suspend fun save(result: ConversionResult): Uri {
            saveCount++
            return Uri.parse("content://media/external/images/media/$saveCount")
        }
    }

    private class FakeConversionHost(
        private val autoComplete: Boolean = false,
        initial: ActiveConversionSnapshot = ActiveConversionSnapshot.Idle,
    ) : ConversionHost {
        private val mutableSnapshot = MutableStateFlow(initial)
        override val snapshot: StateFlow<ActiveConversionSnapshot> = mutableSnapshot.asStateFlow()

        var startCount = 0
        var cancelCount = 0
        var clearTerminalCount = 0
        var refreshCount = 0
        private var nextId = 1L

        override fun startConversion(metadata: VideoMetadata, settings: ConversionSettings) {
            startCount++
            val id = nextId++
            val running =
                ActiveConversionSnapshot.Running(
                    id = id,
                    metadata = metadata,
                    settings = settings,
                    progress = ConversionProgress(0, 1, ""),
                )
            mutableSnapshot.value = running
            if (autoComplete) {
                completeActive(defaultResultFor(settings))
            }
        }

        fun completeActive(result: ConversionResult? = null) {
            val running = mutableSnapshot.value as? ActiveConversionSnapshot.Running ?: return
            mutableSnapshot.value =
                ActiveConversionSnapshot.Completed(
                    id = running.id,
                    metadata = running.metadata,
                    settings = running.settings,
                    result = result ?: defaultResultFor(running.settings),
                )
        }

        override fun cancelConversion() {
            cancelCount++
            val current = mutableSnapshot.value
            if (current is ActiveConversionSnapshot.Running) {
                mutableSnapshot.value =
                    ActiveConversionSnapshot.Cancelled(
                        id = current.id,
                        metadata = current.metadata,
                        settings = current.settings,
                    )
            }
        }

        override fun clearTerminal() {
            clearTerminalCount++
            if (mutableSnapshot.value !is ActiveConversionSnapshot.Running) {
                mutableSnapshot.value = ActiveConversionSnapshot.Idle
            }
        }

        override fun refreshNotification() {
            refreshCount++
        }

        private fun defaultResultFor(settings: ConversionSettings): ConversionResult =
            ConversionResult(
                file = File("/tmp/fake.${settings.format.fileExtension}"),
                format = settings.format,
                width = 480,
                height = 270,
                frameCount = 24,
                durationMs = settings.endMs - settings.startMs,
                fileSizeBytes = 123_456L,
            )
    }
}
