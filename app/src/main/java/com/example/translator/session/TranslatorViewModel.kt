package com.example.translator.session

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.translator.audio.DuplexAudioEngine
import com.example.translator.audio.Speakerphone
import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendFactory
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.ConnectionState
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.Transcripts
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.TurnPhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

class TranslatorViewModel(application: Application) : AndroidViewModel(application) {
    private val speakerphone = Speakerphone(application)
    private val backend: TranslationBackend = TranslationBackendFactory.create(BackendEvents())
    private val touchOwner = AtomicReference<Speaker?>(null)

    private val audio = DuplexAudioEngine(
        onCapture = { pcm -> backend.sendPcm16k(pcm) },
        onFirstPlayback = {
            val latency = elapsedSinceRelease()
            _state.update {
                it.copy(
                    phase = TurnPhase.PLAYING,
                    lastLatencyMs = latency ?: it.lastLatencyMs,
                )
            }
        },
        onPlaybackFinished = {
            viewModelScope.launch { finishTurn(latencyMs = _state.value.lastLatencyMs) }
        },
    )

    private val _state = MutableStateFlow(
        TranslatorUiState(hasApiKey = backend.isConfigured),
    )
    val state: StateFlow<TranslatorUiState> = _state

    private var reconnectJob: Job? = null
    private var idleFallbackJob: Job? = null
    private var reconnectAttempt = 0
    private var turnId = 0L
    private var turnsOnSession = 0
    private var releaseAtElapsed = 0L
    private var userEndedSession = false

    fun startSession() {
        if (!backend.isConfigured) {
            _state.update {
                it.copy(
                    hasApiKey = false,
                    connection = ConnectionState.ERROR,
                    connectionDetail = backend.configurationHint,
                )
            }
            return
        }
        val connection = _state.value.connection
        if (connection == ConnectionState.READY ||
            connection == ConnectionState.CONNECTING ||
            connection == ConnectionState.RECONNECTING
        ) {
            speakerphone.engage()
            audio.prewarm()
            return
        }
        userEndedSession = false
        speakerphone.engage()
        audio.prewarm()
        connect(resetAttempts = true)
    }

    fun stopSession() {
        userEndedSession = true
        reconnectJob?.cancel()
        abortTurn(resetToIdle = true)
        backend.disconnect()
        audio.release()
        speakerphone.release()
        touchOwner.set(null)
        _state.update {
            it.copy(
                connection = ConnectionState.DISCONNECTED,
                connectionDetail = "",
                phase = TurnPhase.IDLE,
                activeSpeaker = null,
            )
        }
    }

    fun onPress(side: Speaker): Boolean {
        val snapshot = _state.value
        if (snapshot.isLocked(side) || snapshot.phase != TurnPhase.IDLE) return false
        if (!backend.isReady) return false
        if (!touchOwner.compareAndSet(null, side)) return false

        releaseAtElapsed = 0L
        _state.update {
            it.copy(
                phase = TurnPhase.RECORDING,
                activeSpeaker = side,
                liveSourceText = "",
                liveTranslatedText = "",
                errorMessage = null,
            )
        }
        backend.beginUtterance(side)
        audio.startUtterance()
        return true
    }

    fun onRelease(side: Speaker) {
        val snapshot = _state.value
        val ownsTouch = touchOwner.get() == side
        if (!ownsTouch && snapshot.activeSpeaker != side) {
            touchOwner.compareAndSet(side, null)
            return
        }
        if (snapshot.phase != TurnPhase.RECORDING || snapshot.activeSpeaker != side) {
            touchOwner.compareAndSet(side, null)
            audio.stopUtterance()
            return
        }
        releaseAtElapsed = SystemClock.elapsedRealtime()
        audio.stopUtterance()
        audio.startPlayback()
        backend.endUtterance()
        touchOwner.compareAndSet(side, null)
        _state.update { it.copy(phase = TurnPhase.PROCESSING) }
        startIdleFallback()
    }

    fun clearHistory() {
        _state.update {
            it.copy(
                history = emptyList(),
                lastLatencyMs = null,
                liveSourceText = "",
                liveTranslatedText = "",
            )
        }
    }

    fun onLeaveForeground() {
        abortTurn(resetToIdle = true)
        audio.release()
        touchOwner.set(null)
    }

    fun onEnterForeground() {
        if (userEndedSession || !backend.isConfigured) return
        speakerphone.engage()
        audio.prewarm()
        if (!backend.isReady) connect(resetAttempts = true)
    }

    override fun onCleared() {
        userEndedSession = true
        reconnectJob?.cancel()
        idleFallbackJob?.cancel()
        abortTurn(resetToIdle = false)
        backend.shutdown()
        audio.release()
        speakerphone.release()
        super.onCleared()
    }

    private fun connect(resetAttempts: Boolean, abortActiveTurn: Boolean = true) {
        if (userEndedSession || !backend.isConfigured) return
        if (resetAttempts) reconnectAttempt = 0
        if (abortActiveTurn) abortTurn(resetToIdle = true)
        backend.connect()
    }

    private fun refreshSessionIfNeeded() {
        if (userEndedSession) return
        if (turnsOnSession < TURNS_PER_SESSION) return
        turnsOnSession = 0
        backend.rotateSession()
    }

    private fun scheduleReconnect() {
        if (userEndedSession || !backend.isConfigured) return
        reconnectJob?.cancel()
        val attempt = reconnectAttempt
        reconnectAttempt = (attempt + 1).coerceAtMost(6)
        val waitMs = (1_000L * (1 shl attempt)).coerceAtMost(10_000L)
        _state.update {
            it.copy(
                connection = ConnectionState.RECONNECTING,
                connectionDetail = "",
            )
        }
        reconnectJob = viewModelScope.launch {
            delay(waitMs)
            if (!userEndedSession) connect(resetAttempts = false)
        }
    }

