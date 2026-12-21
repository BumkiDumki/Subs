package com.subs.app.audio

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavPcmTest {
    @Test fun writesAndReadsPcm16Wave() {
        val file = File.createTempFile("subs_test_", ".wav")
        try {
            val source = PcmAudio(
                sampleRate = 48_000,
                channelCount = 2,
                samples = floatArrayOf(-1f, 1f, -0.5f, 0.5f, 0f, 0.25f)
            )
            WavPcm.writePcm16(file, source)
            val decoded = WavPcm.read(file)
            assertEquals(source.sampleRate, decoded.sampleRate)
            assertEquals(source.channelCount, decoded.channelCount)
            assertEquals(source.frameCount, decoded.frameCount)
            assertTrue(kotlin.math.abs(decoded.samples[0] + 1f) < 0.0001f)
            assertTrue(kotlin.math.abs(decoded.samples[1] - 1f) < 0.0001f)
            assertTrue(kotlin.math.abs(decoded.samples[2] + 0.5f) < 0.0001f)
        } finally {
            file.delete()
        }
    }

    @Test fun streamsWaveIntoFileBackedPcmWithoutChangingSamples() {
        val wav = File.createTempFile("subs_stream_", ".wav")
        val pcmFile = File.createTempFile("subs_stream_", ".f32")
        try {
            val source = PcmAudio(
                sampleRate = 44_100,
                channelCount = 2,
                samples = FloatArray(40_000) { index -> ((index % 101) - 50) / 50f }
            )
            WavPcm.writePcm16(wav, source)
            val streamed = WavPcm.readToFloatFile(wav, pcmFile)
            assertEquals(source.sampleRate, streamed.sampleRate)
            assertEquals(source.channelCount, streamed.channelCount)
            assertEquals(source.frameCount.toLong(), streamed.frameCount)
            var index = 0
            streamed.forEachChunk(maxFrames = 257) { chunk ->
                for (sample in chunk) {
                    val expected = source.samples[index].coerceIn(-1f, 1f)
                    assertTrue(kotlin.math.abs(sample - expected) < 0.0001f)
                    index++
                }
            }
            assertEquals(source.samples.size, index)
        } finally {
            wav.delete()
            pcmFile.delete()
        }
    }

}
