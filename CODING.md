# Coding notes

Handoff for later changes and future LLMs. Product overview lives in `README.md`. This file explains how the code is put together, how the **Google Cloud / Google AI Ultra \$40 credit billing** works, what not to break, and where to edit.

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
- PCM never goes to disk. Capture and last-turn replay cache are in-memory only.
- Do not stream or chunk cascade TTS. Full clip then play. Chunked playback sounded cut off.
- Keep cloud inference as the primary path. On-device models regress Vietnamese quality.

## Layout of the code

```
app/src/main/java/com/example/translator/
  MainActivity.kt              portrait, keep-screen-on, hide system bars, ACTION_PROCESS_TEXT / ACTION_SEND intents
  ui/TranslatorScreen.kt       dual-surface voice PTT, live mic meter, center bar + Settings sheet
  ui/TextChatScreen.kt         upright EN-VI Zalo/chat mode with 1-tap Paste, separate per-message & per-line Copy
  ui/ContextSheet.kt           Vietnamese pronoun/situation presets, About Me, and hold-to-dictate context
  ui/ApiConfigScreen.kt        in-app on-device API key setup (private prefs excluded from cloud backup)
  session/TranslatorViewModel.kt  turn state machine, lockout, history, replay cache, text chat, context dictation, persisted settings
  backend/TextTranslationService.kt  Vertex AI gemini-3.1-flash-lite (Groq fallback) text-to-text chat translator
  backend/ContextDictationService.kt  Vertex AI / Groq speech-to-context-note dictation
  backend/TranslationBackend.kt   swap interface — ViewModel never talks to Google/Groq/Cartesia
  backend/TranslationBackendFactory.kt  default kind = GOOGLE_CASCADE (switchable at runtime & persisted)
  backend/google/GoogleCascadeBackend.kt  Vertex AI Gemini 3.1 Flash Lite (SSE overlap) → Cloud TTS Neural2 / Chirp 3 HD
  backend/gemini/GeminiLiveBackend.kt     Vertex AI Gemini Live WebSocket (us-west1) audio-to-audio
  backend/groq/GroqCascadeBackend.kt      Whisper → Qwen → Cartesia (HTTP/2 Groq, HTTP/1.1 Cartesia)
  audio/DuplexAudioEngine.kt   capture gate + ~180 ms preroll + live RMS meter
  audio/PcmAudioUtils.kt       in-memory WAV wrap/extract, RMS silence gate, leading/trailing silence trim
  audio/PcmRecorder.kt         16 kHz VOICE_COMMUNICATION, AEC/NS/AGC + live RMS amplitude callback
  audio/PcmPlayer.kt           24 kHz USAGE_VOICE_COMMUNICATION + playbackHeadPosition completion
  audio/Speakerphone.kt        MODE_IN_COMMUNICATION + builtin speaker + AudioFocusRequest
  model/Models.kt              Speaker, TurnPhase, VietnameseTone, VoiceGender, VoiceQuality, TranslationSettings, TranslatorUiState
```

Swap the compile-time default backend in `TranslationBackendFactory.kind`, or switch at runtime via the center-bar **Settings** sheet (persisted in `SharedPreferences`).

---

## Google AI Ultra / \$40 Google Cloud Credits Setup (Read Before Touching Google APIs!)

### CRITICAL: AI Studio vs. Google Cloud Billing Split
- **DO NOT point Google backends at `generativelanguage.googleapis.com` (Google AI Studio)** when the user wants to spend Google Cloud credits (such as Google AI Ultra / \$40 GCP credits).
- Google AI Studio uses a **separate Prepay wallet** and returns `HTTP 402: Your prepayment credits are depleted` even when the linked Google Cloud billing account has \$40+ in active credits.
- **Vertex AI (`aiplatform.googleapis.com`)** and **Cloud Text-to-Speech (`texttospeech.googleapis.com`)** BOTH bill directly against the linked **Google Cloud Billing account** (e.g., `BillinAccoun1`) and draw down Google Cloud credits cleanly.

### Required Google Cloud Console Configuration (Project `Translator`)
1. **Billing:** Link the Google Cloud project to the funded billing account (e.g., `BillinAccoun1`) containing the \$40 Google Cloud / Google AI Ultra credits.
2. **Enabled APIs:**
   - **Vertex AI / Agent Platform API** (`aiplatform.googleapis.com`)
   - **Cloud Text-to-Speech API** (`texttospeech.googleapis.com`)
