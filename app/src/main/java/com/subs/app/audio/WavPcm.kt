package com.subs.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal RIFF/WAVE reader and PCM16 writer.
 * Reader supports integer PCM 8/16/24/32-bit and IEEE float32.
 * Compressed WAV codecs and unusual WAVE_FORMAT_EXTENSIBLE layouts are rejected explicitly.
 */
object WavPcm {
    private const val MAX_IN_MEMORY_SAMPLES = 32_000_000L
    fun read(file: File): PcmAudio {
        RandomAccessFile(file, "r").use { raf ->
            require(readFourCc(raf) == "RIFF") { "Not a RIFF file" }
            readU32(raf) // RIFF size
            require(readFourCc(raf) == "WAVE") { "Not a WAVE file" }

            var format: Int? = null
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L

            while (raf.filePointer + 8 <= raf.length()) {
                val chunkId = readFourCc(raf)
                val chunkSize = readU32(raf)
                val chunkStart = raf.filePointer
                when (chunkId) {
                    "fmt " -> {
                        require(chunkSize >= 16) { "Invalid WAV format chunk" }
                        format = readU16(raf)
                        channels = readU16(raf)
                        sampleRate = readU32(raf).toInt()
                        readU32(raf) // byte rate
                        readU16(raf) // block align
                        bitsPerSample = readU16(raf)
                    }
                    "data" -> {
                        dataOffset = chunkStart
                        dataSize = chunkSize
                    }
                }
                val next = chunkStart + chunkSize + (chunkSize and 1L)
                if (next > raf.length()) break
                raf.seek(next)
                if (format != null && dataOffset >= 0) break
            }

            require(format == 1 || format == 3) { "Only uncompressed PCM and IEEE float WAV are supported" }
            require(channels in 1..8 && sampleRate > 0) { "Invalid WAV channel or sample rate" }
            require(dataOffset >= 0 && dataSize > 0) { "WAV has no audio data" }
            require(bitsPerSample in setOf(8, 16, 24, 32)) { "Unsupported WAV bit depth: $bitsPerSample" }
            require(!(format == 3 && bitsPerSample != 32)) { "Only float32 WAV is supported" }

            val bytesPerSample = bitsPerSample / 8
            val sampleCount = dataSize / bytesPerSample
            require(sampleCount <= MAX_IN_MEMORY_SAMPLES) {
                "WAV is too long for the current in-memory decoder; streaming support is required"
            }
            val count = sampleCount.toInt()
            require(count % channels == 0) { "WAV data ends in a partial audio frame" }
            val raw = ByteArray(count * bytesPerSample)
            raf.seek(dataOffset)
            raf.readFully(raw)
            val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val output = FloatArray(count)

            for (i in output.indices) {
                output[i] = when {
                    format == 3 -> input.float.coerceIn(-1f, 1f)
                    bitsPerSample == 8 -> ((input.get().toInt() and 0xff) - 128) / 128f
                    bitsPerSample == 16 -> input.short / 32768f
                    bitsPerSample == 24 -> {
                        val b0 = input.get().toInt() and 0xff
                        val b1 = input.get().toInt() and 0xff
                        val b2 = input.get().toInt()
                        val value = (b2 shl 16) or (b1 shl 8) or b0
                        (if (value and 0x800000 != 0) value or -0x1000000 else value) / 8388608f
                    }
                    else -> (input.int.toDouble() / 2147483648.0).toFloat()
                }
            }
            return PcmAudio(sampleRate, channels, output)
        }
    }


