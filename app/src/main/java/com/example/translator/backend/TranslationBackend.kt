package com.example.translator.backend

import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.TranslationSettings

/**
 * Swap point for the translation pipeline.
 *
 * The session layer depends only on this interface — never on Google, Gemini,
 * Groq, or Cartesia APIs directly.
 */
interface TranslationBackend {
    val id: String
    val displayName: String get() = id
    val isConfigured: Boolean
    val configurationHint: String
    val isReady: Boolean

    fun connect()
    fun updateContext(history: List<ConversationTurn>, settings: TranslationSettings) {}
    fun beginUtterance(source: Speaker)
    fun sendPcm16k(pcm: ByteArray)
    fun endUtterance()
    /** Abort any in-flight utterance/network call immediately. */
    fun cancelTurn() {}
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
