package com.subs.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InferenceWindowPlannerTest {
    @Test
    fun emptySourceProducesNoWindows() {
        assertTrue(InferenceWindowPlanner.plan(0, 1024, 512).isEmpty())
    }

    @Test
    fun shortSourceProducesOnePaddedWindow() {
        val windows = InferenceWindowPlanner.plan(300, 1024, 512)
        assertEquals(1, windows.size)
        assertEquals(InferenceWindow(0, 300, 724), windows.single())
    }

    @Test
    fun exactWindowNeedsNoPadding() {
        val windows = InferenceWindowPlanner.plan(1024, 1024, 512)
        assertEquals(listOf(InferenceWindow(0, 1024, 0)), windows)
    }

    @Test
    fun overlappingWindowsCoverSourceAndPadOnlyTheTail() {
        val windows = InferenceWindowPlanner.plan(2500, 1024, 512)
        assertEquals(listOf(0L, 512L, 1024L, 1536L), windows.map { it.startFrame })
        assertEquals(964, windows.last().validFrameCount)
        assertEquals(60, windows.last().paddedFrameCount)
        assertEquals(1024, windows.last().totalFrameCount)
        assertEquals(2500L, windows.last().startFrame + windows.last().validFrameCount)
    }

    @Test
    fun hopEqualToWindowProducesContiguousWindows() {
        val windows = InferenceWindowPlanner.plan(2500, 1000, 1000)
        assertEquals(listOf(0L, 1000L, 2000L), windows.map { it.startFrame })
        assertEquals(500, windows.last().paddedFrameCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsHopLargerThanWindowBecauseItWouldLeaveGaps() {
        InferenceWindowPlanner.plan(5000, 1024, 2048)
    }
}
