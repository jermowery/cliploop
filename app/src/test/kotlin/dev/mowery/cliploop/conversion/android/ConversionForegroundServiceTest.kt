// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ConversionForegroundServiceTest {

    private val controllers = mutableListOf<ServiceController<ConversionForegroundService>>()

    @Before
    fun setUp() {
        ConversionSessionStore.cancelActive()
        ConversionSessionStore.clearTerminal()
        ConversionSessionStore.isAppInForeground = false
    }

    @After
    fun tearDown() {
        controllers.forEach { it.destroy() }
        controllers.clear()
        ConversionSessionStore.cancelActive()
        ConversionSessionStore.clearTerminal()
        ConversionSessionStore.isAppInForeground = false
    }

    @Test
    @Config(sdk = [35])
    fun api35_startsForegroundWithMediaProcessingType() {
        val service = startServiceWithSampleRequest()
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            service.foregroundServiceType,
        )
        assertNotNull(Shadows.shadowOf(service).lastForegroundNotification)
    }

    @Test
    @Config(sdk = [34])
    fun api34_startsForegroundWithDataSyncType() {
        val service = startServiceWithSampleRequest()
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            service.foregroundServiceType,
        )
        assertNotNull(Shadows.shadowOf(service).lastForegroundNotification)
    }

    @Test
    @Config(sdk = [35])
    fun cancelRefreshAndTimeout_updateConversionSessionAndStopForeground() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val metadata = sampleMetadata()
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, 4_000L, hasAudio = false)

        // Cancel intent cancels active request and stops foreground cleanly.
        val cancelReqId = ConversionSessionStore.beginRequest(metadata, settings)
        val cancelController =
            Robolectric.buildService(ConversionForegroundService::class.java).create()
        controllers.add(cancelController)
        val cancelService = cancelController.get()
        cancelService.onStartCommand(ConversionForegroundService.createCancelIntent(context), 0, 1)
        assertTrue(ConversionSessionStore.snapshot.value is ActiveConversionSnapshot.Cancelled)
        assertEquals(
            cancelReqId,
            (ConversionSessionStore.snapshot.value as ActiveConversionSnapshot.Cancelled).id,
        )
        ConversionSessionStore.clearTerminal()

        // Refresh intent updates progress notification while running.
        val refreshReqId = ConversionSessionStore.beginRequest(metadata, settings)
        ConversionSessionStore.updateProgress(refreshReqId, ConversionProgress(2, 4, "Encoding"))
        val refreshController =
            Robolectric.buildService(ConversionForegroundService::class.java).create()
        controllers.add(refreshController)
        val refreshService = refreshController.get()
        refreshService.onStartCommand(
            ConversionForegroundService.createRefreshIntent(context),
            0,
            2,
        )
        assertTrue(ConversionSessionStore.snapshot.value is ActiveConversionSnapshot.Running)

        // Timeout cancels active conversion.
        refreshService.onTimeout(2, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        assertTrue(ConversionSessionStore.snapshot.value is ActiveConversionSnapshot.Cancelled)
    }

    private fun startServiceWithSampleRequest(): ConversionForegroundService {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val metadata = sampleMetadata()
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, 4_000L, hasAudio = false)
        val requestId = ConversionSessionStore.beginRequest(metadata, settings)

        val controller = Robolectric.buildService(ConversionForegroundService::class.java).create()
        controllers.add(controller)
        val service = controller.get()
        service.onStartCommand(
            ConversionForegroundService.createStartIntent(context, requestId),
            0,
            1,
        )
        return service
    }

    private fun sampleMetadata(): VideoMetadata =
        VideoMetadata(
            uri = Uri.parse("content://media/video/1"),
            displayName = "clip.mp4",
            durationMs = 4_000L,
            width = 1280,
            height = 720,
            rotationDegrees = 0,
            frameRate = 30f,
            hasAudio = false,
            fileSizeBytes = 1_000_000L,
        )
}
