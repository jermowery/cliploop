// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSamplingPlannerTest {

    @Test
    fun cfr30FpsTo12Fps_rendersTargetFramesAndSkipsIntermediates() {
        val targetTimestampsUs = GeometryUtils.computeSampleTimestampsUs(0L, 1_000L, 12)
        val planner = FrameSamplingPlanner(targetTimestampsUs)
        val renderedPts = mutableListOf<Long>()

        // 30 fps frames at 33_333 us intervals from 0 us to 1_000_000 us.
        for (frameIdx in 0..30) {
            val ptsUs = (frameIdx * 1_000_000L) / 30L
            val decision = planner.onDecodedFrame(ptsUs)
            if (decision.shouldRenderCurrent) {
                assertEquals(0, decision.repeatPreviousCount)
                assertEquals(1, decision.emitCurrentCount)
                renderedPts += ptsUs
            }
        }

        assertEquals(0, planner.onEndOfStream())
        assertTrue(planner.isComplete)
        assertEquals(targetTimestampsUs.size, planner.emittedCount)
        assertEquals(targetTimestampsUs.size, renderedPts.size)
        renderedPts.forEachIndexed { index, pts -> assertTrue(pts >= targetTimestampsUs[index]) }
    }

    @Test
    fun trimmedSparseGopWithPreRoll_skipsPreRollFramesAndEmitsClipFrames() {
        val targetTimestampsUs = GeometryUtils.computeSampleTimestampsUs(2_000L, 3_000L, 5)
        val planner = FrameSamplingPlanner(targetTimestampsUs)
        val emitted = mutableListOf<String>()

        // Decoder must decode keyframes/P-frames starting at 0 ms before reaching the 2000 ms trim.
        val sourcePtsMs =
            listOf(0L, 400L, 800L, 1_200L, 1_600L, 2_000L, 2_200L, 2_400L, 2_600L, 2_800L)
        for (ptsMs in sourcePtsMs) {
            val decision = planner.onDecodedFrame(ptsMs * 1_000L)
            repeat(decision.repeatPreviousCount) { emitted += "hold@$ptsMs" }
            if (decision.shouldRenderCurrent) {
                repeat(decision.emitCurrentCount) { emitted += "render@$ptsMs" }
            }
        }

        assertEquals(
            listOf(
                "render@2000",
                "render@2200",
                "render@2400",
                "render@2600",
                "render@2800",
            ),
            emitted,
        )
        assertTrue(planner.isComplete)
        assertEquals(0, planner.onEndOfStream())
    }

    @Test
    fun vfrStaticGap_holdsPreviousFrameThenRendersNewFrameOnArrival() {
        val targetsUs = listOf(0L, 100_000L, 200_000L, 300_000L, 400_000L, 500_000L)
        val planner = FrameSamplingPlanner(targetsUs)

        // Frame 0 covers 0 ms; a static gap until 350 ms holds frame 0 for 100/200 ms, then renders
        // at 300 ms.
        assertEquals(FrameDecision(0, true, 1), planner.onDecodedFrame(0L))
        assertEquals(FrameDecision(2, true, 1), planner.onDecodedFrame(350_000L))
        assertFalse(planner.isComplete)
        assertEquals(4, planner.emittedCount)

        // EOS before 500ms pads remaining 2 slots (400ms and 500ms).
        assertEquals(2, planner.onEndOfStream())
        assertTrue(planner.isComplete)
    }

    @Test
    fun upsampling15FpsSourceTo30FpsTarget_repeatsHeldFrameEvenly() {
        val targetsUs = (0 until 7).map { it * 33_333L } // ~30 fps
        val planner = FrameSamplingPlanner(targetsUs)

        // 15 fps source: frames at 0 us, 66_666 us, 133_333 us, 200_000 us.
        assertEquals(FrameDecision(0, true, 1), planner.onDecodedFrame(0L))
        assertEquals(FrameDecision(1, true, 1), planner.onDecodedFrame(66_666L))
        assertEquals(FrameDecision(1, true, 1), planner.onDecodedFrame(133_333L))
        assertEquals(FrameDecision(1, true, 1), planner.onDecodedFrame(200_000L))
        assertTrue(planner.isComplete)
    }

    @Test
    fun lateFirstFrame_coversSkippedInitialTargetsWithFirstRenderedFrame() {
        val targetsUs = listOf(0L, 100_000L, 200_000L, 300_000L)
        val planner = FrameSamplingPlanner(targetsUs)

        // First decoded frame starts late at 150 ms: covers 0 ms and 100 ms directly on render.
        assertEquals(FrameDecision(0, true, 2), planner.onDecodedFrame(150_000L))
        assertEquals(2, planner.emittedCount)
        assertEquals(FrameDecision(0, true, 1), planner.onDecodedFrame(200_000L))
        assertEquals(1, planner.onEndOfStream())
        assertTrue(planner.isComplete)
    }

    @Test
    fun eosWithoutRenderedFrame_returnsZero() {
        val planner = FrameSamplingPlanner(listOf(0L, 100_000L))
        assertEquals(0, planner.onEndOfStream())
        assertFalse(planner.isComplete)
    }
}
