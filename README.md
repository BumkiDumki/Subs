# Subs

**Subs** (short for **Subsplitter**) is an Android-only, offline-first audio separation app.

The goal is to turn one audio or video source into four synchronized audio stems:

- **VOCALS** — speech, including muffled or overlapping speech.
- **SFX** — non-speech sound effects and physical sounds.
- **BG** — environmental and background sounds.
- **EXTRA** — other content that does not fit the first three categories.

These are semantic source categories, not frequency bands. Overlapping sources must be retained rather than forcing one category to erase another.

## Project principles

- Android phone app. No web app or cloud processing backend.
- Local processing, with no subscriptions or paid inference APIs.
- Use conventional signal processing for decoding, extraction, resampling, silence analysis, synchronization, and export.
- Use local AI only for tasks that genuinely require semantic source separation or difficult classification.
- Preserve timing and stereo information wherever the source and chosen model permit.
- Export lossless WAV or FLAC; compressed formats may be added as optional outputs.
- Do not claim that classification alone creates separated stems. A valid separator must produce source estimates, masks, or waveforms.

## Current status

Branch `foundation/android-native` is the initial Android foundation, not a working separator yet.

Implemented:
- Kotlin Android application module with Jetpack Compose.
- Android document picker for audio and video sources.
- Persisted read access to the selected document.
- Four target-stem labels in the first screen.
- C++/JNI native-engine boundary and CMake target.
- Android MediaExtractor/MediaCodec decode path for device-supported audio tracks, including audio tracks inside supported video containers; compressed output is streamed to disk-backed PCM with timestamp alignment.
- WAV reader for PCM 8/16/24/32-bit and IEEE float32.
- PCM16 WAV export and a background-thread import/export repository.
- Basic PCM and WAV round-trip unit tests.
- GitHub Actions workflow for Android unit tests and debug APK builds.

Not implemented yet:
- Chunked WAV conversion into disk-backed normalized float32 PCM.
- Direct streaming of compressed MediaCodec output into the PCM file, avoiding a full-recording float buffer.
- Timestamp-aware frame alignment for compressed streams: detected gaps are padded with silence and overlapping decoded frames are skipped.
- Bounded PCM chunk iteration and sequential file writing for later model inference.
- Optional FFmpeg fallback for formats unsupported by the Android device's codecs.
- Audio DSP pipeline.
- Neural inference or model packaging.
- Actual stem generation, playback, or export.

The UI intentionally says that separation is not connected. A file picker and decoder are not an audio separator.

## Architecture direction

| Layer | Responsibility |
|---|---|
| Kotlin + Compose | UI, file selection, job state, permissions |
| Android media/document APIs | Local source access |
| FFmpeg integration | Broad format decoding and video audio extraction |
| C++ audio core | PCM buffers, channel layout, resampling interfaces, synchronization, export support |
| Local inference runtime | Candidate model execution on-device |
| DSP post-processing | Cleanup, gain staging, reconstruction checks, export |

Android's built-in codecs are used first to avoid bundling a large native decoder unnecessarily. Device codec coverage varies, so this is not yet a promise that every MP3, MP4, AAC, WAV, or other media variant will decode on every phone. The exact inference runtime and separator are intentionally undecided. Candidate models must be tested for stem leakage, artifacts, overlap handling, runtime, memory use, model size, and license compatibility before selection.

## Build requirements

- Android Studio
- JDK 17
- Android SDK Platform 35
- Android NDK and CMake 3.22.1

Open the repository in Android Studio and allow Gradle to sync. Build the app configuration for an Android device or emulator.

## License

MIT. Third-party libraries and model weights may have separate licenses; those must be reviewed independently before distribution.
