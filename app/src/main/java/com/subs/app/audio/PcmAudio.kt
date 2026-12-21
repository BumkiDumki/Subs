package com.subs.app.audio

/**
 * Interleaved, normalized floating-point PCM.
 *
 * Samples are laid out frame-by-frame: L, R, L, R for stereo.
 * All channels in a frame share the same timestamp.
 */
data class PcmAudio(
    val sampleRate: Int,
    val channelCount: Int,
    val samples: FloatArray
) {
    init {
        require(sampleRate > 0) { "Sample rate must be positive" }
        require(channelCount in 1..8) { "Unsupported channel count: $channelCount" }
        require(samples.size % channelCount == 0) { "PCM data ends in a partial frame" }
    }

    val frameCount: Int get() = samples.size / channelCount
    val durationUs: Long get() = frameCount.toLong() * 1_000_000L / sampleRate

    fun peak(): Float = samples.maxOfOrNull { kotlin.math.abs(it) } ?: 0f
}
