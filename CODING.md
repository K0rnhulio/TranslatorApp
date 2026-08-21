# Coding notes

Handoff for later changes. Product overview lives in `README.md`. This file is how the code is put together, what not to break, and where to edit.

Package: `com.example.translator`  
Repo: https://github.com/K0rnhulio/TranslatorApp  
Branch: `main`

## Product rules

- Native Android, Kotlin, Jetpack Compose. Portrait only. minSdk 34.
- Phone lies flat on a table. Upper half is English rotated 180°. Lower half is Vietnamese.
- Consecutive push-to-talk, not overlapping speech and not always-on listening.
- Hold a half → speak → release → opposite side shows text and **speaks the full translation**.
- Mutual lockout: first-touch-wins. Other side is dead until the turn is idle again.
- Each pane shows only that speaker’s language (English half English only, Vietnamese half Vietnamese only).
- PCM never goes to disk. Capture is in-memory only.
- Do not stream or chunk TTS. Full clip then play. Chunked playback sounded cut off.
- Keep the cloud cascade as the primary path. On-device models were researched and would regress Vietnamese quality.

## Layout of the code

```
app/src/main/java/com/example/translator/
  MainActivity.kt              portrait, keep-screen-on, hide system bars
  ui/TranslatorScreen.kt       dual-surface, PTT overlay, one language per pane
  session/TranslatorViewModel.kt  turn state machine, lockout, history
  backend/TranslationBackend.kt   swap interface — ViewModel never talks to Groq/Cartesia
  backend/TranslationBackendFactory.kt  current kind = GROQ_CASCADE
  backend/groq/GroqCascadeBackend.kt    Whisper → Qwen → Cartesia
  backend/gemini/GeminiLiveBackend.kt   leftover, unused
  audio/DuplexAudioEngine.kt   capture gate + ~180 ms preroll
  audio/PcmRecorder.kt         16 kHz VOICE_COMMUNICATION, AEC/NS/AGC
  audio/PcmPlayer.kt           24 kHz USAGE_VOICE_COMMUNICATION
  audio/Speakerphone.kt        MODE_IN_COMMUNICATION + builtin speaker
  model/Models.kt              Speaker, TurnPhase, TranslatorUiState
```

Swap the live backend by changing `TranslationBackendFactory.kind` only.

## Current pipeline

Consecutive HTTPS cascade, ~1800 ms from finger-release to first audio on a typical sentence.

| Stage | Service | Model / voice |
|---|---|---|
| STT | Groq `/audio/transcriptions` | `whisper-large-v3-turbo` |
| MT | Groq `/chat/completions` | `qwen/qwen3.6-27b` with `reasoning_effort: none` |
| TTS | Cartesia `POST /tts/bytes` | Sonic 3.5, raw `pcm_s16le` 24 kHz |

TTS voices (must be native to the spoken language):

| Output language | Voice | ID |
|---|---|---|
| English | Skylar (`en-US`) | `db6b0ed5-d5d3-463d-ae85-518a07d3c2b4` |
| Vietnamese | Lien (southern `vi-VN`) | `8e8f222d-c817-4cc5-822b-8bf76ca7e98d` |

Do not reuse Skylar for Vietnamese. `language: "vi"` on an English voice produces a foreign accent.

Other Cartesia Vietnamese options if Lien is wrong: Linh `935a9060-373c-49e4-b078-f4ea6326987a`, Xia `b8cd71e3-bc14-4538-a530-d6314731c036` (southern), Minh `0e58d60a-2f1a-4252-81bd-3db6af45fb41` (male, central).

Cartesia extra:

- Header `Cartesia-Version: 2026-08-14`
- OkHttp **HTTP/1.1 only** (HTTP/2 reset on this endpoint)
- `generation_config` speed/volume `1` is already the API default

Groq extra:

- `qwen-2.5-32b` was decommissioned; do not switch back
- STT wraps PCM as WAV in memory; if language-hinted STT is empty, retry without `language`

Center-bar latency is release → first PCM play (`onFirstPlayback`). It includes STT + MT + full TTS download + ~180 ms preroll.

## Turn lifecycle

