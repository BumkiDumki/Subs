package com.subs.app.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class TimestampFrameAlignerTest {
    @Test fun insertsGapBetweenTimestampedBuffers() {
        val aligner = TimestampFrameAligner(48_000)
        assertEquals(TimestampFrameAligner.Alignment(0, 0), aligner.align(1_000_000, 480))
        assertEquals(TimestampFrameAligner.Alignment(480, 0), aligner.align(1_020_000, 480))
    }

    @Test fun skipsFramesThatOverlapPreviousOutput() {
        val aligner = TimestampFrameAligner(48_000)
        aligner.align(0, 480)
        assertEquals(TimestampFrameAligner.Alignment(0, 240), aligner.align(5_000, 480))
    }

    @Test fun unknownTimestampAppendsSequentially() {
        val aligner = TimestampFrameAligner(16_000)
        aligner.align(0, 100)
        assertEquals(TimestampFrameAligner.Alignment(0, 0), aligner.align(-1, 50))
    }

    @Test fun validTimestampAfterUnknownOutputDoesNotDiscardSequentialFrames() {
        val aligner = TimestampFrameAligner(16_000)
        assertEquals(TimestampFrameAligner.Alignment(0, 0), aligner.align(-1, 100))
        assertEquals(TimestampFrameAligner.Alignment(0, 0), aligner.align(500_000, 100))
    }
}