3. **Two Separate Restricted API Keys (in gitignored `local.properties`):**
   - **`GEMINI_API_KEY` (`AQ.…` — `Vertex AI API Key`):**
     - Service-account-bound API key created in *APIs & Services → Credentials*, restricted **exclusively** to **Agent Platform API (`aiplatform.googleapis.com`)**.
     - **Org-policy gotcha:** `constraints/iam.managed.disableServiceAccountApiKeyCreation` blocks combining `Gemini API` and `Agent Platform API` on the same service-account-bound key. Always create a separate key restricted only to `Agent Platform API` instead of editing AI Studio's default `Gemini API Key`.
     - **IAM Role required:** Grant **`Vertex AI User` (`roles/aiplatform.user`, shown in Console as `Agent Platform User`)** to the bound service account in *IAM & Admin → IAM*. Allow 1–3 minutes for IAM propagation (`403 aiplatform.endpoints.predict` clears once propagated).
   - **`GOOGLE_CLOUD_TTS_KEY` (`AIza…` — `Translator Cloud TTS`):**
     - Standard GCP API key (NOT bound to a service account, NOT `AQ.`) restricted strictly to **Cloud Text-to-Speech API (`texttospeech.googleapis.com`)**.
     - Cloud TTS rejects `AQ.` keys with `401: API keys are not supported by this API`.
   - **`GOOGLE_CLOUD_PROJECT`:** Numeric Google Cloud project number (e.g., `123456789012`) required by the Vertex AI Live WebSocket model resource path.

### Verified Vertex AI Models, Endpoints & Gotchas
- **Cascade STT + MT (SSE):**
  - Endpoint: `https://aiplatform.googleapis.com/v1/publishers/google/models/gemini-3.1-flash-lite:streamGenerateContent?alt=sse` (routes to nearest region, e.g. `asia-southeast1`)
  - Auth header: `x-goog-api-key: <GEMINI_API_KEY>`
  - Config: `thinkingConfig: { thinkingLevel: "MINIMAL" }` (`thinkingBudget` returns `400` on Gemini 3.x), `responseMimeType: "application/json"`, `propertyOrdering: ["translation", "source"]`.
  - Use `gemini-3.1-flash-lite` (NOT `gemini-3.1-flash-lite-preview`, which returns `404` on Vertex AI). `gemini-3.5-flash` also works on Vertex AI (~200–400 ms slower, slightly higher accuracy).
- **Cascade TTS (Overlapped Full Clip):**
  - Endpoint: `https://texttospeech.googleapis.com/v1/text:synthesize?key=<GOOGLE_CLOUD_TTS_KEY>`
  - `audioEncoding: "LINEAR16"`, `sampleRateHertz: 24000`, `speakingRate` supported on both Neural2 and Chirp 3 HD. Strip the RIFF/WAVE header via `PcmAudioUtils.extractPcmFromWav`.
  - **Fast (default, ~150–300 ms):** `vi-VN-Neural2-A` (F), `vi-VN-Neural2-D` (M), `en-US-Neural2-F` (F), `en-US-Neural2-D` (M).
  - **HD (~650–900 ms):** `vi-VN-Chirp3-HD-Aoede` (F), `vi-VN-Chirp3-HD-Schedar` (M), `en-US-Chirp3-HD-Aoede` (F), `en-US-Chirp3-HD-Charon` (M).
  - **Automatic Fallback TTS:** Vertex AI `gemini-3.8-flash-lite-tts` (`200 OK`, ~1.5 s, 24 kHz WAV).
- **Gemini Live (Vertex AI WebSocket, ~1,000 ms real PTT latency):**
  - Endpoint: `wss://us-west1-aiplatform.googleapis.com/ws/google.cloud.aiplatform.v1beta1.LlmBidiService/BidiGenerateContent?key=<GEMINI_API_KEY>`
  - Model resource: `projects/<GOOGLE_CLOUD_PROJECT>/locations/us-west1/publishers/google/models/gemini-live-2.5-flash-native-audio`
  - Config: `thinkingConfig: { thinkingBudget: 0 }`, `automaticActivityDetection: { disabled: true }`, strict translator-only system instruction (`NEVER answer questions or converse`).
  - **Region note:** `us-west1` and `us-central1` serve `gemini-live-2.5-flash-native-audio`; `asia-southeast1` and `asia-northeast1` return `1008 not found`.
- **Testing gotcha on Windows PowerShell 5.1:** `Invoke-RestMethod` sends `Expect: 100-continue` on POST, causing Vertex AI express endpoints to return `HTTP 417`. Use Node `fetch()` or `curl` when probing from Windows (OkHttp on Android does not send `Expect: 100-continue`).

### Cost Reference (Per ~5 s Turn)
- **Gemini Live (Vertex AI):** ~\$0.0025–\$0.003 / turn (~0.25¢; audio in \$3/1M tok, audio out \$12/1M tok). Push-to-talk sends zero silence and rotates every 4 turns, so \$40 covers ~13,000–16,000 turns (~35–40 hours of continuous back-and-forth speech).
- **Google Cascade — Fast (`3.1-flash-lite` + `Neural2`):** ~\$0.0002 / turn inside Cloud TTS's 1M free chars/month (~\$0.0012 after) → \$40 covers ~150,000+ turns.
- **Google Cascade — HD (`3.1-flash-lite` + `Chirp 3 HD`):** ~\$0.002 / turn (\$30/1M TTS chars) → \$40 covers ~20,000 turns.

