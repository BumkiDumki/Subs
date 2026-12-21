package com.subs.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmAudioTest {
    @Test fun calculatesFramesAndDuration() {
        val audio = PcmAudio(48_000, 2, FloatArray(48_000 * 2))
        assertEquals(48_000, audio.frameCount)
        assertEquals(1_000_000L, audio.durationUs)
    }

    @Test fun peakIsAbsolute() {
        val audio = PcmAudio(44_100, 1, floatArrayOf(-0.8f, 0.25f, 0.5f))
        assertTrue(kotlin.math.abs(audio.peak() - 0.8f) < 0.0001f)
    }
}
