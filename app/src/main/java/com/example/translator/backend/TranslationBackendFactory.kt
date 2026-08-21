package com.example.translator.backend

import com.example.translator.BuildConfig
import com.example.translator.backend.gemini.GeminiLiveBackend

enum class TranslationBackendKind {
    GEMINI_LIVE,
    GROQ_CASCADE,
}

/**
 * Single place to change the v1 backend. Switching to Groq cascade later is
 * a one-line change here; ViewModel and UI stay untouched.
 */
object TranslationBackendFactory {
    val kind: TranslationBackendKind = TranslationBackendKind.GROQ_CASCADE

    fun create(listener: TranslationBackendListener): TranslationBackend {
        return when (kind) {
            TranslationBackendKind.GEMINI_LIVE ->
                GeminiLiveBackend(BuildConfig.GEMINI_API_KEY, listener)
            TranslationBackendKind.GROQ_CASCADE ->
                com.example.translator.backend.groq.GroqCascadeBackend(
                    BuildConfig.GROQ_API_KEY,
                    BuildConfig.CARTESIA_API_KEY,
                    listener,
                )
        }
    }
}