```
IDLE
  onPress (CAS first-touch) → beginUtterance → start capture
RECORDING
  onRelease → stop capture → endUtterance → PROCESSING
PROCESSING
  onInputTranscript / onOutputTranscript → live text
  onAudio → preroll ~180 ms then play → PLAYING
  onTurnComplete → markPlaybackComplete (do not finish PLAYING here)
PLAYING
  800 ms quiet after last chunk → IDLE, commit history (last 12)
```

Idle fallback: 10 s still processing → force playback complete; 20 s more → unlock.

`TURNS_PER_SESSION = 4` still rotates the Gemini session. Groq `rotateSession()` is a no-op.

## Audio landmines (Vivo X200 Ultra)

- Capture: `VOICE_COMMUNICATION`, 16 kHz 16-bit mono, ~50 ms chunks (`CHUNKS_PER_SECOND = 20`).
- Playback: `USAGE_VOICE_COMMUNICATION`, max volume. **`USAGE_MEDIA` is silent** under `MODE_IN_COMMUNICATION` on this phone.
- Speaker: `MODE_IN_COMMUNICATION` + builtin speaker. Bump `STREAM_VOICE_CALL` if it is 0.
- Finish the turn on `onTurnComplete` + 800 ms quiet, **not** on `onGenerationComplete`. Ending on generationComplete dropped remaining PCM.
- Mic is pre-warmed; PCM is forwarded only while the finger is down.

## UI landmines

- Full-pane PTT overlay (`pointerInput`) must be the **last child**. `LazyColumn` steals the gesture if it is on top.
- Only set “held / recording” if `onPress` wins the CAS. Setting held first fakes recording while locked.
- Do not add a secondary transcript line back on a pane.

## Secrets and build

`local.properties` is gitignored. Never commit keys or APKs.

```
GROQ_API_KEY=gsk_...
CARTESIA_API_KEY=sk_car_...
```

Injected as `BuildConfig` in `app/build.gradle.kts`. `GEMINI_API_KEY` is leftover for the unused Live backend.

Java 17. AGP 9.3.1, Kotlin 2.3.21 with Compose compiler plugin, Compose BOM 2026.08.00.

If `java` / `adb` are missing from PATH:

- JDK: `C:\Program Files\Android\Android Studio\jbr`
- adb: `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`

```
.\gradlew.bat assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Install on the test phone

Device: Vivo X200 Ultra, adb serial `10AF4P0FTQ002NE`.

Vivo often returns `INSTALL_FAILED_ABORTED: User rejected permissions` on USB install. Tap Allow on the phone, then:

```
adb -s 10AF4P0FTQ002NE push app\build\outputs\apk\debug\app-debug.apk /data/local/tmp/translator.apk
adb -s 10AF4P0FTQ002NE shell pm install -r -t /data/local/tmp/translator.apk
adb -s 10AF4P0FTQ002NE shell am force-stop com.example.translator
adb -s 10AF4P0FTQ002NE shell am start -n com.example.translator/.MainActivity
```

Fallback: push to `/sdcard/Download/Translator.apk` and open it on the phone.

Logs: `adb logcat -s GroqCascade PcmRecorder PcmPlayer`

## Common edits

| Change | Where |
|---|---|
| Switch backend | `TranslationBackendFactory.kind` |
| Voices / models | `GroqCascadeBackend` companion constants |
| Translation style / honorifics | `TRANSLATE_SYSTEM` in `GroqCascadeBackend` |
| Lockout / history / latency | `TranslatorViewModel` |
| Pane layout / PTT | `TranslatorScreen.kt` |
| Preroll | `DuplexAudioEngine.PREROLL_BYTES` (~180 ms) |

Unit tests in `app/src/test/.../ExampleUnitTest.kt` cover transcript accumulate, lockout, and that the factory is `GROQ_CASCADE`. Update that test if you switch backends.

## Do not regress

- Consecutive full-clip TTS (no SSE/WebSocket streaming unless the user asks and accepts choppiness).
- HTTP/1.1 for Cartesia.
- Native voice per output language.
- `USAGE_VOICE_COMMUNICATION` + `MODE_IN_COMMUNICATION`.
- PTT overlay last in the Compose tree.
- Secrets out of git.