    /**
     * Converts uncompressed WAV data to a file-backed float PCM stream.
     * Only a small sample window is held in memory at a time.
     */
    fun readToFloatFile(source: File, destination: File): PcmFloatFile {
        RandomAccessFile(source, "r").use { raf ->
            require(readFourCc(raf) == "RIFF") { "Not a RIFF file" }
            readU32(raf)
            require(readFourCc(raf) == "WAVE") { "Not a WAVE file" }

            var format: Int? = null
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L

            while (raf.filePointer + 8 <= raf.length()) {
                val chunkId = readFourCc(raf)
                val chunkSize = readU32(raf)
                val chunkStart = raf.filePointer
                if (chunkId == "fmt ") {
                    require(chunkSize >= 16) { "Invalid WAV format chunk" }
                    format = readU16(raf)
                    channels = readU16(raf)
                    sampleRate = readU32(raf).toInt()
                    readU32(raf)
                    readU16(raf)
                    bitsPerSample = readU16(raf)
                } else if (chunkId == "data") {
                    dataOffset = chunkStart
                    dataSize = chunkSize
                }
                val next = chunkStart + chunkSize + (chunkSize and 1L)
                if (next > raf.length()) break
                raf.seek(next)
                if (format != null && dataOffset >= 0) break
            }

            val encoding = format
            require(encoding == 1 || encoding == 3) { "Only uncompressed PCM and IEEE float WAV are supported" }
            require(channels in 1..8 && sampleRate > 0) { "Invalid WAV channel or sample rate" }
            require(dataOffset >= 0 && dataSize > 0) { "WAV has no audio data" }
            require(bitsPerSample in setOf(8, 16, 24, 32)) { "Unsupported WAV bit depth: $bitsPerSample" }
            require(!(encoding == 3 && bitsPerSample != 32)) { "Only float32 WAV is supported" }

            val bytesPerSample = bitsPerSample / 8
            require(dataSize % (bytesPerSample.toLong() * channels) == 0L) {
                "WAV data ends in a partial audio frame"
            }
            raf.seek(dataOffset)
            val writer = PcmFloatFileWriter(destination, sampleRate, channels)
            try {
                val samplesPerChunk = 16_384 - (16_384 % channels)
                val raw = ByteArray(samplesPerChunk * bytesPerSample)
                while (raf.filePointer < dataOffset + dataSize) {
                    val remainingSamples = (dataOffset + dataSize - raf.filePointer) / bytesPerSample
                    val count = minOf(samplesPerChunk.toLong(), remainingSamples).toInt()
                    val byteCount = count * bytesPerSample
                    raf.readFully(raw, 0, byteCount)
                    val input = ByteBuffer.wrap(raw, 0, byteCount).order(ByteOrder.LITTLE_ENDIAN)
                    val samples = FloatArray(count)
                    for (i in samples.indices) {
                        val sample = when {
                            encoding == 3 -> input.float
                            bitsPerSample == 8 -> ((input.get().toInt() and 0xff) - 128) / 128f
                            bitsPerSample == 16 -> input.short / 32768f
                            bitsPerSample == 24 -> {
                                val b0 = input.get().toInt() and 0xff
                                val b1 = input.get().toInt() and 0xff
                                val b2 = input.get().toInt()
                                val value = (b2 shl 16) or (b1 shl 8) or b0
                                (if (value and 0x800000 != 0) value or -0x1000000 else value) / 8388608f
                            }
                            else -> (input.int.toDouble() / 2147483648.0).toFloat()
                        }
                        samples[i] = if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
                    }
                    writer.append(samples)
                }
                return writer.finish()
            } catch (error: Throwable) {
                writer.close()
                destination.delete()
                throw error
            }
        }
    }

    fun writePcm16(file: File, audio: PcmAudio) {
        val dataBytes = audio.samples.size.toLong() * 2L
        require(dataBytes <= 0xffff_ffffL - 36L) { "WAV exceeds the RIFF size limit" }
        file.parentFile?.mkdirs()
        BufferedOutputStream(FileOutputStream(file)).use { out ->
            fun writeAscii(value: String) = out.write(value.toByteArray(Charsets.US_ASCII))
            fun writeU16(value: Int) {
                out.write(value and 0xff)
                out.write((value ushr 8) and 0xff)
            }
            fun writeU32(value: Long) {
                repeat(4) { shift -> out.write(((value ushr (8 * shift)) and 0xff).toInt()) }
            }

            writeAscii("RIFF"); writeU32(36L + dataBytes); writeAscii("WAVE")
            writeAscii("fmt "); writeU32(16); writeU16(1); writeU16(audio.channelCount)
            writeU32(audio.sampleRate.toLong())
            writeU32(audio.sampleRate.toLong() * audio.channelCount * 2L)
            writeU16(audio.channelCount * 2); writeU16(16)
            writeAscii("data"); writeU32(dataBytes)
            for (sample in audio.samples) {
                val clipped = sample.coerceIn(-1f, 1f)
                val value = if (clipped <= -1f) -32768 else (clipped * 32767f).toInt()
                writeU16(value and 0xffff)
            }
        }
    }

    private fun readFourCc(raf: RandomAccessFile): String {
        val bytes = ByteArray(4); raf.readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }
    private fun readU16(raf: RandomAccessFile): Int =
        raf.readUnsignedByte() or (raf.readUnsignedByte() shl 8)
    private fun readU32(raf: RandomAccessFile): Long =
        (raf.readUnsignedByte().toLong()) or
        (raf.readUnsignedByte().toLong() shl 8) or
        (raf.readUnsignedByte().toLong() shl 16) or
        (raf.readUnsignedByte().toLong() shl 24)
}
