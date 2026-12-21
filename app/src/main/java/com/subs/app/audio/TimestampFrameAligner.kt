package com.subs.app.audio

/**
 * Aligns decoded PCM buffers to their presentation timestamps.
 *
 * The first valid timestamp becomes time zero. Gaps are represented as silence;
 * frames that overlap already-written audio are skipped. Negative/unknown
 * timestamps are appended sequentially.
 */
internal class TimestampFrameAligner(private val sampleRate: Int) {
    init { require(sampleRate > 0) }

    data class Alignment(val silenceFrames: Long, val skipFrames: Int)

    private var firstTimestampUs: Long? = null
    private var nextFrame = 0L

    fun align(presentationTimeUs: Long, bufferFrames: Int): Alignment {
        require(bufferFrames >= 0)
        val origin = firstTimestampUs
        if (presentationTimeUs < 0L) {
            nextFrame += bufferFrames
            return Alignment(0L, 0)
        }

        if (origin == null) {
            val priorFramesUs = (nextFrame.toDouble() * 1_000_000.0 / sampleRate).toLong()
            firstTimestampUs = presentationTimeUs - priorFramesUs
        }
        val base = firstTimestampUs ?: presentationTimeUs
        val deltaUs = (presentationTimeUs - base).coerceAtLeast(0L)
        val targetFrame = ((deltaUs.toDouble() * sampleRate / 1_000_000.0) + 0.5)
            .toLong()
        val silence = (targetFrame - nextFrame).coerceAtLeast(0L)
        val overlap = (nextFrame - targetFrame).coerceAtLeast(0L)
        val skip = minOf(bufferFrames.toLong(), overlap).toInt()
        val acceptedFrames = bufferFrames - skip
        nextFrame = maxOf(nextFrame, targetFrame) + acceptedFrames
        return Alignment(silence, skip)
    }
}
