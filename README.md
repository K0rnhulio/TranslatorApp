# Translator

Native Android EN–VI dual-surface push-to-talk translator. The phone lies flat on the table: upper half is English (rotated 180°), lower half is Vietnamese. Hold a half, speak, release — the app transcribes, translates with conversation context, and speaks the other language.

## Engines (Switchable in Settings — 100% Google Cloud Billing)

All Google engines route through **Google Cloud Vertex AI** and **Cloud Text-to-Speech** so usage draws directly from **Google Cloud billing credits** (e.g., Google AI Ultra / \$40 GCP credits) instead of a separate AI Studio prepay wallet.

1. **Google Cascade (Default — Full-Clip, ~1.5–1.9 s)**
   - **STT + Translation:** Vertex AI `gemini-3.1-flash-lite` via SSE (`streamGenerateContent?alt=sse`) with silence trimming, last-6-turns conversation history, and `"translation"` streamed first.
   - **TTS (Overlapped Full Clip, 24 kHz PCM):** Launches in parallel the moment `"translation"` finishes streaming — **Fast (`Neural2`, ~150–300 ms, 1M chars/mo free)** or **HD (`Chirp 3 HD`, ~650–900 ms)** selectable in Settings, with automatic fallback to Vertex AI `gemini-3.8-flash-lite-tts`.
2. **Gemini Live (Vertex AI — Native Audio-to-Audio, ~1,000 ms)**
   - Persistent WebSocket (`us-west1`, `gemini-live-2.5-flash-native-audio`, `thinkingBudget: 0`). Streams audio while holding the pane for ~1 s release-to-audio latency and rotates sessions every 4 turns.
3. **Groq + Cartesia (Optional)**
   - `whisper-large-v3-turbo` → `qwen/qwen3.6-27b` → Cartesia Sonic 3.5 (with conversation history and Whisper hallucination filtering).

## Tabletop & Zalo Chat Controls

- **Full-pane Push-to-Talk (Voice Mode):** Hold anywhere on your half; live mic level bars confirm voice capture. Top-right `Context` pill sets who you're talking to, situation, persistent *About me* profile, or voice-dictated context.
- **Zalo / Text Chat Mode (`Chat` icon in center bar):** Upright EN ↔ VI chat thread for copy-pasting Vietnamese Zalo messages and typing English replies with full conversation context. Every message card has its own separate **Copy VI** / **Copy EN** buttons, selectable partial text, **Copy by line** for multi-line messages, and a 1-tap **Paste & Translate** button.
- **Android System Integration:** Highlight text in Zalo (or any app) → choose **`Translate (EN↔VI)`** (`ACTION_PROCESS_TEXT`) or use Android **Share** (`ACTION_SEND`) to jump straight into Text Chat Mode and translate immediately.
- **In-app API Key Setup:** Configure or override keys on-device anytime via **Settings (`Tune`) → `API Keys`** (stored privately in `translator_api_keys`, excluded from cloud backup, with automatic fallback to `local.properties`).
- **Center Bar:** Connection dot, release-to-audio latency, **Replay Last** (instant RAM playback, zero API cost), **Stop/Cancel**, **Clear History**, **Text Chat**, and **Settings** (`Tune` icon).

## Setup

1. Open the project in Android Studio (min SDK 34).
2. Enable **Vertex AI / Agent Platform API** (`aiplatform.googleapis.com`) and **Cloud Text-to-Speech API** (`texttospeech.googleapis.com`) on a Google Cloud project linked to your billing account (e.g., Google AI Ultra / \$40 GCP credits).
3. Add keys to `local.properties` (gitignored — never commit keys):

```properties
# Service-account-bound Vertex AI API key (restricted to Agent Platform API, SA has roles/aiplatform.user)
GEMINI_API_KEY=AQ...
# Standard GCP API key restricted to Cloud Text-to-Speech API
GOOGLE_CLOUD_TTS_KEY=AIza...
# Numeric Google Cloud project number (for Vertex AI Gemini Live WebSocket)
GOOGLE_CLOUD_PROJECT=123456789012

# Optional if using the Groq + Cartesia backend:
GROQ_API_KEY=gsk_...
CARTESIA_API_KEY=sk_car_...
```

4. Build and run on a device. Allow the microphone.

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

See [CODING.md](CODING.md) for the complete architecture, Google Cloud / \$40 credit setup notes for future LLMs, cost math, and Vivo X200 Ultra audio/UI landmines.
