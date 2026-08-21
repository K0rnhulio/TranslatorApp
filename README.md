# Translator

Native Android EN–VI dual-surface push-to-talk translator. The phone lies flat on the table: upper half is English (rotated 180°), lower half is Vietnamese. Hold a half, speak, release — Gemini Live translates and plays the other language.

## Setup

1. Open the project in Android Studio (min SDK 34).
2. Get a key from [Google AI Studio](https://aistudio.google.com/apikey).
3. Add it to `local.properties` (this file is gitignored):

```
GEMINI_API_KEY=your_key_here
```

4. The Google AI Studio project must have billing credits, or Gemini Live will refuse the session.
5. Build and run on a device.

Do not commit API keys.
