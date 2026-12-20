# ADR 0010: Calm Maps speaks with its own on-phone neural voice (Piper through sherpa-onnx), keeps the phone's voice as the fallback, and says less or nothing by voice level

Status: accepted, 2026-12-20
Context: Calm Maps (spec `Calm Maps/spec.md` guidance voice; terms as in GLOSSARY "Maps": Calm voice, Voice level). Builds on ADR 0003 (everything on the phone, nothing paid), ADR 0004 (`:core` / `:app`; drives in a foreground service), ADR 0007 decision 8 (`:core` builds what is said, the service says it), ADR 0008 amendment 2026-12-20 (3) (the camera chime and the spoken camera line) and ADR 0009 (Driver mode pace calls; the shared voice of its amendment).

## Context

Directions, camera lines and pace calls are spoken by Android's `TextToSpeech`, in whatever engine the phone has. On the user's Pixel 9a (GrapheneOS) that is a third-party engine (`app.marmalade.tts`) or GrapheneOS's own speech services. The user finds it robotic and asked for "a small language model, or something" to read the directions aloud: what is wanted is a natural voice, on the phone.

Constraints:

- **On the phone, free forever.** No server, no paid API, no key, no account (ADR 0003).
- **GrapheneOS.** Apps get no executable memory (a JIT can't generate code: LuaJIT had to run interpreter-only), and memory tagging (MTE) is on, so a native out-of-bounds read or write kills the process instead of passing silently. Native libraries must load from the APK: GrapheneOS can also forbid loading code from app storage.
- **Fast.** Directions are short. A line must start within about 300 ms of being due, or the turn comes first.
- **Size.** The APK is already ~112 MB (Valhalla, MapLibre, Vosk). Voice data should download on demand, like city downloads and the Vosk speech model.
- **Australian, or at least British, English** if a good free voice exists.
- **The phone's own voice stays** as the fallback, and as a choice.

The user also asked for two controls, part of the same work:

- **A choice between the phone's voice and Calm Maps' own**, remembered.
- **Voice levels instead of a plain mute:** All (everything), Important (only what matters), Off (silent).

## Options considered

| Option | Why not / why |
| --- | --- |
| Keep the system `TextToSpeech` and only tune rate and voice | Rejected as the main voice: the robotic sound is the engine itself. Kept as the fallback and as the "Phone's voice" choice. |
| A cloud voice (Google, Azure, ElevenLabs) | Rejected: paid or keyed, needs signal, sends every line off the phone. |
| A small language model that writes and speaks the line | Rejected: the words are already built by `:core` (GuidanceText, pace notes). What's missing is the sound, which is a text-to-speech model's job. An LLM adds hundreds of MB and seconds of delay for nothing. |
| **Piper voices (VITS) run by sherpa-onnx (ONNX Runtime CPU)** | **Chosen.** Natural for its size, ~60 MB a voice, and fast: 2.7–5 s lines synthesised in 42–176 ms on a desktop ARM CPU with 2 threads (real-time factor 0.03; see Decision 3). Several British English voices with open licences. sherpa-onnx ships a prebuilt Android JNI library with ONNX Runtime linked in statically; ONNX Runtime's CPU kernels are precompiled (no JIT), so it suits GrapheneOS. Apache-2.0. |
| Kokoro (82M) through sherpa-onnx | Not now: more natural still and has British voices, but 103–147 MB to download, several hundred MB of RAM beside Valhalla and MapLibre, and about ten times Piper's compute, so a short line would start late on a phone. Later candidate if Piper proves too plain. |
| Kitten TTS nano, Matcha, Pocket TTS, Supertonic | Rejected for now: US voices only, or larger and slower for directions, or too new to trust in the car. |
| sherpa-onnx **2.x** (latest, v2.0.4, 2026-12-09) | Rejected: 2.0.0 removed espeak-ng (`Remove espeak-ng and piper-phonemize`, PR 4055). Piper voices then need a word lexicon, and the only English one is US English (`lexicon-en-us.txt`). Words not in it (Woolloomooloo, Parramatta, most Australian street names) would be skipped or spelled out. |
| **sherpa-onnx v1.13.8** (2026-09-10, the last 1.x), static ONNX Runtime 1.28.2 | **Chosen.** espeak-ng is built in and reads any word by rule, in British English phonemes, as the Piper en_GB voices were trained. |
| int8 (21 MB) or fp16 versions of the voices | Rejected: int8 ran **3× slower** (RTF 0.09 vs 0.03) on the same CPU, with lower quality. fp32 it is. |
| Bundling a voice in the APK | Rejected: +60 MB for everyone, before anyone chooses it. |

No free Australian English Piper voice exists (Piper has en_GB and en_US only). British voices are the closest.

## Decision

1. **Runtime.** `libsherpa-onnx-jni.so` from sherpa-onnx **v1.13.8**, the `android-static-link-onnxruntime` build, arm64-v8a only, committed under `app/src/main/jniLibs/arm64-v8a/` as Valhalla's is.
   - Archive: `https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-v1.13.8-android-static-link-onnxruntime.tar.bz2`, SHA-256 `7583ca385ae7d981e65468455c2ea2c9f2da383921dccfc5658d0dc19d309e6f` (matches GitHub's digest).
   - The library: 24,169,352 bytes, SHA-256 `b4a53d915c19cb6d09b1cdc9a8084be54419b647aab9097ffdfb46f30c3c4dd8`. It needs only `libandroid`, `liblog`, `libm`, `libdl` and `libc` (no `libc++_shared`, so nothing clashes with Vosk or Valhalla), and its segments are 16 KB aligned.
   - The Kotlin side is sherpa-onnx's own `kotlin-api/Tts.kt` at the same tag, copied unchanged into `com.k2fsa.sherpa.onnx` (the JNI names need that package).
   - `native/sherpa-onnx/fetch.sh` repeats the download and checks both hashes.

2. **The voices: three Piper en_GB "medium" voices, 22.05 kHz, fp32**, each a sherpa-onnx `tts-models` archive. One is kept on the phone at a time.

   | Voice | Sounds like | Download | SHA-256 | Licence |
   | --- | --- | --- | --- | --- |
   | **Cori** (default) | Southern English woman, clear and calm | 67,257,412 B | `49c9a536…49fdac2b` | Public domain (LibriVox recordings) |
   | Alba | Scottish woman | 67,212,349 B | `fcd45962…63aa1a1` | CC BY 4.0 (University of Edinburgh) |
   | Northern English man | Northern English man | 67,210,490 B | `2bb2c1e7…8f12c55` | CC BY-SA 4.0 (OpenSLR 83) |

   Full hashes, URLs and credits are in `:core` `VoicePacks`. Excluded: Alan (not licensed for commercial use), Semaine (non-commercial), Jenny (bespoke licence), the multi-speaker VCTK voice (uneven speakers). The voice credit shows on the Voice screen, as CC BY asks.

3. **Speed, measured.** With sherpa-onnx 1.13.8 on a desktop ARM CPU, 2 threads: loading 290–330 ms; "In 300 metres, turn left onto Brighton Road." (3.0 s of speech) in 88–98 ms; "In 200 metres," in 42–51 ms. A phone core is slower; the margin is there. On the phone, the engine:
   - **runs on its own threads**, never the main thread: one synthesises, one plays;
   - **speaks in clauses**: a line is split at commas and colons (`:core` `SpeechText.clauses`), and the first clause plays while the rest is made, so "In 300 metres," starts almost at once;
   - **caches** recent clauses (about 64, a few MB), so repeated phrases ("In 200 metres,", "Lap closed.", pace calls) are instant;
   - **prepares the next turn prompt**: while driving, the line due at the next cue distance is predicted (`:core` `VoiceCues.nextCueDistance`) and made ahead into the cache when the engine is idle.

4. **Download on demand.** From the Voice screen, over Wi-Fi by default (on mobile data the button says so: "Download 67 MB on mobile data"). The download:
   - keeps its partial file and resumes with an HTTP `Range` request; a server that ignores the range starts it over;
   - is checked by exact size and SHA-256 before anything is unpacked; a mismatch deletes it and says "came down damaged";
   - unpacks the `.tar.bz2` (Apache Commons Compress) into a scratch folder, refusing paths that leave it, then moves it into `no_backup/voices/<voice>/`;
   - drops espeak-ng's dictionaries for other languages while unpacking (`*_dict` except `en_dict`): 18 MB → 1.7 MB, so a voice is ~62 MB on the phone. Tested to give the same speech;
   - sends `User-Agent: CalmMaps/<version> (Android)` and nothing else about the user.

5. **One seam, two engines.** `SpeechEngine` (`:app`) has two implementations: `NeuralSpeechEngine` (sherpa-onnx, `AudioTrack` in float PCM) and `SystemSpeechEngine` (the old `TextToSpeech` code). `VoiceGuide` keeps its interface (say, queue, tag, rate, stop) and owns audio focus and the navigation-guidance audio attributes, so turn prompts, pace calls, Driver mode and the spoken camera line all go through it unchanged, music still ducks, and lines still queue or cut in as ADR 0009's amendment says. Every line goes through `:core` `SpeechText.normalise` first, whichever engine speaks.

6. **Which engine** (`:core` `EngineChoice`, tested):
   - The user's choice is **Calm voice** and a voice is downloaded and not marked broken for this app version → Calm voice.
   - Otherwise, or if Calm voice fails → the phone's voice, if it starts.
   - Neither → no voice, and a **one-time note** says so ("No voice for directions on this phone…"), shown once until a voice works again. Before, the drive was silent with no warning.

7. **Failing safely.** If Calm voice fails to load or to make a line, `VoiceGuide` switches to the phone's voice and says the line there, and Calm voice is marked broken **for this app version** (`versionCode`). It isn't tried again until the app updates. A native crash (an MTE fault) kills the process before any handler runs, so a small marker file (holding the process id) is kept while Calm voice does native work (loading, making a clause) and removed after: found on a later start by another process, it counts as broken too. The Voice screen says "Couldn't start on this phone, so the phone's voice is speaking" on the Calm voice row, with **Try Calm voice again** (for the rare false alarm, such as the app being killed mid-line).

8. **Text for speech** (`:core` `SpeechText.normalise`, tested): "300 m" → "300 metres", "1 m" → "1 metre", "1.5 km" → "1.5 kilometres", "km/h" → "kilometres an hour", road types after a name ("Brighton Rd" → "Brighton Road", "Princes Hwy" → "Princes Highway"), "St"/"Mt" before a name → "Saint"/"Mount", ordinals up to 20th in words ("2nd exit" → "second exit"), "&" → "and", "%" → "percent", and characters outside the Basic Multilingual Plane (emoji in a place name) dropped. Street names in turn prompts were already spelled out by `Speech.street`; this catches everything else (stop names, camera lines).

9. **The voice choice.** The Voice screen offers "Phone's voice" and "Calm voice". Calm voice can be chosen only once a voice is downloaded; before that its row offers the download. Finishing a download chooses Calm voice. The choice is remembered. "Test voice" says "In 300 metres, turn left onto Brighton Road." with whichever is chosen.

10. **Voice levels** replace the plain mute, one setting for navigation and Driver mode, remembered across drives. The rule is `:core` `VoiceLevels`, with every line tagged by its kind (`SpokenKind`):

    | Kind | All | Important | Off |
    | --- | --- | --- | --- |
    | First instruction as the drive starts | ✓ | ✓ | – |
    | Turn prompt **close to the turn** (within about 200 m, allowing for the speech lead) | ✓ | ✓ | – |
    | Early turn heads-up (1 km, 500 m; 200 m when it isn't the last cue) | ✓ | – | – |
    | Stop reached, arrival | ✓ | ✓ | – |
    | Camera chime and spoken camera line (each still needs its own setting) | ✓ | ✓ | – |
    | Pace calls (road and course) | ✓ | ✓ | – |
    | Driver mode status ("Recording…", "Lap closed.") | ✓ | ✓ | – |

    - **"Close to the turn" is 200 m, not "the last cue".** The drive's fast-road or town cue list depends on the speed limit, which the voice part doesn't see. One distance can't disagree with it: on fast roads the 200 m prompt stays, in town both 200 m and 50 m stay. A turn is never left unannounced at Important.
    - **Roundabouts** need nothing extra: the close prompt says the exit ("At the roundabout, take the second exit"), so earlier roundabout heads-ups go with the other heads-ups.
    - **Rerouting and "no signal"** aren't spoken today, so there is no kind for them yet. When they are, they belong in Important.
    - **With pace notes on the road**, ADR 0009's merge already leaves the turn to the pace call near the turn. At Important, the heads-ups go as well, so turns are said only by the pace calls. Street names stay on the turn card.
    - **The button.** The navigation screen's and Driver mode's mute button cycles All → Important → Off, with an icon for each (full speaker, speaker with one wave, crossed speaker) and a short toast ("Voice: important only"). Off stops what is being said, and the chime. The same three choices are on the Voice screen.

11. **Where it lives.** Layers → Driving → **Voice** ("Calm voice · All", for example), opening inside the sheet as Driving data does: the voice choice, the Calm voice pick and its download, Test voice, the voice level, and the voice's credit.

## Consequences

- **The APK grows by 27 MB**: the debug APK went from 98.9 MB to 126.2 MB. That is the 24.2 MB arm64 JNI library (stored uncompressed and page-aligned) and ~3 MB of Commons Compress with the Commons IO, Lang and Codec it needs. A voice is a 67 MB download, ~62 MB on the phone.
- **espeak-ng is GPL-3.0** and is linked into the sherpa-onnx library (sherpa-onnx itself and ONNX Runtime are Apache-2.0/MIT). For an app the user builds for himself that changes nothing. If Calm Maps is ever distributed, it must be under GPL-3.0-compatible terms or move to sherpa-onnx 2.x with an external phonemiser. Licences are in `Calm Maps/android/docs/`.
- **Pinned to sherpa-onnx 1.13.8.** Fixes made only in 2.x (for example a UTF-8 over-read on truncated input, and non-BMP characters in TTS) don't reach it. The normaliser drops non-BMP characters, and Kotlin strings are always whole UTF-8, which covers both. Moving to 2.x means an external phonemiser.
- **Only the phone can confirm:** how fast lines start on the Tensor G4, how the voices sound in the car over road noise and Bluetooth, that ONNX Runtime runs under GrapheneOS's no-executable-memory rule and MTE, and how much battery a drive's synthesis costs. If Calm voice crashes, decision 7 puts the phone's voice back for that app version.
- The engine choice, the text rules, the voice levels, clause splitting, download checks and unpacking are pure `:core` code with JVM tests. The engines and the screen are thin `:app` code.
