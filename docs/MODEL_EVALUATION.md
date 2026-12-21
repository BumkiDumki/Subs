# Model evaluation plan

Status: research shortlist only. No separator has been selected or integrated. The application must remain useful offline after any model files have been installed locally.

## Required output contract

The product target is four synchronized, overlapping semantic stems:

- **VOCALS**: speech and spoken dialogue.
- **SFX**: non-speech foreground effects and physical sounds.
- **BG**: environmental ambience and background sound beds.
- **EXTRA**: source content not represented by the other three categories.

A model that emits dialogue, music and effects does not automatically satisfy this contract. In particular, music is not interchangeable with environmental BG, and a residual waveform is not automatically a meaningful EXTRA stem. We must not silently rename model outputs to make the architecture look finished.

## Shortlist

| Candidate | Published task and outputs | Mobile / packaging evidence | Current assessment |
|---|---|---|---|
| [DBS-TIGER-DnR](https://huggingface.co/JusperLee/DBS-TIGER-DnR) | DnR v2: music, SFX, speech. 1.0M parameters. Published SI-SDR: music 7.78 dB, speech 15.90 dB, SFX 6.70 dB over 973 test tracks. | 4.1 MB Safetensors checkpoint. Official inference uses 44.1 kHz mono, 6 s windows / 3 s hop. No verified ONNX or LiteRT deployment artifact identified yet. | **High-priority benchmark candidate.** Small and directly relevant to dialogue/effects, but needs export work and does not provide environmental BG. |
| [TIGER-DnR ONNX int8](https://huggingface.co/audiojs/tiger-dnr) | Dialogue, music, effects. | Published ONNX graph is 7.32 MB; one 12 s mono 44.1 kHz segment per inference, with 4 s segment spacing. Apache-2.0 model card. | **Practical deployment baseline.** Already exported and quantized, but older DnR training version and same three-category mismatch. |
| [DBS-BSRNN-DnR](https://huggingface.co/JusperLee/DBS-BSRNN-DnR) | Music, SFX, speech. 4.7M parameters. Published SI-SDR: music 6.48 dB, speech 15.01 dB, SFX 5.73 dB over 973 test tracks. | 18.9 MB Safetensors checkpoint. Official recipe uses 44.1 kHz mono, 3 s windows / 1.5 s hop. No verified mobile export identified yet. | **Comparison candidate.** Larger than DBS-TIGER and lower reported DnR scores, but its shorter window may affect latency and memory. |
| [Google Research FUSS baseline](https://github.com/google-research/sound-separation) | Universal sound separation research and a domestic-environment sound separation baseline; variable source counts and sound-event mixtures. | Public research implementation; no verified maintained Android-ready model package found. Repository is archived. | **BG research reference**, not a deployment pick. |

### Explicit exclusions / cautions

- AudioSep is not part of the core shortlist. Its text-query design conflicts with the chosen fixed-category pipeline and was already rejected as the core approach.
- Music-removal, karaoke, and voice-isolation models are not full semantic separators. They may be useful as narrow experiments, but cannot be presented as generating all four target stems.
- A classifier or sound-event detector alone cannot generate separated audio.
- Do not define EXTRA as simply mixture minus VOCALS minus SFX minus BG until reconstruction, leakage, and semantic quality are measured. The residual may contain music, ambience, and separator errors.

## Benchmark protocol

Use the same local test clips for every candidate. Keep original stereo masters for listening and compare mono inference only as a controlled baseline, since the published DnR models expect mono input.

Test scenes:
1. Dialogue over quiet room tone.
2. Dialogue over music.
3. Dialogue overlapping another speaker.
4. Speech with laughter, breaths, and other vocalizations.
5. Foreground impacts, footsteps, doors, machinery, and vehicle sounds.
6. Continuous outdoor ambience with intermittent foreground events.
7. Music mixed with environmental ambience and effects.
8. Dense cinematic/game audio with several simultaneous sources.

Record:
- SI-SDR / SDR where isolated references exist.
- Per-stem leakage and missing-source energy.
- Mixture reconstruction error and timing drift.
- Listening ratings for speech intelligibility, transient preservation, ambience continuity, and audible artifacts.
- Real-time factor, peak RAM, model load time, CPU/GPU delegate, thermal throttling, battery draw, and model file size on actual Android devices.
- Stereo handling and whether downmixing destroys useful spatial information.
- License and attribution for code, weights, and training data.

Published benchmark numbers are useful for screening, not proof of performance on our target taxonomy or on a budget Android phone. Run the same clips and measure the actual app pipeline before choosing.

## Decision gates

1. Verify the model's input/output tensor contract and exact preprocessing.
2. Export DBS-TIGER to ONNX or LiteRT and compare its output numerically against the official PyTorch implementation.
3. Run TIGER int8 as a known-good mobile packaging baseline.
4. Benchmark both on representative clips and a real Android device.
5. Investigate a separate environment/background source model or a defensible multi-source approach for BG.
6. Define EXTRA only after the other stems have been evaluated for overlap, leakage, and reconstruction.

No model is selected until these gates are passed.
