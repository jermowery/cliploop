// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversionEtaEstimatorTest {

    @Test
    fun beforeFirstCompletedFrame_returnsNull() {
        val estimator = ConversionEtaEstimator()

        assertNull(estimator.update(currentFrame = 0, totalFrames = 10, elapsedRealtimeMs = 1_000L))
    }

    @Test
    fun firstCompletedFrameOnly_anchorsWithoutReturningEstimate() {
        val estimator = ConversionEtaEstimator()

        val initialEstimate =
            estimator.update(currentFrame = 1, totalFrames = 10, elapsedRealtimeMs = 1_500L)

        assertNull(initialEstimate)
    }

    @Test
    fun afterTwoFramesPastAnchor_estimatesRemainingFromSteadyStateRate() {
        val estimator = ConversionEtaEstimator()
        // Initial decoder setup took 2_000 ms before frame 1 finished; steady rate is 250 ms/frame.
        assertNull(estimator.update(currentFrame = 1, totalFrames = 10, elapsedRealtimeMs = 2_000L))

        val etaAfterOneStep =
            estimator.update(currentFrame = 2, totalFrames = 10, elapsedRealtimeMs = 2_250L)
        assertNull(etaAfterOneStep)

        val etaAfterTwoSteps =
            estimator.update(currentFrame = 3, totalFrames = 10, elapsedRealtimeMs = 2_500L)
        // 500 ms for 2 frames = 250 ms/frame; 7 frames remaining = 1_750 ms.
        assertEquals(1_750L, etaAfterTwoSteps)
    }

    @Test
    fun afterOneSlowFramePastAnchor_estimatesRemainingImmediately() {
        val estimator = ConversionEtaEstimator()
        assertNull(estimator.update(currentFrame = 1, totalFrames = 5, elapsedRealtimeMs = 1_000L))

        val eta = estimator.update(currentFrame = 2, totalFrames = 5, elapsedRealtimeMs = 1_600L)

        // 600 ms for 1 frame; 3 frames remaining = 1_800 ms.
        assertEquals(1_800L, eta)
    }

    @Test
    fun atFinalFrameOrBeyond_returnsNull() {
        val estimator = ConversionEtaEstimator()
        assertNull(estimator.update(currentFrame = 1, totalFrames = 4, elapsedRealtimeMs = 1_000L))
        assertEquals(
            100L,
            estimator.update(currentFrame = 3, totalFrames = 4, elapsedRealtimeMs = 1_200L),
        )

        assertNull(estimator.update(currentFrame = 4, totalFrames = 4, elapsedRealtimeMs = 1_300L))
        assertNull(estimator.update(currentFrame = 5, totalFrames = 4, elapsedRealtimeMs = 1_400L))
    }

    @Test
    fun whenFrameDoesNotAdvance_returnsNull() {
        val estimator = ConversionEtaEstimator()
        assertNull(estimator.update(currentFrame = 1, totalFrames = 10, elapsedRealtimeMs = 1_000L))

        val repeated =
            estimator.update(currentFrame = 1, totalFrames = 10, elapsedRealtimeMs = 1_600L)

        assertNull(repeated)
    }
}
