package com.subs.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * File-backed normalized float PCM. The file contains interleaved IEEE-754 float32
 * samples in little-endian order, without a container header.
 *
 * This is the storage primitive for streaming decode and model inference. Callers
 * should process bounded chunks rather than materializing the complete recording.
 */
data class PcmFloatFile(
    val file: File,
    val sampleRate: Int,
    val channelCount: Int,
    val frameCount: Long
) {
    init {
        require(sampleRate > 0) { "Sample rate must be positive" }
        require(channelCount in 1..8) { "Unsupported channel count: $channelCount" }
        require(frameCount >= 0) { "Frame count cannot be negative" }
        require(file.isFile) { "PCM backing file does not exist" }
        require(file.length() == frameCount * channelCount.toLong() * BYTES_PER_SAMPLE) {
            "PCM backing file size does not match its metadata"
        }
    }

    val durationUs: Long get() = frameCount * 1_000_000L / sampleRate
    val sampleCount: Long get() = frameCount * channelCount

    /**
     * Visits the file in bounded chunks. Each chunk contains whole interleaved frames.
     * The returned arrays are independent and may be retained by the callback.
     */
    fun forEachChunk(maxFrames: Int = DEFAULT_CHUNK_FRAMES, action: (FloatArray) -> Unit) {
        require(maxFrames > 0) { "Chunk size must be positive" }
        BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES).use { input ->
            var framesRemaining = frameCount
            while (framesRemaining > 0) {
                val frames = minOf(framesRemaining, maxFrames.toLong()).toInt()
                val sampleCount = frames * channelCount
                val bytes = ByteArray(sampleCount * BYTES_PER_SAMPLE)
                var offset = 0
                while (offset < bytes.size) {
                    val count = input.read(bytes, offset, bytes.size - offset)
                    check(count >= 0) { "Unexpected end of PCM backing file" }
                    offset += count
                }
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val samples = FloatArray(sampleCount)
                for (index in samples.indices) {
                    val value = buffer.float
                    samples[index] = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
                }
                action(samples)
                framesRemaining -= frames
            }
        }
    }

    companion object {
        const val DEFAULT_CHUNK_FRAMES = 16_384
        internal const val BYTES_PER_SAMPLE = 4
        internal const val IO_BUFFER_BYTES = 64 * 1024
    }
}

/** Sequential writer for PcmFloatFile. Close it before opening the resulting file. */
class PcmFloatFileWriter(
    private val destination: File,
    val sampleRate: Int,
    val channelCount: Int
) : Closeable {
    private lateinit var output: BufferedOutputStream
    private var framesWritten = 0L
    private var closed = false

    val frameCountWritten: Long get() = framesWritten

    init {
        require(sampleRate > 0) { "Sample rate must be positive" }
        require(channelCount in 1..8) { "Unsupported channel count: $channelCount" }
        destination.parentFile?.mkdirs()
        output = BufferedOutputStream(FileOutputStream(destination), PcmFloatFile.IO_BUFFER_BYTES)
    }

    fun append(interleavedSamples: FloatArray, offset: Int = 0, length: Int = interleavedSamples.size - offset) {
        check(!closed) { "PCM writer is already closed" }
        require(offset >= 0 && length >= 0 && offset <= interleavedSamples.size - length) {
            "Invalid sample range"
        }
        require(length % channelCount == 0) { "PCM chunk ends in a partial frame" }

        val bytes = ByteBuffer.allocate(minOf(length, 16_384) * PcmFloatFile.BYTES_PER_SAMPLE)
            .order(ByteOrder.LITTLE_ENDIAN)
        var index = offset
        val end = offset + length
        while (index < end) {
            bytes.clear()
            val count = minOf(bytes.capacity() / PcmFloatFile.BYTES_PER_SAMPLE, end - index)
            repeat(count) {
                val value = interleavedSamples[index++]
                bytes.putFloat(if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f)
            }
            output.write(bytes.array(), 0, count * PcmFloatFile.BYTES_PER_SAMPLE)
        }
        framesWritten += length.toLong() / channelCount
    }

    /** Appends silent whole frames without allocating an audio-sized buffer. */
    fun appendSilenceFrames(frameCount: Long) {
        check(!closed) { "PCM writer is already closed" }
        require(frameCount >= 0) { "Silence frame count cannot be negative" }
        val chunkFrames = maxOf(1, 16_384 / channelCount)
        val silence = FloatArray(chunkFrames * channelCount)
        var remaining = frameCount
        while (remaining > 0) {
            val frames = minOf(remaining, chunkFrames.toLong()).toInt()
            append(silence, 0, frames * channelCount)
            remaining -= frames
        }
    }

    fun finish(): PcmFloatFile {
        close()
        return PcmFloatFile(destination, sampleRate, channelCount, framesWritten)
    }

    override fun close() {
        if (!closed) {
            closed = true
            output.close()
        }
    }
}
