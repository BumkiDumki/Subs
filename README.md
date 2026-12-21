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

Not implemented yet:
- Media decoding or MP4 audio extraction.
- Audio DSP pipeline.
- Neural inference or model packaging.
- Actual stem generation, playback, or export.

The UI intentionally says that processing is not connected. A file picker is not an audio engine.

## Architecture direction

| Layer | Responsibility |
|---|---|
| Kotlin + Compose | UI, file selection, job state, permissions |
| Android media/document APIs | Local source access |
| FFmpeg integration | Broad format decoding and video audio extraction |
| C++ audio core | PCM buffers, channel layout, resampling interfaces, synchronization, export support |
| Local inference runtime | Candidate model execution on-device |
| DSP post-processing | Cleanup, gain staging, reconstruction checks, export |

The exact inference runtime and separator are intentionally undecided. Candidate models must be tested for stem leakage, artifacts, overlap handling, runtime, memory use, model size, and license compatibility before selection.

## Build requirements

- Android Studio
- JDK 17
- Android SDK Platform 35
- Android NDK and CMake 3.22.1

Open the repository in Android Studio and allow Gradle to sync. Build the app configuration for an Android device or emulator.

## License

MIT. Third-party libraries and model weights may have separate licenses; those must be reviewed independently before distribution.
