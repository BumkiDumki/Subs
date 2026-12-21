package com.subs.app.audio

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the first audio track from a local content Uri using Android's codecs.
 * Video tracks are ignored. Output is normalized, interleaved float PCM.
 */
class AndroidMediaDecoder(private val resolver: ContentResolver) {
    fun decode(uri: Uri): PcmAudio {
        if (isWave(uri)) {
            val temp = copyToCache(uri)
            try {
                return WavPcm.read(temp)
            } finally {
                temp.delete()
            }
        }
        return decodeWithMediaCodec(uri)
    }

    /**
     * WAV and compressed media both end up in a disk-backed float PCM file.
     * Compressed output is appended as MediaCodec produces it, without retaining
     * the complete decoded recording in RAM. Output timestamps are used to retain
     * gaps and discard overlapping frames.
     */
    fun decodeToFile(uri: Uri, destination: File): PcmFloatFile {
        if (isWave(uri)) {
            val temp = copyToCache(uri)
            try {
                return WavPcm.readToFloatFile(temp, destination)
            } finally {
                temp.delete()
            }
        }
        return decodeMediaCodecToFile(uri, destination)
    }

    private fun decodeMediaCodecToFile(uri: Uri, destination: File): PcmFloatFile {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var writer: PcmFloatFileWriter? = null
        var completed = false
        var sourceDescriptor: ParcelFileDescriptor? = null
        try {
            sourceDescriptor = resolver.openFileDescriptor(uri, "r")
                ?: error("Cannot open selected media")
            extractor.setDataSource(sourceDescriptor.fileDescriptor)

            var audioTrack = -1
            var trackFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    trackFormat = candidate
                    break
                }
            }
            require(audioTrack >= 0 && trackFormat != null) { "No audio track was found" }
            val selectedFormat = trackFormat ?: error("Missing audio format")
            extractor.selectTrack(audioTrack)

            val mime = selectedFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Audio track has no MIME type")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(selectedFormat, null, null, 0)
            codec.start()

