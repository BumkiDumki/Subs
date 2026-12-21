package com.subs.app.audio

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AudioImportRepository(private val resolver: ContentResolver) {
    suspend fun decode(uri: Uri): PcmAudio = withContext(Dispatchers.IO) {
        AndroidMediaDecoder(resolver).decode(uri)
    }

    suspend fun exportWav(destination: File, audio: PcmAudio) = withContext(Dispatchers.IO) {
        WavPcm.writePcm16(destination, audio)
    }
}
