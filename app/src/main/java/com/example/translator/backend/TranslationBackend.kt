package com.example.translator.backend

import com.example.translator.model.Speaker

/**
 * Swap point for the translation pipeline.
 *
 * v1: [GeminiLiveBackend] (native audio-to-audio).
 * Later: [com.example.translator.backend.groq.GroqCascadeBackend]
 * (Whisper Turbo → Qwen-2.5-32B → TTS) or an on-device backend.
 *
 * The session layer must depend only on this type — never on Gemini or Groq APIs.
 */
interface TranslationBackend {
    val id: String
    val isConfigured: Boolean
    val configurationHint: String
    val isReady: Boolean

    fun connect()
    fun beginUtterance(source: Speaker)
    fun sendPcm16k(pcm: ByteArray)
    fun endUtterance()
    /** Open a replacement session in the background; keep the current one until it is ready. */
    fun rotateSession() {}
    fun notifyIdle() {}
    fun disconnect()
    fun shutdown()
}

interface TranslationBackendListener {
    fun onConnecting()
    fun onReady()
    fun onInputTranscript(text: String)
    fun onOutputTranscript(text: String)
    /** Raw PCM, 16-bit little-endian mono. Sample rate is [sampleRateHz]. */
    fun onAudio(pcm: ByteArray, sampleRateHz: Int)
    fun onInterrupted()
    fun onGenerationComplete()
    fun onTurnComplete()
    fun onDisconnected(reason: String)
    fun onError(message: String)
}