            var sampleRate = selectedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = selectedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioEncoding.PCM_16
            var aligner: TimestampFrameAligner? = null
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: error("Decoder returned a null input buffer")
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(
                                inputIndex, 0, sampleSize, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        val nextRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val nextChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val nextEncoding = if (Build.VERSION.SDK_INT >= 24 &&
                            format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioEncoding.PCM_16

                        if (writer != null) {
                            require(nextRate == sampleRate && nextChannels == channels &&
                                nextEncoding == pcmEncoding) {
                                "Decoder changed its PCM format mid-stream; this file cannot safely mix formats"
                            }
                        }
                        sampleRate = nextRate
                        channels = nextChannels
                        pcmEncoding = nextEncoding
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        try {
                            val buffer = codec.getOutputBuffer(outputIndex)
                            if (buffer != null && info.size > 0) {
                                require(channels in 1..8) { "Unsupported decoded channel count: $channels" }
                                val bytesPerSample = bytesPerSample(pcmEncoding)
                                val bytesPerFrame = bytesPerSample * channels
                                require(info.size % bytesPerFrame == 0) {
                                    "Decoder returned a partial PCM frame"
                                }
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val pcm = decodeBuffer(
                                    buffer.slice().order(ByteOrder.LITTLE_ENDIAN), pcmEncoding
                                )
                                if (writer == null) {
                                    writer = PcmFloatFileWriter(destination, sampleRate, channels)
                                    aligner = TimestampFrameAligner(sampleRate)
                                }
                                val frames = pcm.size / channels
                                val alignment = aligner!!.align(info.presentationTimeUs, frames)
                                if (alignment.silenceFrames > 0) {
                                    writer!!.appendSilenceFrames(alignment.silenceFrames)
                                }
                                val skipSamples = alignment.skipFrames * channels
                                if (skipSamples < pcm.size) {
                                    writer!!.append(pcm, skipSamples, pcm.size - skipSamples)
                                }
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally {
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }

            val finishedWriter = writer ?: error("The selected audio track decoded no samples")
            val result = finishedWriter.finish()
            completed = true
            return result
        } finally {
            runCatching { writer?.close() }
            if (!completed) destination.delete()
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { sourceDescriptor?.close() }
        }
    }

    private fun decodeWithMediaCodec(uri: Uri): PcmAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var sourceDescriptor: ParcelFileDescriptor? = null
        try {
            sourceDescriptor = resolver.openFileDescriptor(uri, "r")
                ?: error("Cannot open selected media")
            extractor.setDataSource(sourceDescriptor.fileDescriptor)

            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    inputFormat = candidate
                    break
                }
            }
            require(audioTrack >= 0 && inputFormat != null) { "No audio track was found" }
            val trackFormat = inputFormat ?: error("Missing audio format")
            extractor.selectTrack(audioTrack)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Audio track has no MIME type")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val output = FloatAccumulator()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioEncoding.PCM_16

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: error("Decoder returned a null input buffer")
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmEncoding = if (Build.VERSION.SDK_INT >= 24 &&
                            format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioEncoding.PCM_16
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        try {
                            val buffer = codec.getOutputBuffer(outputIndex)
                            if (buffer != null && info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                output.append(buffer.slice().order(ByteOrder.LITTLE_ENDIAN), pcmEncoding)
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally {
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }

            require(output.size() > 0) { "The selected audio track decoded no samples" }
            return PcmAudio(sampleRate, channels, output.toArray())
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { sourceDescriptor?.close() }
        }
    }

    private fun decodeBuffer(buffer: ByteBuffer, encoding: Int): FloatArray {
        val bytes = bytesPerSample(encoding)
        require(buffer.remaining() % bytes == 0) { "Decoder returned a partial PCM sample" }
        val samples = FloatArray(buffer.remaining() / bytes)
        for (index in samples.indices) {
            val value = when (encoding) {
                AudioEncoding.PCM_8 -> ((buffer.get().toInt() and 0xff) - 128) / 128f
                AudioEncoding.PCM_16 -> buffer.short / 32768f
                AudioEncoding.PCM_FLOAT -> buffer.float
                else -> error("Unsupported decoder PCM encoding: $encoding")
            }
            samples[index] = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
        }
        return samples
    }

    private fun bytesPerSample(encoding: Int): Int = when (encoding) {
        AudioEncoding.PCM_8 -> 1
        AudioEncoding.PCM_16 -> 2
        AudioEncoding.PCM_FLOAT -> 4
        else -> error("Unsupported decoder PCM encoding: $encoding")
    }

    private fun isWave(uri: Uri): Boolean =
        resolver.openInputStream(uri)?.use { input ->
            val header = ByteArray(12)
            input.read(header) == 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
        } ?: false

    private fun copyToCache(uri: Uri): File {
        val temp = File.createTempFile("subs_wav_", ".wav")
        try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            } ?: error("Cannot read selected WAV file")
            return temp
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }
}

private object AudioEncoding {
    const val PCM_16 = 2
    const val PCM_FLOAT = 4
    const val PCM_8 = 3
}

private class FloatAccumulator {
    private companion object { const val MAX_SAMPLES = 32_000_000 }
    private var values = FloatArray(16_384)
    private var count = 0

    fun size(): Int = count

    fun append(buffer: ByteBuffer, encoding: Int) {
        val bytesPerSample = when (encoding) {
            AudioEncoding.PCM_8 -> 1
            AudioEncoding.PCM_16 -> 2
            AudioEncoding.PCM_FLOAT -> 4
            else -> error("Unsupported decoder PCM encoding: $encoding")
        }
        require(buffer.remaining() % bytesPerSample == 0) {
            "Decoder returned a partial PCM sample"
        }
        val incoming = buffer.remaining() / bytesPerSample
        require(incoming <= MAX_SAMPLES - count) {
            "Audio is too long for the current in-memory decoder; streaming support is required"
        }
        ensureCapacity(count + incoming)
        while (buffer.remaining() >= bytesPerSample) {
            val sample = when (encoding) {
                AudioEncoding.PCM_8 -> ((buffer.get().toInt() and 0xff) - 128) / 128f
                AudioEncoding.PCM_16 -> buffer.short / 32768f
                else -> buffer.float
            }
            values[count++] = if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
        }
    }

    fun toArray(): FloatArray = values.copyOf(count)

    private fun ensureCapacity(required: Int) {
        if (required <= values.size) return
        var capacity = values.size
        while (capacity < required) {
            require(capacity <= Int.MAX_VALUE / 2) { "Decoded audio is too large for memory" }
            capacity *= 2
        }
        values = values.copyOf(capacity)
    }
}