---

## Turn lifecycle

```
IDLE
  onPress (CAS first-touch) → updateContext → beginUtterance → start capture
RECORDING
  live RMS level drives border + mic meter bars
  onRelease → stop capture → endUtterance → PROCESSING
PROCESSING
  Cascade: trim silence → SSE streams "translation" first → emit text + fire TTS in parallel
  Live: audio already streamed while held → server returns transcript + 24 kHz PCM
  onAudio → preroll ~180 ms then play → PLAYING (also cached in RAM for Replay)
  onTurnComplete → markPlaybackComplete (unlocks quickly if no audio was produced)
PLAYING
  AudioTrack playbackHeadPosition reaches written frames + 180 ms tail margin (800 ms fallback) → IDLE, commit history (last 12)
```

Stop/Cancel button in the center bar calls `cancelActiveTurn()` to abort active OkHttp calls and flush `AudioTrack` immediately.
Replay button in the center bar replays `lastReplayPcm` from RAM at zero API cost.

## Audio landmines (Vivo X200 Ultra)

- Capture: `VOICE_COMMUNICATION`, 16 kHz 16-bit mono, ~50 ms chunks (`CHUNKS_PER_SECOND = 20`).
- Playback: `USAGE_VOICE_COMMUNICATION`, max volume. **`USAGE_MEDIA` is silent** under `MODE_IN_COMMUNICATION` on this phone.
- Speaker: `MODE_IN_COMMUNICATION` + builtin speaker + `AudioFocusRequest`. Bump `STREAM_VOICE_CALL` if it is 0. Released cleanly on `onLeaveForeground()` and `onCleared()`.
- Finish the turn on `onTurnComplete` + `playbackHeadPosition` (+ 180 ms margin, 800 ms fallback), **not** on `onGenerationComplete`.
- Mic is pre-warmed; PCM is forwarded only while the finger is down.

## UI landmines

- Full-pane PTT overlay (`pointerInput`) must be the **last child** in `ConversationPane`. `LazyColumn` steals the gesture if it is on top.
- Keep Replay / Stop / Clear / Settings controls in `CenterStatusBar` so both panes remain pure full-area blind-touch PTT.
- Only set “held / recording” if `onPress` wins the CAS. Setting held first fakes recording while locked.
- Do not add a secondary transcript line back on a pane.

## Secrets and build

`local.properties` is gitignored. Never commit keys or APKs.

```properties
GEMINI_API_KEY=AQ...
GOOGLE_CLOUD_TTS_KEY=AIza...
GOOGLE_CLOUD_PROJECT=123456789012
GROQ_API_KEY=gsk_...
CARTESIA_API_KEY=sk_car_...
```

Injected as `BuildConfig` in `app/build.gradle.kts`.

Java 17. AGP 9.3.1, Kotlin 2.3.21 with Compose compiler plugin, Compose BOM 2026.08.00.

If `java` / `adb` are missing from PATH:

- JDK: `C:\Program Files\Android\Android Studio\jbr`
- adb: `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Install on the test phone

Device: Vivo X200 Ultra, adb serial `10AF4P0FTQ002NE`.

Vivo often returns `INSTALL_FAILED_ABORTED: User rejected permissions` on USB install when the screen is locked or the Allow prompt times out. Unlock the phone and tap Allow, then:

```powershell
adb -s 10AF4P0FTQ002NE push app\build\outputs\apk\debug\app-debug.apk /data/local/tmp/translator.apk
adb -s 10AF4P0FTQ002NE shell pm install -r -t /data/local/tmp/translator.apk
adb -s 10AF4P0FTQ002NE shell am force-stop com.example.translator
adb -s 10AF4P0FTQ002NE shell am start -n com.example.translator/.MainActivity
```

Fallback: push to `/sdcard/Download/Translator.apk` and open it on the phone.

Logs: `adb logcat -s GoogleCascade GeminiLiveBackend GroqCascade PcmRecorder PcmPlayer`

## Do not regress

- Route Google backends through Vertex AI (`aiplatform.googleapis.com`) + Cloud TTS (`texttospeech.googleapis.com`), NOT AI Studio (`generativelanguage.googleapis.com`), so Google Cloud credits are used.
- Consecutive full-clip TTS for cascades (overlapping TTS launch with SSE text tail is fine because playback still waits for the full clip).
- HTTP/1.1 strictly for Cartesia (Groq and Google use HTTP/2).
- Native voice per output language.
- `USAGE_VOICE_COMMUNICATION` + `MODE_IN_COMMUNICATION`.
- PTT overlay last in the Compose tree.
- Secrets out of git.
