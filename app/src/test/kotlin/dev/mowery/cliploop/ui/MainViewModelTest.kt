// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.graphics.Bitmap
import android.net.Uri
import dev.mowery.cliploop.conversion.android.ActiveConversionSnapshot
import dev.mowery.cliploop.conversion.android.ConversionHost
import dev.mowery.cliploop.conversion.android.VideoConverter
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

    private class FakeMetadataSource : VideoMetadataSource {
        var shouldFail = false
        var thumbnail: Bitmap? = null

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

    private class FakeVideoConverter : VideoConverter {
        var gate: CompletableDeferred<Unit>? = null
        var failWith: Throwable? = null

        override suspend fun convert(
            metadata: VideoMetadata,
            settings: ConversionSettings,
            onProgress: (ConversionProgress) -> Unit,
        ): ConversionResult {
            onProgress(ConversionProgress(1, 2, "Working..."))
            gate?.await()
            failWith?.let { throw it }
            return ConversionResult(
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

    private class FakeGallerySaver : GallerySaver {
        var saveCount = 0

        override suspend fun save(result: ConversionResult): Uri {
            saveCount++
            return Uri.parse("content://media/external/images/media/$saveCount")
        }
    }

    private lateinit var metadataSource: FakeMetadataSource
    private lateinit var videoConverter: FakeVideoConverter
    private lateinit var gallerySaver: FakeGallerySaver
    private lateinit var viewModel: MainViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        metadataSource = FakeMetadataSource()
        videoConverter = FakeVideoConverter()
        gallerySaver = FakeGallerySaver()
        viewModel =
            MainViewModel(
                metadataSource = metadataSource,
                videoConverter = videoConverter,
                gallerySaver = gallerySaver,
                gplLicenseLoader = { "GNU GENERAL PUBLIC LICENSE Version 3" },
                apacheLicenseLoader = { "Apache License, Version 2.0" },
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectingVideo_populatesEditorAndSwitchesFormatsCleanly() = runTest {
        viewModel.onVideoSelected(Uri.parse("content://media/video/1"))
        val editorState = viewModel.uiState.value
        assertEquals(ScreenStage.EDITOR, editorState.stage)
        assertEquals(OutputFormat.GIF, editorState.settings?.format)

        viewModel.onFormatSelected(OutputFormat.WEBP)
        assertEquals(OutputFormat.WEBP, viewModel.uiState.value.settings?.format)
        assertEquals(15, viewModel.uiState.value.settings?.fps)

        viewModel.onFormatSelected(OutputFormat.WEBM)
        assertEquals(OutputFormat.WEBM, viewModel.uiState.value.settings?.format)
        assertEquals(24, viewModel.uiState.value.settings?.fps)
    }

    @Test
    fun conversionSuccessAndSaveToGallery_updatesResultAndSavedUri() = runTest {
        viewModel.onVideoSelected(Uri.parse("content://media/video/2"))
        viewModel.onFormatSelected(OutputFormat.WEBP)
        viewModel.startConversion()

        val resultState = viewModel.uiState.value
        assertEquals(ScreenStage.RESULT, resultState.stage)
        assertNotNull(resultState.result)
        assertEquals(OutputFormat.WEBP, resultState.result?.format)

        viewModel.saveToGallery()
        assertNotNull(viewModel.uiState.value.savedUri)
        assertEquals(1, gallerySaver.saveCount)
    }

    @Test
    fun clearVideo_cancelsInFlightSaveAndResetsToHome() = runTest {
        val gate = CompletableDeferred<Unit>()
        val gatedSaver =
            object : GallerySaver {
                override suspend fun save(result: ConversionResult): Uri {
                    gate.await()
                    return Uri.parse("content://media/external/images/media/99")
                }
            }
        val gatedVm =
            MainViewModel(
                metadataSource = metadataSource,
                videoConverter = videoConverter,
                gallerySaver = gatedSaver,
                gplLicenseLoader = { "GNU GENERAL PUBLIC LICENSE Version 3" },
            )

        gatedVm.onVideoSelected(Uri.parse("content://media/video/11"))
        gatedVm.startConversion()
        assertEquals(ScreenStage.RESULT, gatedVm.uiState.value.stage)

        gatedVm.saveToGallery()
        assertTrue(gatedVm.uiState.value.isSaving)

        gatedVm.clearVideo()
        assertEquals(
            DiscardConfirmation.DISCARD_UNSAVED_RESULT_TO_HOME,
            gatedVm.uiState.value.pendingConfirmation,
        )
        assertEquals(ScreenStage.RESULT, gatedVm.uiState.value.stage)

        gatedVm.confirmDiscard()
        gate.complete(Unit)

        assertEquals(ScreenStage.HOME, gatedVm.uiState.value.stage)
        assertNull(gatedVm.uiState.value.savedUri)
        assertNull(gatedVm.uiState.value.result)
        assertNull(gatedVm.uiState.value.pendingConfirmation)
    }

    @Test
    fun cancelConversion_promptsThenReturnsToEditorOnConfirm() = runTest {
        val gate = CompletableDeferred<Unit>()
        videoConverter.gate = gate

        viewModel.onVideoSelected(Uri.parse("content://media/video/3"))
        viewModel.startConversion()
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

        viewModel.cancelConversion()
        assertEquals(
            DiscardConfirmation.CANCEL_CONVERSION,
            viewModel.uiState.value.pendingConfirmation,
        )
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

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
        viewModel.openAbout()
        val state = viewModel.uiState.value
        assertTrue(state.showAboutDialog)
        assertTrue(state.gplLicenseText?.contains("GNU GENERAL PUBLIC LICENSE") == true)
    }

    @Test
    fun openLicensesPage_loadsBothLicensesAndPreservesUnderlyingStage() = runTest {
        viewModel.onVideoSelected(Uri.parse("content://media/video/5"))
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)

        viewModel.openLicensesPage()
        val openState = viewModel.uiState.value
        assertTrue(openState.showLicensesPage)
        assertTrue(openState.gplLicenseText?.contains("GNU GENERAL PUBLIC LICENSE") == true)
        assertTrue(openState.apacheLicenseText?.contains("Apache License, Version 2.0") == true)

        viewModel.closeLicensesPage()
        val closedState = viewModel.uiState.value
        assertTrue(!closedState.showLicensesPage)
        assertEquals(ScreenStage.EDITOR, closedState.stage)
    }

    @Test
    fun navigateBack_guardsLossyTransitionsAndDismissesCleanly() = runTest {
        assertTrue(!viewModel.navigateBack())
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)

        viewModel.onVideoSelected(Uri.parse("content://media/video/7"))
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)

        val gate = CompletableDeferred<Unit>()
        videoConverter.gate = gate
        viewModel.startConversion()
        assertEquals(ScreenStage.CONVERTING, viewModel.uiState.value.stage)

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

        videoConverter.gate = null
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

        assertTrue(viewModel.navigateBack())
        assertEquals(DiscardConfirmation.LEAVE_EDITOR, viewModel.uiState.value.pendingConfirmation)
        viewModel.confirmDiscard()
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.metadata)
        assertNull(viewModel.uiState.value.settings)
    }

    @Test
    fun navigateBack_closesAboutAndLicensesBeforeLeavingEditor() = runTest {
        viewModel.onVideoSelected(Uri.parse("content://media/video/6"))
        viewModel.openAbout()
        assertTrue(viewModel.navigateBack())
        assertTrue(!viewModel.uiState.value.showAboutDialog)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)

        viewModel.openLicensesPage()
        assertTrue(viewModel.navigateBack())
        assertTrue(!viewModel.uiState.value.showLicensesPage)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
    }

    @Test
    fun savedResultAndUneditedEditor_navigateBackWithoutConfirmation() = runTest {
        viewModel.onVideoSelected(Uri.parse("content://media/video/8"))
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)

        // Default unedited editor steps back to HOME immediately with no warning.
        assertTrue(viewModel.navigateBack())
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.HOME, viewModel.uiState.value.stage)

        // Already-saved RESULT steps back to EDITOR without warning.
        viewModel.onVideoSelected(Uri.parse("content://media/video/9"))
        viewModel.startConversion()
        viewModel.saveToGallery()
        assertNotNull(viewModel.uiState.value.savedUri)

        assertTrue(viewModel.navigateBack())
        assertNull(viewModel.uiState.value.pendingConfirmation)
        assertEquals(ScreenStage.EDITOR, viewModel.uiState.value.stage)
    }

    @Test
    fun conversionCompletingWhileCancelPromptOpen_clearsStaleConfirmation() = runTest {
        val gate = CompletableDeferred<Unit>()
        videoConverter.gate = gate

        viewModel.onVideoSelected(Uri.parse("content://media/video/10"))
        viewModel.startConversion()
        viewModel.cancelConversion()
        assertEquals(
            DiscardConfirmation.CANCEL_CONVERSION,
            viewModel.uiState.value.pendingConfirmation,
        )

        gate.complete(Unit)
        assertEquals(ScreenStage.RESULT, viewModel.uiState.value.stage)
        assertNull(viewModel.uiState.value.pendingConfirmation)
    }

    @Test
    fun newViewModel_reattachesToRunningAndCompletedHostSnapshots() = runTest {
        metadataSource.thumbnail = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val uri = Uri.parse("content://media/video/11")
        val metadata = metadataSource.extractMetadata(uri)
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, metadata.durationMs, true)
        val fakeHost =
            FakeConversionHost(
                ActiveConversionSnapshot.Running(
                    id = 42L,
                    metadata = metadata,
                    settings = settings,
                    progress = ConversionProgress(3, 10, "Encoding frame 3 of 10"),
                )
            )

        val reattachedViewModel =
            MainViewModel(
                metadataSource = metadataSource,
                videoConverter = videoConverter,
                gallerySaver = gallerySaver,
                gplLicenseLoader = { "GPL" },
                conversionHost = fakeHost,
            )

        assertEquals(ScreenStage.CONVERTING, reattachedViewModel.uiState.value.stage)
        assertEquals(3, reattachedViewModel.uiState.value.progress?.currentFrame)
        assertNotNull(reattachedViewModel.uiState.value.previewThumbnail)

        val outputFile = File.createTempFile("reattach", ".gif")
        outputFile.writeBytes(byteArrayOf(1, 2, 3))
        val completedResult =
            ConversionResult(
                file = outputFile,
                format = OutputFormat.GIF,
                width = 480,
                height = 270,
                frameCount = 10,
                durationMs = 1_000L,
                fileSizeBytes = outputFile.length(),
            )
        fakeHost.mutableSnapshot.value =
            ActiveConversionSnapshot.Completed(
                id = 42L,
                metadata = metadata,
                settings = settings,
                result = completedResult,
            )

        assertEquals(ScreenStage.RESULT, reattachedViewModel.uiState.value.stage)
        assertEquals(completedResult, reattachedViewModel.uiState.value.result)
        outputFile.delete()
    }

    @Test
    fun viewModelWithHost_startCancelAndRefreshDelegateToHost() = runTest {
        val fakeHost = FakeConversionHost(ActiveConversionSnapshot.Idle)
        val hostedViewModel =
            MainViewModel(
                metadataSource = metadataSource,
                videoConverter = videoConverter,
                gallerySaver = gallerySaver,
                gplLicenseLoader = { "GPL" },
                conversionHost = fakeHost,
            )

        hostedViewModel.onVideoSelected(Uri.parse("content://media/video/12"))
        hostedViewModel.startConversion()
        assertEquals(1, fakeHost.startCount)
        assertEquals(ScreenStage.CONVERTING, hostedViewModel.uiState.value.stage)

        hostedViewModel.refreshConversionNotification()
        assertEquals(1, fakeHost.refreshCount)

        hostedViewModel.cancelConversion()
        hostedViewModel.confirmDiscard()
        assertEquals(2, fakeHost.cancelCount)
        assertEquals(ScreenStage.EDITOR, hostedViewModel.uiState.value.stage)
        assertEquals(2, fakeHost.clearTerminalCount)
    }

    private class FakeConversionHost(initial: ActiveConversionSnapshot) : ConversionHost {
        val mutableSnapshot = MutableStateFlow(initial)
        override val snapshot: StateFlow<ActiveConversionSnapshot> = mutableSnapshot.asStateFlow()

        var startCount = 0
        var cancelCount = 0
        var clearTerminalCount = 0
        var refreshCount = 0
        private var nextId = 1L

        override fun startConversion(metadata: VideoMetadata, settings: ConversionSettings) {
            startCount++
            mutableSnapshot.value =
                ActiveConversionSnapshot.Running(
                    id = nextId++,
                    metadata = metadata,
                    settings = settings,
                    progress = ConversionProgress(0, 1, ""),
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
    }
}
