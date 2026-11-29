// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.model.VideoMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ConversionForegroundServiceTest {

    @After
    fun tearDown() {
        ConversionSessionStore.cancelActive()
        ConversionSessionStore.clearTerminal()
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

    private fun startServiceWithSampleRequest(): ConversionForegroundService {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val metadata =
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
        val settings = ConversionSettings.defaultsFor(OutputFormat.GIF, 4_000L, hasAudio = false)
        val requestId = ConversionSessionStore.beginRequest(metadata, settings)

        val controller = Robolectric.buildService(ConversionForegroundService::class.java).create()
        val service = controller.get()
        service.onStartCommand(
            ConversionForegroundService.createStartIntent(context, requestId),
            0,
            1,
        )
        return service
    }
}
