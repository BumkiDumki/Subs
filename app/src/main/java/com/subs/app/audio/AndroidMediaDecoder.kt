package com.subs.app.audio

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the first audio track from a local content Uri using Android's codecs.
 * Video tracks are ignored; this also extracts the audio track from supported MP4 files.
 *
 * Output is normalized float PCM. Android codec support depends on the device and
 * installed platform codecs. Unsupported formats should be routed to the optional
 * FFmpeg fallback added in a later milestone.
 */
class AndroidMediaDecoder(private val resolver: ContentResolver) {
    fun decode(uri: Uri): PcmAudio {
        val localCopy = copyToCache(uri)
        try {
            if (isWave(localCopy)) return WavPcm.read(localCopy)
            return decodeWithMediaCodec(uri)
        } finally {
            localCopy.delete()
        }
    }

    private fun decodeWithMediaCodec(uri: Uri): PcmAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
            } ?: error("Cannot open selected media")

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
            require(audioTrack >= 0 && inputFormat != null) { "No supported audio track was found" }
            extractor.selectTrack(audioTrack)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val output = FloatAccumulator()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioEncoding.PCM_16

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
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
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            output.append(buffer.slice().order(ByteOrder.LITTLE_ENDIAN), pcmEncoding)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            require(output.size() > 0) { "The selected audio track decoded no samples" }
            return PcmAudio(sampleRate, channels, output.toArray())
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private fun copyToCache(uri: Uri): File {
        val temp = File.createTempFile("subs_input_", ".bin")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        } ?: error("Cannot read selected file")
        return temp
    }

    private fun isWave(file: File): Boolean =
        file.inputStream().use { input ->
            val header = ByteArray(12)
            input.read(header) == 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
        }
}

private object AudioEncoding {
    const val PCM_16 = 2
    const val PCM_FLOAT = 4
    const val PCM_8 = 3
}

private class FloatAccumulator {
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
        require(buffer.remaining() % bytesPerSample == 0) { "Decoder returned a partial PCM sample" }
        val incoming = buffer.remaining() / bytesPerSample
        ensureCapacity(count + incoming)
        while (buffer.remaining() >= bytesPerSample) {
            values[count++] = when (encoding) {
                AudioEncoding.PCM_8 -> ((buffer.get().toInt() and 0xff) - 128) / 128f
                AudioEncoding.PCM_16 -> buffer.short / 32768f
                else -> buffer.float.coerceIn(-1f, 1f)
            }
        }
    }

    fun toArray(): FloatArray = values.copyOf(count)

    private fun ensureCapacity(required: Int) {
        if (required <= values.size) return
        var capacity = values.size
        while (capacity < required) capacity = (capacity * 2).coerceAtMost(Int.MAX_VALUE / 2)
        values = values.copyOf(capacity)
    }
}
