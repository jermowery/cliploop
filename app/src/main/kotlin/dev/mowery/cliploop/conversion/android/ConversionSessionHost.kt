// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.content.Context
import androidx.core.content.ContextCompat
import dev.mowery.cliploop.R
import dev.mowery.cliploop.model.ConversionProgress
import dev.mowery.cliploop.model.ConversionResult
import dev.mowery.cliploop.model.ConversionSettings
import dev.mowery.cliploop.model.VideoMetadata
import dev.mowery.cliploop.ui.UiText
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Snapshot of an in-flight or recently finished background conversion. */
sealed interface ActiveConversionSnapshot {
    data object Idle : ActiveConversionSnapshot

    data class Running(
        val id: Long,
        val metadata: VideoMetadata,
        val settings: ConversionSettings,
        val progress: ConversionProgress,
    ) : ActiveConversionSnapshot

    data class Completed(
        val id: Long,
        val metadata: VideoMetadata,
        val settings: ConversionSettings,
        val result: ConversionResult,
    ) : ActiveConversionSnapshot

    data class Cancelled(
        val id: Long,
        val metadata: VideoMetadata,
        val settings: ConversionSettings,
    ) : ActiveConversionSnapshot

    data class Failed(
        val id: Long,
        val metadata: VideoMetadata,
        val settings: ConversionSettings,
        val message: UiText,
    ) : ActiveConversionSnapshot
}

/** Coordinates starting, observing, cancelling, and clearing a background conversion. */
interface ConversionHost {
    val snapshot: StateFlow<ActiveConversionSnapshot>

    fun startConversion(metadata: VideoMetadata, settings: ConversionSettings)

    fun cancelConversion()

    fun clearTerminal()

    fun refreshNotification()
}

internal data class PendingConversionRequest(
    val id: Long,
    val metadata: VideoMetadata,
    val settings: ConversionSettings,
)

/**
 * Process-scoped holder synchronizing [ConversionForegroundService] execution state with any active
 * [dev.mowery.cliploop.ui.MainViewModel] across Activity recreation.
 */
object ConversionSessionStore {
    private val lock = Any()
    private val appInForeground = AtomicBoolean(false)
    private var nextRequestId = 0L
    private var activeJob: Job? = null
    private var pendingRequest: PendingConversionRequest? = null

    private val _snapshot =
        MutableStateFlow<ActiveConversionSnapshot>(ActiveConversionSnapshot.Idle)
    val snapshot: StateFlow<ActiveConversionSnapshot> = _snapshot.asStateFlow()

    var isAppInForeground: Boolean
        get() = appInForeground.get()
        set(value) {
            appInForeground.set(value)
        }

