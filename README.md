# Translator

Native Android EN–VI dual-surface push-to-talk translator. The phone lies flat on the table: upper half is English (rotated 180°), lower half is Vietnamese. Hold a half, speak, release — the app transcribes, translates, and speaks the other language.

## Pipeline

1. **STT** — Groq `whisper-large-v3-turbo`
2. **Translation** — Groq `qwen/qwen3.6-27b` (Qwen 2.5 32B Instruct was decommissioned on Groq)
3. **TTS** — Cartesia Sonic 3.5 (Skylar for English, Lien for Vietnamese)

## Setup

1. Open the project in Android Studio (min SDK 34).
2. Add keys to `local.properties` (gitignored):

```
GROQ_API_KEY=gsk_...
CARTESIA_API_KEY=sk_car_...
```

3. Build and run on a device. Allow the microphone.

Do not commit API keys.

See [CODING.md](CODING.md) for architecture, audio/UI landmines, and how to change models or voices.
