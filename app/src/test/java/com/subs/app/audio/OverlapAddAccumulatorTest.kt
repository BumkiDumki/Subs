package com.subs.app.audio

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlapAddAccumulatorTest {
    @Test
    fun reconstructsConstantSignalAcrossOverlappingWindows() {
        val directory = createTempDir(prefix = "subs_ola_")
        val output = File(directory, "result.f32")
        try {
            val windows = InferenceWindowPlanner.plan(2500, 1024, 512)
            OverlapAddAccumulator(directory, 48_000, 2, 2500).use { accumulator ->
                windows.forEach { window ->
                    val samples = FloatArray(window.totalFrameCount * 2) { 0.25f }
                    accumulator.add(window, samples)
                }
                val result = accumulator.finish(output)
                assertEquals(2500L, result.frameCount)
                assertEquals(2, result.channelCount)
                result.forEachChunk(maxFrames = 333) { chunk ->
                    chunk.forEach { sample -> assertTrue(abs(sample - 0.25f) < 0.0001f) }
                }
            }
        } finally {
            output.delete()
            directory.deleteRecursively()
        }
    }

    @Test
    fun ignoresPaddedTailFramesAndPreservesStereoAlignment() {
        val directory = createTempDir(prefix = "subs_ola_tail_")
        val output = File(directory, "result.f32")
        try {
            val window = InferenceWindowPlanner.plan(3, 4, 2).single()
            OverlapAddAccumulator(directory, 16_000, 2, 3).use { accumulator ->
                accumulator.add(window, floatArrayOf(0.1f, -0.1f, 0.2f, -0.2f, 0.3f, -0.3f, 9f, 9f))
                val result = accumulator.finish(output)
                val samples = mutableListOf<Float>()
                result.forEachChunk { samples.addAll(it.toList()) }
                assertEquals(6, samples.size)
                assertTrue(abs(samples[0] - 0.1f) < 0.0001f)
                assertTrue(abs(samples[1] + 0.1f) < 0.0001f)
                assertTrue(abs(samples[4] - 0.3f) < 0.0001f)
                assertTrue(abs(samples[5] + 0.3f) < 0.0001f)
            }
        } finally {
            output.delete()
            directory.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIncorrectModelOutputSize() {
        val directory = createTempDir(prefix = "subs_ola_invalid_")
        try {
            OverlapAddAccumulator(directory, 16_000, 1, 4).use { accumulator ->
                accumulator.add(InferenceWindow(0, 4, 0), floatArrayOf(1f, 2f))
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
