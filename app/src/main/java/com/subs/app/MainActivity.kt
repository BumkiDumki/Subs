package com.subs.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.subs.app.audio.AudioImportRepository
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        init { System.loadLibrary("subs_audio") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cleanupStalePcmCache()
        setContent { SubsApp() }
    }

    private fun cleanupStalePcmCache() {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("subs_import_") &&
                it.name.endsWith(".f32") && it.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }
}

@Composable
private fun SubsApp() {
    val context = LocalContext.current
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var decodeStatus by remember { mutableStateOf("Choose a file to begin.") }
    var isDecoding by remember { mutableStateOf(false) }
    var decodedPcmFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    val importer = remember { AudioImportRepository(context.contentResolver) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            selectedUri = uri
            selectedName = context.queryDisplayName(uri)
            decodeStatus = "File selected. Ready to decode."
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFB8C7FF),
        background = Color(0xFF101116),
        surface = Color(0xFF1B1D25)
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text("SUBS", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Local audio separation",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text("Import audio or video. Processing is designed to stay on this device.")

                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("SOURCE FILE", style = MaterialTheme.typography.labelLarge)
                        Text(selectedName ?: "No file selected")
                        Button(
                            onClick = { picker.launch(arrayOf("audio/*", "video/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (selectedUri == null) "Choose audio or video" else "Choose another file")
                        }
                        Button(
                            enabled = selectedUri != null && !isDecoding,
                            onClick = {
                                val uri = selectedUri ?: return@Button
                                isDecoding = true
                                decodeStatus = "Decoding audio locally…"
                                scope.launch {
                                    var newPcmFile: File? = null
                                    try {
                                        val pcmFile = File.createTempFile("subs_import_", ".f32", context.cacheDir)
                                        newPcmFile = pcmFile
                                        val pcm = importer.decodeToFile(uri, pcmFile)
                                        decodedPcmFile?.takeIf { it != pcm.file }?.delete()
                                        decodedPcmFile = pcm.file
                                        decodeStatus = "Decoded to disk: ${pcm.frameCount} frames · ${pcm.sampleRate} Hz · ${pcm.channelCount} channels · ${"%.2f".format(pcm.durationUs / 1_000_000.0)} s"
                                    } catch (error: Exception) {
                                        newPcmFile?.delete()
                                        decodeStatus = "Could not decode: ${error.message ?: "unsupported or invalid media"}"
                                    } finally {
                                        isDecoding = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (isDecoding) "Decoding…" else "Test audio decoding")
                        }
                        Text(
                            decodeStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFB0B3BE)
                        )
                    }
                }

                Text("OUTPUT STEMS", style = MaterialTheme.typography.labelLarge)
                StemRow("VOCALS", "Speech and spoken content")
                StemRow("SFX", "Non-speech effects and physical sounds")
                StemRow("BG", "Environment and background events")
                StemRow("EXTRA", "Other and residual content")
                Spacer(Modifier.height(4.dp))
                Text(
                    "WAV and supported compressed audio/video are decoded into disk-backed PCM in bounded chunks. Timestamp gaps are preserved where the device codec reports them. The four-way separation engine is not connected yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB0B3BE)
                )
                Text(
                    "Native engine: ${nativeEngineVersion()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF858A99)
                )
            }
        }
    }
}

@Composable
private fun StemRow(name: String, description: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFB0B3BE)
            )
        }
    }
}

private fun android.content.Context.queryDisplayName(uri: Uri): String {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && index >= 0) return cursor.getString(index)
    }
    return uri.lastPathSegment ?: "Selected media"
}

private external fun nativeEngineVersion(): String