    private inner class BackendEvents : TranslationBackendListener {
        override fun onConnecting() {
            val reconnecting = _state.value.connection == ConnectionState.RECONNECTING
            _state.update {
                it.copy(
                    connection = if (reconnecting) {
                        ConnectionState.RECONNECTING
                    } else {
                        ConnectionState.CONNECTING
                    },
                    connectionDetail = if (reconnecting) "" else "Connecting…",
                )
            }
        }

        override fun onReady() {
            reconnectAttempt = 0
            _state.update {
                it.copy(
                    connection = ConnectionState.READY,
                    connectionDetail = "Ready",
                    errorMessage = null,
                )
            }
        }

        override fun onInputTranscript(text: String) {
            _state.update {
                it.copy(liveSourceText = Transcripts.accumulate(it.liveSourceText, text))
            }
        }

        override fun onOutputTranscript(text: String) {
            _state.update {
                it.copy(liveTranslatedText = Transcripts.accumulate(it.liveTranslatedText, text))
            }
        }

        override fun onAudio(pcm: ByteArray, sampleRateHz: Int) {
            val snapshot = _state.value
            if (snapshot.phase == TurnPhase.IDLE) return
            audio.startPlayback()
            audio.play(pcm)
        }

        override fun onInterrupted() {
            audio.cancelPlayback()
            if (_state.value.phase == TurnPhase.PLAYING) {
                finishTurn(latencyMs = _state.value.lastLatencyMs)
            }
        }

        override fun onGenerationComplete() {
            audio.startPlayback()
        }

        override fun onTurnComplete() {
            audio.startPlayback()
            audio.markPlaybackComplete()
            val snapshot = _state.value
            if (snapshot.phase == TurnPhase.PROCESSING && snapshot.liveTranslatedText.isBlank()) {
                viewModelScope.launch {
                    delay(400)
                    if (_state.value.phase == TurnPhase.PROCESSING) {
                        finishTurn(latencyMs = elapsedSinceRelease())
                    }
                }
            }
        }

        override fun onDisconnected(reason: String) {
            if (userEndedSession) return
            scheduleReconnect()
        }

        override fun onError(message: String) {
            val friendly = friendlyError(message)
            val fatal = friendly.contains("API key", ignoreCase = true) ||
                friendly.contains("credits", ignoreCase = true)
            if (fatal) reconnectJob?.cancel()
            _state.update {
                it.copy(
                    errorMessage = friendly,
                    connectionDetail = friendly,
                    connection = if (fatal && it.connection != ConnectionState.READY) {
                        ConnectionState.ERROR
                    } else {
                        it.connection
                    },
                )
            }
        }
    }

    private fun finishTurn(latencyMs: Long?) {
        val snapshot = _state.value
        if (snapshot.phase == TurnPhase.IDLE && snapshot.activeSpeaker == null) return
        idleFallbackJob?.cancel()
        commitTurnIfNeeded(latencyMs)
        audio.cancelPlayback()
        _state.update {
            it.copy(
                phase = TurnPhase.IDLE,
                activeSpeaker = null,
                liveSourceText = "",
                liveTranslatedText = "",
            )
        }
        backend.notifyIdle()
        refreshSessionIfNeeded()
    }

    private fun commitTurnIfNeeded(latencyMs: Long? = _state.value.lastLatencyMs) {
        val snapshot = _state.value
        val speaker = snapshot.activeSpeaker ?: return
        val source = snapshot.liveSourceText.trim()
        val translated = snapshot.liveTranslatedText.trim()
        if (source.isEmpty() && translated.isEmpty()) return
        turnId += 1
        turnsOnSession += 1
        val turn = ConversationTurn(
            id = turnId,
            speaker = speaker,
            sourceText = source,
            translatedText = translated,
            latencyMs = latencyMs,
        )
        _state.update {
            it.copy(history = (it.history + turn).takeLast(MAX_HISTORY))
        }
    }

    private fun abortTurn(resetToIdle: Boolean) {
        idleFallbackJob?.cancel()
        audio.stopUtterance()
        audio.cancelPlayback()
        touchOwner.set(null)
        if (resetToIdle) {
            _state.update {
                it.copy(
                    phase = TurnPhase.IDLE,
                    activeSpeaker = null,
                    liveSourceText = "",
                    liveTranslatedText = "",
                )
            }
        }
    }

    private fun startIdleFallback() {
        idleFallbackJob?.cancel()
        idleFallbackJob = viewModelScope.launch {
            delay(10_000)
            if (_state.value.phase == TurnPhase.PROCESSING) {
                audio.startPlayback()
                audio.markPlaybackComplete()
            }
            delay(20_000)
            val phase = _state.value.phase
            if (phase == TurnPhase.PROCESSING || phase == TurnPhase.PLAYING) {
                finishTurn(latencyMs = elapsedSinceRelease())
            }
        }
    }

    private fun elapsedSinceRelease(): Long? {
        if (releaseAtElapsed == 0L) return null
        return (SystemClock.elapsedRealtime() - releaseAtElapsed).coerceAtLeast(0L)
    }

    private fun friendlyError(message: String): String {
        val lower = message.lowercase()
        return when {
            lower.contains("credit") || lower.contains("prepayment") || lower.contains("billing") ->
                "Gemini credits empty — add billing in AI Studio"
            lower.contains("api_key") || lower.contains("api key") || lower.contains("403") ||
                lower.contains("401") ->
                "Gemini API key rejected"
            else -> message
        }
    }

    companion object {
        private const val TURNS_PER_SESSION = 4
        private const val MAX_HISTORY = 12
    }
}