    internal fun beginRequest(metadata: VideoMetadata, settings: ConversionSettings): Long {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
            val id = ++nextRequestId
            pendingRequest = PendingConversionRequest(id, metadata, settings)
            _snapshot.value =
                ActiveConversionSnapshot.Running(
                    id = id,
                    metadata = metadata,
                    settings = settings,
                    progress = ConversionProgress(0, 1, ""),
                )
            return id
        }
    }

    internal fun claimRequest(id: Long): PendingConversionRequest? =
        synchronized(lock) {
            val request = pendingRequest?.takeIf { it.id == id }
            if (request != null) {
                pendingRequest = null
            }
            val current = _snapshot.value
            if (
                request != null && current is ActiveConversionSnapshot.Running && current.id == id
            ) {
                request
            } else {
                null
            }
        }

    internal fun attachJob(id: Long, job: Job) {
        val shouldCancel =
            synchronized(lock) {
                val current = _snapshot.value
                if (current is ActiveConversionSnapshot.Running && current.id == id) {
                    activeJob = job
                    false
                } else {
                    true
                }
            }
        if (shouldCancel) {
            job.cancel()
        }
    }

    internal fun clearJob(id: Long) {
        synchronized(lock) {
            val current = _snapshot.value
            if (current !is ActiveConversionSnapshot.Running || current.id == id) {
                activeJob = null
            }
        }
    }

    internal fun updateProgress(id: Long, progress: ConversionProgress) {
        synchronized(lock) {
            val current = _snapshot.value
            if (current is ActiveConversionSnapshot.Running && current.id == id) {
                _snapshot.value = current.copy(progress = progress)
            }
        }
    }

    internal fun markCompleted(id: Long, result: ConversionResult) {
        synchronized(lock) {
            val current = _snapshot.value
            if (current is ActiveConversionSnapshot.Running && current.id == id) {
                _snapshot.value =
                    ActiveConversionSnapshot.Completed(
                        id = id,
                        metadata = current.metadata,
                        settings = current.settings,
                        result = result,
                    )
                activeJob = null
            }
        }
    }

    internal fun markCancelled(id: Long) {
        synchronized(lock) {
            val current = _snapshot.value
            if (current is ActiveConversionSnapshot.Running && current.id == id) {
                _snapshot.value =
                    ActiveConversionSnapshot.Cancelled(
                        id = id,
                        metadata = current.metadata,
                        settings = current.settings,
                    )
                activeJob = null
            }
        }
    }

    internal fun markFailed(id: Long, message: UiText) {
        synchronized(lock) {
            val current = _snapshot.value
            if (current is ActiveConversionSnapshot.Running && current.id == id) {
                _snapshot.value =
                    ActiveConversionSnapshot.Failed(
                        id = id,
                        metadata = current.metadata,
                        settings = current.settings,
                        message = message,
                    )
                activeJob = null
            }
        }
    }

    internal fun cancelActive(): Boolean {
        synchronized(lock) {
            val current = _snapshot.value as? ActiveConversionSnapshot.Running ?: return false
            if (pendingRequest?.id == current.id) {
                pendingRequest = null
            }
            activeJob?.cancel()
            activeJob = null
            _snapshot.value =
                ActiveConversionSnapshot.Cancelled(
                    id = current.id,
                    metadata = current.metadata,
                    settings = current.settings,
                )
            return true
        }
    }

    internal fun clearTerminal() {
        synchronized(lock) {
            if (_snapshot.value !is ActiveConversionSnapshot.Running) {
                pendingRequest = null
                _snapshot.value = ActiveConversionSnapshot.Idle
            }
        }
    }
}

/** [ConversionHost] backed by [ConversionForegroundService] and [ConversionSessionStore]. */
class ServiceConversionHost(context: Context) : ConversionHost {
    private val appContext = context.applicationContext

    override val snapshot: StateFlow<ActiveConversionSnapshot> = ConversionSessionStore.snapshot

    override fun startConversion(metadata: VideoMetadata, settings: ConversionSettings) {
        val requestId = ConversionSessionStore.beginRequest(metadata, settings)
        val intent = ConversionForegroundService.createStartIntent(appContext, requestId)
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: IllegalStateException) {
            ConversionSessionStore.markFailed(
                requestId,
                UiText.fromMessageOrResource(e.message, R.string.error_conversion_failed),
            )
        } catch (e: SecurityException) {
            ConversionSessionStore.markFailed(
                requestId,
                UiText.fromMessageOrResource(e.message, R.string.error_conversion_failed),
            )
        }
    }

    override fun cancelConversion() {
        ConversionSessionStore.cancelActive()
    }

    override fun clearTerminal() {
        ConversionSessionStore.clearTerminal()
    }

    override fun refreshNotification() {
        if (ConversionSessionStore.snapshot.value !is ActiveConversionSnapshot.Running) return
        try {
            appContext.startService(ConversionForegroundService.createRefreshIntent(appContext))
        } catch (_: IllegalStateException) {
            // Best-effort refresh while conversion service is shutting down.
        } catch (_: SecurityException) {
            // Best-effort refresh when service cannot be signaled.
        }
    }
}
