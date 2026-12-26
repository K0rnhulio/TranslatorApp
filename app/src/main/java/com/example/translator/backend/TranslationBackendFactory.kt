package com.example.translator.backend

import com.example.translator.BuildConfig
import com.example.translator.backend.gemini.GeminiLiveBackend
import com.example.translator.backend.google.GoogleCascadeBackend
import com.example.translator.backend.groq.GroqCascadeBackend
import com.example.translator.model.BackendOption

enum class TranslationBackendKind {
    GOOGLE_CASCADE,
    GEMINI_LIVE,
    GROQ_CASCADE,
}

/**
 * Single place to select or switch the active translation backend.
 */
object TranslationBackendFactory {
    val kind: TranslationBackendKind = TranslationBackendKind.GOOGLE_CASCADE

    fun create(
        listener: TranslationBackendListener,
        selected: TranslationBackendKind = kind,
    ): TranslationBackend {
        return when (selected) {
            TranslationBackendKind.GOOGLE_CASCADE ->
                GoogleCascadeBackend(
                    geminiApiKey = BuildConfig.GEMINI_API_KEY,
                    cloudTtsApiKey = BuildConfig.GOOGLE_CLOUD_TTS_KEY,
                    listener = listener,
                )
            TranslationBackendKind.GEMINI_LIVE ->
                GeminiLiveBackend(
                    apiKey = BuildConfig.GEMINI_API_KEY,
                    projectId = BuildConfig.GOOGLE_CLOUD_PROJECT,
                    listener = listener,
                )
            TranslationBackendKind.GROQ_CASCADE ->
                GroqCascadeBackend(
                    groqApiKey = BuildConfig.GROQ_API_KEY,
                    cartesiaApiKey = BuildConfig.CARTESIA_API_KEY,
                    listener = listener,
                )
        }
    }

    fun availableOptions(): List<BackendOption> {
        val hasGemini = BuildConfig.GEMINI_API_KEY.isNotBlank()
        val hasCloudTts = BuildConfig.GOOGLE_CLOUD_TTS_KEY.isNotBlank()
        val hasGroq = BuildConfig.GROQ_API_KEY.isNotBlank() &&
            BuildConfig.CARTESIA_API_KEY.isNotBlank()
        return listOf(
            BackendOption(
                kind = TranslationBackendKind.GOOGLE_CASCADE,
                title = "Google Cascade",
                subtitle = if (hasCloudTts) {
                    "Vertex AI Gemini 3.1 Flash Lite + Cloud TTS (Neural2 / Chirp 3)"
                } else {
                    "Vertex AI Gemini 3.1 Flash Lite + Gemini 3.8 Flash Lite TTS"
                },
                configured = hasGemini,
            ),
            BackendOption(
                kind = TranslationBackendKind.GEMINI_LIVE,
                title = "Gemini Live (Vertex AI)",
                subtitle = "Native audio-to-audio WebSocket (us-west1)",
                configured = hasGemini && BuildConfig.GOOGLE_CLOUD_PROJECT.isNotBlank(),
            ),
            BackendOption(
                kind = TranslationBackendKind.GROQ_CASCADE,
                title = "Groq + Cartesia",
                subtitle = "Whisper Turbo → Qwen 3.6 → Sonic 3.5",
                configured = hasGroq,
            ),
        )
    }
}
