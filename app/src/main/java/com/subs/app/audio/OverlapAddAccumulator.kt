package com.subs.app.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos

/**
 * Disk-backed weighted overlap-add reconstruction for one predicted stem.
 *
 * Each model window is accumulated at its original source-frame offset. A
 * positive taper reduces boundary influence, and the accumulated weights are
 * normalized when the result is written. Only scratch files and the current
 * model window are held in memory.
 */
class OverlapAddAccumulator(
    private val scratchDirectory: File,
    private val sourceSampleRate: Int,
    private val sourceChannelCount: Int,
    private val sourceFrameCount: Long
) : Closeable {
    private val sumFile: File
    private val weightFile: File
    private val sums: RandomAccessFile
    private val weights: RandomAccessFile
    private var finished = false
    private var closed = false

    init {
        require(sourceSampleRate > 0) { "Sample rate must be positive" }
        require(sourceChannelCount in 1..8) { "Unsupported channel count: $sourceChannelCount" }
        require(sourceFrameCount >= 0) { "Source frame count cannot be negative" }
        require(scratchDirectory.mkdirs() || scratchDirectory.isDirectory) {
            "Could not create scratch directory: $scratchDirectory"
        }
        sumFile = File.createTempFile("subs_ola_sum_", ".f32", scratchDirectory)
        weightFile = File.createTempFile("subs_ola_weight_", ".f32", scratchDirectory)
        sums = RandomAccessFile(sumFile, "rw")
        weights = RandomAccessFile(weightFile, "rw")
        sums.setLength(Math.multiplyExact(Math.multiplyExact(sourceFrameCount, sourceChannelCount.toLong()), 4L))
        weights.setLength(Math.multiplyExact(sourceFrameCount, 4L))
    }

    /**
     * Adds one model output window. The sample array must contain the complete
     * fixed-size model output, interleaved by channel. Padded tail frames are
     * ignored using window.validFrameCount.
     */
    fun add(window: InferenceWindow, interleavedSamples: FloatArray) {
        check(!closed && !finished) { "Accumulator is no longer writable" }
        require(window.startFrame >= 0 && window.validFrameCount >= 0 && window.paddedFrameCount >= 0) {
            "Invalid inference window"
        }
        require(window.totalFrameCount > 0) { "Inference window must contain at least one frame" }
        require(window.startFrame <= sourceFrameCount &&
            window.validFrameCount.toLong() <= sourceFrameCount - window.startFrame) {
            "Inference window extends beyond source audio"
        }
        val expectedSamples = Math.multiplyExact(window.totalFrameCount, sourceChannelCount)
        require(interleavedSamples.size == expectedSamples) {
            "Expected $expectedSamples interleaved samples, received ${interleavedSamples.size}"
        }

        for (frame in 0 until window.validFrameCount) {
            val weight = taperWeight(frame, window.totalFrameCount)
            val targetFrame = window.startFrame + frame
            weights.seek(targetFrame * 4L)
            val previousWeight = weights.readFloat()
            weights.seek(targetFrame * 4L)
            weights.writeFloat(previousWeight + weight)

            val sourceSample = frame * sourceChannelCount
            val targetSampleOffset = targetFrame * sourceChannelCount.toLong() * 4L
            sums.seek(targetSampleOffset)
            repeat(sourceChannelCount) { channel ->
                val sample = interleavedSamples[sourceSample + channel]
                val previous = sums.readFloat()
                sums.seek(targetSampleOffset + channel * 4L)
                sums.writeFloat(previous + if (sample.isFinite()) sample * weight else 0f)
            }
        }
    }

    /** Writes the normalized result as a file-backed PCM stream. */
    fun finish(destination: File): PcmFloatFile {
        check(!closed && !finished) { "Accumulator has already been finished" }
        finished = true
        val writer = PcmFloatFileWriter(destination, sourceSampleRate, sourceChannelCount)
        try {
            val chunkFrames = 4096
            val chunk = FloatArray(chunkFrames * sourceChannelCount)
            var frameOffset = 0L
            while (frameOffset < sourceFrameCount) {
                val frames = minOf(chunkFrames.toLong(), sourceFrameCount - frameOffset).toInt()
                for (frame in 0 until frames) {
                    val absoluteFrame = frameOffset + frame
                    weights.seek(absoluteFrame * 4L)
                    val weight = weights.readFloat()
                    val sampleBase = absoluteFrame * sourceChannelCount.toLong() * 4L
                    sums.seek(sampleBase)
                    for (channel in 0 until sourceChannelCount) {
                        val sum = sums.readFloat()
                        chunk[frame * sourceChannelCount + channel] =
                            if (weight > MIN_WEIGHT && sum.isFinite()) sum / weight else 0f
                    }
                }
                writer.append(chunk, 0, frames * sourceChannelCount)
                frameOffset += frames
            }
            return writer.finish()
        } catch (error: Throwable) {
            writer.close()
            destination.delete()
            throw error
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { sums.close() }
        runCatching { weights.close() }
        sumFile.delete()
        weightFile.delete()
    }

    private fun taperWeight(frame: Int, windowFrames: Int): Float {
        if (windowFrames <= 1) return 1f
        val phase = PI * (frame + 0.5) / windowFrames
        val raisedCosine = 0.5 - 0.5 * cos(2.0 * phase)
        return (MIN_TAPER + (1.0 - MIN_TAPER) * raisedCosine).toFloat()
    }

    companion object {
        private const val MIN_TAPER = 0.05
        private const val MIN_WEIGHT = 1.0e-8f
    }
}
