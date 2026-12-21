package com.subs.app.audio

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmFloatFileTest {
    @Test fun writesAndReadsBoundedInterleavedChunks() {
        val file = File.createTempFile("subs_pcm_", ".f32")
        try {
            val writer = PcmFloatFileWriter(file, 48_000, 2)
            writer.append(floatArrayOf(-1f, 1f, -0.5f, 0.5f))
            writer.append(floatArrayOf(0.25f, -0.25f, 0f, 0.75f))
            val pcm = writer.finish()

            assertEquals(4L, pcm.frameCount)
            assertEquals(83L, pcm.durationUs)
            val chunks = mutableListOf<FloatArray>()
            pcm.forEachChunk(maxFrames = 2) { chunks += it }
            assertEquals(2, chunks.size)
            assertTrue(kotlin.math.abs(chunks[0][0] + 1f) < 0.000001f)
            assertTrue(kotlin.math.abs(chunks[1][3] - 0.75f) < 0.000001f)
        } finally {
            file.delete()
        }
    }

    @Test fun sanitizesNonFiniteAndOutOfRangeSamples() {
        val file = File.createTempFile("subs_pcm_", ".f32")
        try {
            val writer = PcmFloatFileWriter(file, 16_000, 1)
            writer.append(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, 2f, -2f))
            val pcm = writer.finish()
            var actual = emptyList<Float>()
            pcm.forEachChunk { actual = it.toList() }
            assertEquals(listOf(0f, 0f, 1f, -1f), actual)
        } finally {
            file.delete()
        }
    }

    @Test fun appendsSilenceInWholeFrames() {
        val file = File.createTempFile("subs_pcm_silence_", ".f32")
        try {
            val writer = PcmFloatFileWriter(file, 48_000, 2)
            writer.append(floatArrayOf(0.5f, -0.5f))
            writer.appendSilenceFrames(3)
            val pcm = writer.finish()
            assertEquals(4L, pcm.frameCount)
            val samples = mutableListOf<Float>()
            pcm.forEachChunk { samples.addAll(it.toList()) }
            assertEquals(listOf(0.5f, -0.5f, 0f, 0f, 0f, 0f, 0f, 0f), samples)
        } finally {
            file.delete()
        }
    }
}
