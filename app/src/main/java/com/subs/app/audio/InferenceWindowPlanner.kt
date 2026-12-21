package com.subs.app.audio

/**
 * Plans fixed-size inference windows over a disk-backed PCM recording.
 *
 * Windows are expressed in source frames, not samples, so stereo and other
 * interleaved layouts remain aligned. The final window is zero-padded by the
 * caller; validFrameCount identifies how much output belongs to the source.
 */
data class InferenceWindow(
    val startFrame: Long,
    val validFrameCount: Int,
    val paddedFrameCount: Int
) {
    val totalFrameCount: Int get() = validFrameCount + paddedFrameCount
}

object InferenceWindowPlanner {
    /**
     * Creates overlapping windows that cover every source frame.
     *
     * @param sourceFrameCount number of frames in the source, not samples
     * @param windowFrames fixed model input size in frames
     * @param hopFrames distance between consecutive window starts
     */
    fun plan(
        sourceFrameCount: Long,
        windowFrames: Int,
        hopFrames: Int
    ): List<InferenceWindow> {
        require(sourceFrameCount >= 0) { "Source frame count cannot be negative" }
        require(windowFrames > 0) { "Window size must be positive" }
        require(hopFrames in 1..windowFrames) {
            "Hop must be positive and cannot exceed the window size"
        }
        if (sourceFrameCount == 0L) return emptyList()

        val windows = ArrayList<InferenceWindow>()
        var start = 0L
        while (start < sourceFrameCount) {
            val remaining = sourceFrameCount - start
            val valid = minOf(remaining, windowFrames.toLong()).toInt()
            windows += InferenceWindow(
                startFrame = start,
                validFrameCount = valid,
                paddedFrameCount = windowFrames - valid
            )
            if (start + windowFrames >= sourceFrameCount) break
            start = Math.addExact(start, hopFrames.toLong())
        }
        return windows
    }
}
