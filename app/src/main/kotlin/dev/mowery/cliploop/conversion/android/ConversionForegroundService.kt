// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.mowery.cliploop.MainActivity
import dev.mowery.cliploop.R
import dev.mowery.cliploop.conversion.util.ConversionEtaEstimator
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.OutputFormat
import dev.mowery.cliploop.ui.UiText
import dev.mowery.cliploop.ui.formatRemainingTime
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that executes local video conversions so Android does not freeze or terminate
 * active encoding while the user switches apps.
 */
class ConversionForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val videoConverter: VideoConverter by lazy { AndroidVideoConverter(applicationContext) }

    private var lastNotificationUpdateMs = 0L
    private var lastNotifiedPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                ConversionSessionStore.cancelActive()
                stopForegroundAndSelf(startId)
            }
            ACTION_REFRESH_NOTIFICATION -> {
                val running =
                    ConversionSessionStore.snapshot.value as? ActiveConversionSnapshot.Running
                if (running != null) {
                    notifyIfPermitted(
                        NOTIFICATION_ID_PROGRESS,
                        buildProgressNotification(running.settings.format, running.progress),
                    )
                } else {
                    stopForegroundAndSelf(startId)
                }
            }
            else -> handleStartConversion(intent, startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        ConversionSessionStore.cancelActive()
        stopForegroundAndSelf(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ConversionSessionStore.cancelActive()
        stopForegroundAndSelf(startId)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleStartConversion(intent: Intent?, startId: Int) {
        val requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, -1L) ?: -1L
        val request = if (requestId > 0L) ConversionSessionStore.claimRequest(requestId) else null
        val initialFormat = request?.settings?.format ?: OutputFormat.GIF
        promoteToForeground(initialFormat, ConversionProgress(0, 1, ""))
        if (request == null) {
            stopForegroundAndSelf(startId)
            return
        }

        clearCompletionNotification(this)
        lastNotificationUpdateMs = SystemClock.elapsedRealtime()
        lastNotifiedPercent = 0

        val job = serviceScope.launch {
            runConversion(request, startId)
        }
        ConversionSessionStore.attachJob(request.id, job)
    }

    private suspend fun runConversion(request: PendingConversionRequest, startId: Int) {
        val etaEstimator = ConversionEtaEstimator()
        try {
            runCatchingStageError(onFailure = { markFailed(request.id, it) }) {
                val result =
                    videoConverter.convert(request.metadata, request.settings) { progress ->
                        val remainingMs =
                            etaEstimator.update(
                                currentFrame = progress.currentFrame,
                                totalFrames = progress.totalFrames,
                                elapsedRealtimeMs = SystemClock.elapsedRealtime(),
                            )
                        val enriched = progress.copy(estimatedRemainingMs = remainingMs)
                        ConversionSessionStore.updateProgress(request.id, enriched)
                        maybeUpdateProgressNotification(request.settings.format, enriched)
                    }
                ConversionSessionStore.markCompleted(request.id, result)
                if (!ConversionSessionStore.isAppInForeground) {
                    notifyIfPermitted(
                        NOTIFICATION_ID_COMPLETE,
                        buildCompletionNotification(request.settings.format),
                    )
                }
            }
        } catch (_: CancellationException) {
            ConversionSessionStore.markCancelled(request.id)
        } finally {
            ConversionSessionStore.clearJob(request.id)
            stopForegroundAndSelf(startId)
        }
    }

    private fun markFailed(requestId: Long, message: String?) {
        ConversionSessionStore.markFailed(
            requestId,
            UiText.fromMessageOrResource(message, R.string.error_conversion_failed),
        )
    }

    private fun promoteToForeground(format: OutputFormat, progress: ConversionProgress) {
        // Call Framework Service.startForeground directly (API 29+); androidx.core's ServiceCompat
        // 1.18.0 masks with 0x40000FFF, which zeroes out FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING.
        startForeground(
            NOTIFICATION_ID_PROGRESS,
            buildProgressNotification(format, progress),
            foregroundServiceType(),
        )
    }

    private fun stopForegroundAndSelf(startId: Int) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun foregroundServiceType(): Int =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }

    private fun maybeUpdateProgressNotification(
        format: OutputFormat,
        progress: ConversionProgress,
    ) {
        val pct = (progress.fraction * 100).roundToInt().coerceIn(0, 100)
        val now = SystemClock.elapsedRealtime()
        val throttled = now - lastNotificationUpdateMs < PROGRESS_INTERVAL_MS
        if (throttled && (pct == lastNotifiedPercent || pct < 100)) {
            return
        }
        lastNotificationUpdateMs = now
        lastNotifiedPercent = pct
        notifyIfPermitted(NOTIFICATION_ID_PROGRESS, buildProgressNotification(format, progress))
    }

    private fun notifyIfPermitted(notificationId: Int, notification: Notification) {
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(this).notify(notificationId, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val channel =
            NotificationChannelCompat.Builder(
                    CHANNEL_ID,
                    NotificationManagerCompat.IMPORTANCE_LOW,
                )
                .setName(getString(R.string.notification_channel_conversion_name))
                .setDescription(getString(R.string.notification_channel_conversion_description))
                .build()
        NotificationManagerCompat.from(this).createNotificationChannel(channel)
    }

    private fun buildProgressNotification(
        format: OutputFormat,
        progress: ConversionProgress,
    ): Notification {
        val pct = (progress.fraction * 100).roundToInt().coerceIn(0, 100)
        val statusText =
            progress.statusText.ifBlank { getString(R.string.progress_preparing_frames) }
        val remainingMs = progress.estimatedRemainingMs
        val contentText =
            if (remainingMs != null) {
                getString(
                    R.string.converting_progress_status_with_eta,
                    pct,
                    formatRemainingTime(resources, remainingMs),
                    statusText,
                )
            } else {
                getString(R.string.converting_progress_status, pct, statusText)
            }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.converting_to_format, format.displayName))
            .setContentText(contentText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, pct, pct == 0)
            .setContentIntent(createLaunchActivityIntent())
            .addAction(0, getString(R.string.action_cancel), createCancelPendingIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun buildCompletionNotification(format: OutputFormat): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.result_ready_title, format.displayName))
            .setContentText(
                getString(R.string.notification_conversion_complete_body, format.displayName)
            )
            .setAutoCancel(true)
            .setContentIntent(createLaunchActivityIntent())
            .build()

    private fun createLaunchActivityIntent(): PendingIntent {
        val launchIntent =
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createCancelPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this,
            1,
            createCancelIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val CHANNEL_ID = "conversion_progress"
        private const val NOTIFICATION_ID_PROGRESS = 1001
        private const val NOTIFICATION_ID_COMPLETE = 1002
        private const val PROGRESS_INTERVAL_MS = 350L
        private const val EXTRA_REQUEST_ID = "dev.mowery.cliploop.extra.REQUEST_ID"
        private const val ACTION_START = "dev.mowery.cliploop.action.START_CONVERSION"
        private const val ACTION_CANCEL = "dev.mowery.cliploop.action.CANCEL_CONVERSION"
        private const val ACTION_REFRESH_NOTIFICATION =
            "dev.mowery.cliploop.action.REFRESH_NOTIFICATION"

        fun createStartIntent(context: Context, requestId: Long): Intent =
            Intent(context, ConversionForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_REQUEST_ID, requestId)
            }

        fun createCancelIntent(context: Context): Intent =
            Intent(context, ConversionForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }

        fun createRefreshIntent(context: Context): Intent =
            Intent(context, ConversionForegroundService::class.java).apply {
                action = ACTION_REFRESH_NOTIFICATION
            }

        fun clearCompletionNotification(context: Context) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_COMPLETE)
        }
    }
}
