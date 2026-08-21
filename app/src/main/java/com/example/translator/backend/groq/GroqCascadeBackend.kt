package com.example.translator.backend.groq

import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.Speaker

/**
 * Placeholder for the Groq cascade:
 *   Whisper Turbo (ASR) → Qwen-2.5-32B (translate) → Groq TTS
 *
 * Not used in v1. Enable by switching [com.example.translator.backend.TranslationBackendFactory.kind].
 * Implement [connect]/[beginUtterance]/[sendPcm16k]/[endUtterance] against Groq HTTP/WS
 * and keep emitting the same [TranslationBackendListener] events so the session layer
 * does not change.
 */
class GroqCascadeBackend(
    private val listener: TranslationBackendListener,
) : TranslationBackend {

    override val id: String = "groq-cascade"
    override val isConfigured: Boolean = false
    override val configurationHint: String =
        "Groq cascade is not enabled in v1. Switch TranslationBackendFactory.kind when ready."
    override val isReady: Boolean = false

    override fun connect() {
        listener.onError(configurationHint)
    }

    override fun beginUtterance(source: Speaker) = Unit
    override fun sendPcm16k(pcm: ByteArray) = Unit
    override fun endUtterance() = Unit
    override fun disconnect() = Unit
    override fun shutdown() = Unit
}
