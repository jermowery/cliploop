// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Executes a suspending stage [block] and funnels expected recoverable media/I/O failures into
 * [onFailure] while always rethrowing coroutine [CancellationException].
 */
internal suspend inline fun runCatchingStageError(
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
