package com.example.translator.backend

import com.example.translator.backend.gemini.GeminiLiveBackend
import com.example.translator.backend.google.GoogleCascadeBackend
import com.example.translator.backend.groq.GroqCascadeBackend
import com.example.translator.model.ApiKeysConfig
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
        keys: ApiKeysConfig = ApiKeysConfig.fromBuildConfig(),
    ): TranslationBackend {
        val clean = keys.trimmed()
        return when (selected) {
            TranslationBackendKind.GOOGLE_CASCADE ->
                GoogleCascadeBackend(
                    geminiApiKey = clean.geminiApiKey,
                    cloudTtsApiKey = clean.googleCloudTtsKey,
                    listener = listener,
                )
            TranslationBackendKind.GEMINI_LIVE ->
                GeminiLiveBackend(
                    apiKey = clean.geminiApiKey,
                    projectId = clean.googleCloudProject,
                    listener = listener,
                )
            TranslationBackendKind.GROQ_CASCADE ->
                GroqCascadeBackend(
                    groqApiKey = clean.groqApiKey,
                    cartesiaApiKey = clean.cartesiaApiKey,
                    listener = listener,
                )
        }
    }

    fun availableOptions(
        keys: ApiKeysConfig = ApiKeysConfig.fromBuildConfig(),
    ): List<BackendOption> {
        val clean = keys.trimmed()
        val hasCloudTts = clean.googleCloudTtsKey.isNotBlank()
        return listOf(
            BackendOption(
                kind = TranslationBackendKind.GOOGLE_CASCADE,
                title = "Google Cascade",
                subtitle = if (hasCloudTts) {
                    "Vertex AI Gemini 3.1 Flash Lite + Cloud TTS (Neural2 / Chirp 3)"
                } else {
                    "Vertex AI Gemini 3.1 Flash Lite + Gemini 3.8 Flash Lite TTS"
                },
                configured = clean.hasGoogleCascade,
            ),
            BackendOption(
                kind = TranslationBackendKind.GEMINI_LIVE,
                title = "Gemini Live (Vertex AI)",
                subtitle = "Native audio-to-audio WebSocket (us-west1)",
                configured = clean.hasGeminiLive,
            ),
            BackendOption(
                kind = TranslationBackendKind.GROQ_CASCADE,
                title = "Groq + Cartesia",
                subtitle = "Whisper Turbo → Qwen 3.6 → Sonic 3.5",
                configured = clean.hasGroqCascade,
            ),
        )
    }
}
