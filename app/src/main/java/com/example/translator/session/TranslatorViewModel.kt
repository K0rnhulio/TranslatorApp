package com.example.translator.session

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.translator.audio.DuplexAudioEngine
import com.example.translator.audio.Speakerphone
import com.example.translator.backend.ContextDictationService
import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendFactory
import com.example.translator.backend.TranslationBackendKind
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.ApiKeysConfig
import com.example.translator.model.ConnectionState
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Interlocutor
import com.example.translator.model.SituationPreset
import com.example.translator.model.Speaker
import com.example.translator.model.Transcripts
import com.example.translator.model.TranslationSettings
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.TurnPhase
import com.example.translator.model.VietnameseTone
import com.example.translator.model.VoiceGender
import com.example.translator.model.VoiceQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TranslatorViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyPrefs = application.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
    private val speakerphone = Speakerphone(application)
    private val touchOwner = AtomicReference<Speaker?>(null)
    private val receivedAudioThisTurn = AtomicBoolean(false)

    // In-memory only replay cache (never touches disk)
    private val replayLock = Any()
    private val currentTurnAudio = ByteArrayOutputStream()
    @Volatile private var lastReplayPcm: ByteArray? = null
    @Volatile private var lastReplaySpeaker: Speaker? = null
    @Volatile private var replaying = false

    // In-memory only context dictation capture
    private val dictationService = ContextDictationService()
    private val dictationLock = Any()
    private val dictationPcm = ByteArrayOutputStream()
    private val dictationSeq = AtomicInteger(0)
    @Volatile private var dictatingContext = false
    private var dictationJob: Job? = null

    private val buildConfigKeys: ApiKeysConfig = ApiKeysConfig.fromBuildConfig()
    private var savedApiKeys: ApiKeysConfig = loadSavedApiKeys()
    private var effectiveApiKeys: ApiKeysConfig = ApiKeysConfig.resolve(savedApiKeys, buildConfigKeys)
    private var selectedKind: TranslationBackendKind = loadInitialBackendKind(effectiveApiKeys)
    private var currentSettings: TranslationSettings = loadSettings()
    private var backend: TranslationBackend =
        TranslationBackendFactory.create(BackendEvents(), selectedKind, effectiveApiKeys)

    private val audio = DuplexAudioEngine(
        onCapture = { pcm ->
            if (dictatingContext) {
                synchronized(dictationLock) { dictationPcm.write(pcm) }
            } else {
                backend.sendPcm16k(pcm)
            }
        },
        onCaptureLevel = { level ->
            _state.update {
                if (it.phase == TurnPhase.RECORDING || it.isDictatingContext) {
                    it.copy(micLevel = level)
                } else {
                    it
                }
            }
        },
        onFirstPlayback = {
            val latency = if (replaying) null else elapsedSinceRelease()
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
        TranslatorUiState(
            hasApiKey = backend.isConfigured,
            savedApiKeys = savedApiKeys,
            effectiveApiKeys = effectiveApiKeys,
            buildConfigApiKeys = buildConfigKeys,
            backendKind = selectedKind,
            backendLabel = backend.displayName,
            availableBackends = TranslationBackendFactory.availableOptions(effectiveApiKeys),
            settings = currentSettings,
        ),
    )
    val state: StateFlow<TranslatorUiState> = _state

    private var reconnectJob: Job? = null
    private var idleFallbackJob: Job? = null
    private var reconnectAttempt = 0
    private var turnId = 0L
    private var turnsOnSession = 0
    private var releaseAtElapsed = 0L
    private var userEndedSession = false
    private var sessionStarted = false

    init {
        backend.updateContext(emptyList(), currentSettings)
    }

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
            sessionStarted = true
            speakerphone.engage()
            audio.prewarm()
            return
        }
        userEndedSession = false
        sessionStarted = true
        speakerphone.engage()
        audio.prewarm()
        connect(resetAttempts = true)
    }

    fun stopSession() {
        userEndedSession = true
        sessionStarted = false
        reconnectJob?.cancel()
        abortTurn(resetToIdle = true, flushHardware = true)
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
                micLevel = 0f,
            )
        }
    }

    fun onPress(side: Speaker): Boolean {
        val snapshot = _state.value
        if (dictatingContext || snapshot.isDictatingContext || snapshot.isTranscribingContext) return false
        if (snapshot.isLocked(side) || snapshot.phase != TurnPhase.IDLE) return false
        if (!backend.isReady) return false
        if (!touchOwner.compareAndSet(null, side)) return false

        releaseAtElapsed = 0L
        replaying = false
        receivedAudioThisTurn.set(false)
        synchronized(replayLock) { currentTurnAudio.reset() }
        backend.updateContext(snapshot.history, currentSettings)
        _state.update {
            it.copy(
                phase = TurnPhase.RECORDING,
                activeSpeaker = side,
                liveSourceText = "",
                liveTranslatedText = "",
                micLevel = 0f,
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
        _state.update { it.copy(phase = TurnPhase.PROCESSING, micLevel = 0f) }
        startIdleFallback()
    }

    fun cancelActiveTurn() {
        if (_state.value.phase == TurnPhase.IDLE) return
        backend.cancelTurn()
        abortTurn(resetToIdle = true, flushHardware = true)
        backend.notifyIdle()
    }

    fun replayLast() {
        val snapshot = _state.value
        if (snapshot.phase != TurnPhase.IDLE) return
        val cached = lastReplayPcm ?: return
        if (cached.isEmpty()) return
        replaying = true
        releaseAtElapsed = 0L
        _state.update {
            it.copy(
                phase = TurnPhase.PLAYING,
                activeSpeaker = lastReplaySpeaker,
                errorMessage = null,
            )
        }
        audio.cancelPlayback(flushHardware = true)
        audio.startPlayback()
        audio.play(cached)
        audio.markPlaybackComplete()
        startIdleFallback()
    }

    fun selectBackend(kind: TranslationBackendKind) {
        if (kind == selectedKind) return
        val option = TranslationBackendFactory.availableOptions(effectiveApiKeys)
            .firstOrNull { it.kind == kind }
        if (option == null || !option.configured) return

        reconnectJob?.cancel()
        abortTurn(resetToIdle = true, flushHardware = true)
        backend.shutdown()

        selectedKind = kind
        prefs.edit().putString(KEY_BACKEND, kind.name).apply()
        turnsOnSession = 0

        backend = TranslationBackendFactory.create(BackendEvents(), selectedKind, effectiveApiKeys)
        backend.updateContext(_state.value.history, currentSettings)
        _state.update {
            it.copy(
                hasApiKey = backend.isConfigured,
                backendKind = selectedKind,
                backendLabel = backend.displayName,
                availableBackends = TranslationBackendFactory.availableOptions(effectiveApiKeys),
                connection = ConnectionState.DISCONNECTED,
                connectionDetail = "",
                errorMessage = null,
            )
        }
        if (!userEndedSession && sessionStarted && backend.isConfigured) {
            connect(resetAttempts = true)
        }
    }

    fun saveApiKeys(keys: ApiKeysConfig) {
        val cleanSaved = keys.trimmed()
        savedApiKeys = cleanSaved
        effectiveApiKeys = ApiKeysConfig.resolve(cleanSaved, buildConfigKeys)
        persistApiKeys(cleanSaved)

        val options = TranslationBackendFactory.availableOptions(effectiveApiKeys)
        val nextKind = chooseBackendKind(selectedKind, options)

        reconnectJob?.cancel()
        abortTurn(resetToIdle = true, flushHardware = true)
        backend.shutdown()

        selectedKind = nextKind
        prefs.edit().putString(KEY_BACKEND, nextKind.name).apply()
        turnsOnSession = 0

        backend = TranslationBackendFactory.create(BackendEvents(), selectedKind, effectiveApiKeys)
        backend.updateContext(_state.value.history, currentSettings)

        if (!backend.isConfigured) {
            sessionStarted = false
            audio.release()
            speakerphone.release()
        }

        _state.update {
            it.copy(
                hasApiKey = backend.isConfigured,
                savedApiKeys = savedApiKeys,
                effectiveApiKeys = effectiveApiKeys,
                backendKind = selectedKind,
                backendLabel = backend.displayName,
                availableBackends = options,
                connection = ConnectionState.DISCONNECTED,
                connectionDetail = if (backend.isConfigured) "" else backend.configurationHint,
                errorMessage = null,
            )
        }

        if (!userEndedSession && sessionStarted && backend.isConfigured) {
            speakerphone.engage()
            audio.prewarm()
            connect(resetAttempts = true)
        }
    }

    fun updateSettings(settings: TranslationSettings) {
        currentSettings = settings
        prefs.edit()
            .putString(KEY_TONE, settings.tone.name)
            .putString(KEY_GENDER, settings.voiceGender.name)
            .putString(KEY_QUALITY, settings.voiceQuality.name)
            .putFloat(KEY_SPEED, settings.speechSpeed)
            .putString(KEY_ABOUT_ME, settings.aboutMe)
            .putString(KEY_INTERLOCUTOR, settings.interlocutor.name)
            .putString(KEY_SITUATION, settings.situation.name)
            .putString(KEY_CONVERSATION_CONTEXT, settings.conversationContext)
            .apply()
        backend.updateContext(_state.value.history, settings)
        _state.update { it.copy(settings = settings) }
    }

    fun updateConversationContext(
        aboutMe: String,
        interlocutor: Interlocutor,
        situation: SituationPreset,
        conversationContext: String,
    ) {
        updateSettings(
            currentSettings.copy(
                aboutMe = aboutMe.trim(),
                interlocutor = interlocutor,
                situation = situation,
                conversationContext = conversationContext.trim(),
            ),
        )
    }

    fun clearConversationContext() {
        updateSettings(
            currentSettings.copy(
                interlocutor = Interlocutor.AUTO,
                situation = SituationPreset.NONE,
                conversationContext = "",
            ),
        )
    }

    fun startContextDictation(): Boolean {
        val snapshot = _state.value
        if (snapshot.phase != TurnPhase.IDLE) return false
        if (effectiveApiKeys.geminiApiKey.isBlank() && effectiveApiKeys.groqApiKey.isBlank()) {
            _state.update { it.copy(contextDictationError = "Configure an API key first") }
            return false
        }
        dictationSeq.incrementAndGet()
        dictationJob?.cancel()
        dictationService.cancel()
        synchronized(dictationLock) { dictationPcm.reset() }
        dictatingContext = true
        audio.prewarm()
        audio.startUtterance()
        _state.update {
            it.copy(
                isDictatingContext = true,
                isTranscribingContext = false,
                contextDictationError = null,
                micLevel = 0f,
            )
        }
        return true
    }

    fun stopContextDictation(onResult: (String) -> Unit) {
        if (!dictatingContext) return
        dictatingContext = false
        audio.stopUtterance()
        val captured = synchronized(dictationLock) {
            val bytes = dictationPcm.toByteArray()
            dictationPcm.reset()
            bytes
        }
        val seq = dictationSeq.get()
        val keysSnapshot = effectiveApiKeys
        _state.update {
            it.copy(
                isDictatingContext = false,
                isTranscribingContext = true,
                contextDictationError = null,
                micLevel = 0f,
            )
        }
        dictationJob = viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    dictationService.transcribeContextNote(captured, keysSnapshot)
                }
                if (seq != dictationSeq.get()) return@launch
                _state.update {
                    it.copy(
                        isTranscribingContext = false,
                        contextDictationError = null,
                    )
                }
                onResult(text)
            } catch (t: Throwable) {
                if (seq != dictationSeq.get() || ContextDictationService.isCancellation(t)) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        isTranscribingContext = false,
                        contextDictationError = t.message ?: "Could not transcribe context",
                    )
                }
            }
        }
    }

    fun cancelContextDictation() {
        dictationSeq.incrementAndGet()
        dictationJob?.cancel()
        dictationService.cancel()
        if (dictatingContext) {
            dictatingContext = false
            audio.stopUtterance()
        }
        synchronized(dictationLock) { dictationPcm.reset() }
        _state.update {
            it.copy(
                isDictatingContext = false,
                isTranscribingContext = false,
                contextDictationError = null,
                micLevel = 0f,
            )
        }
    }

    fun clearHistory() {
        synchronized(replayLock) { currentTurnAudio.reset() }
        lastReplayPcm = null
        lastReplaySpeaker = null
        val clearedSettings = currentSettings.copy(
            interlocutor = Interlocutor.AUTO,
            situation = SituationPreset.NONE,
            conversationContext = "",
        )
        currentSettings = clearedSettings
        prefs.edit()
            .putString(KEY_INTERLOCUTOR, clearedSettings.interlocutor.name)
            .putString(KEY_SITUATION, clearedSettings.situation.name)
            .putString(KEY_CONVERSATION_CONTEXT, "")
            .apply()
        backend.updateContext(emptyList(), clearedSettings)
        _state.update {
            it.copy(
                history = emptyList(),
                settings = clearedSettings,
                lastLatencyMs = null,
                liveSourceText = "",
                liveTranslatedText = "",
                canReplay = false,
                errorMessage = null,
            )
        }
    }

    fun onLeaveForeground() {
        cancelContextDictation()
        backend.cancelTurn()
        abortTurn(resetToIdle = true, flushHardware = true)
        audio.release()
        speakerphone.release()
        touchOwner.set(null)
    }

    fun onEnterForeground() {
        if (userEndedSession || !sessionStarted || !backend.isConfigured) return
        speakerphone.engage()
        audio.prewarm()
        if (!backend.isReady) connect(resetAttempts = true)
    }

    override fun onCleared() {
        userEndedSession = true
        cancelContextDictation()
        dictationService.shutdown()
        reconnectJob?.cancel()
        idleFallbackJob?.cancel()
        abortTurn(resetToIdle = false, flushHardware = true)
        lastReplayPcm = null
        backend.shutdown()
        audio.release()
        speakerphone.release()
        super.onCleared()
    }

    private fun connect(resetAttempts: Boolean, abortActiveTurn: Boolean = true) {
        if (userEndedSession || !backend.isConfigured) return
        if (resetAttempts) reconnectAttempt = 0
        if (abortActiveTurn) abortTurn(resetToIdle = true, flushHardware = false)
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
            receivedAudioThisTurn.set(true)
            synchronized(replayLock) { currentTurnAudio.write(pcm) }
            audio.startPlayback()
            audio.play(pcm)
        }

        override fun onInterrupted() {
            audio.cancelPlayback(flushHardware = true)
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
            // If no audio was produced (empty speech OR TTS failure after MT succeeded),
            // unlock cleanly instead of hanging for the 10 s idle fallback.
            if (snapshot.phase == TurnPhase.PROCESSING && !receivedAudioThisTurn.get()) {
                viewModelScope.launch {
                    delay(300)
                    if (_state.value.phase == TurnPhase.PROCESSING && !receivedAudioThisTurn.get()) {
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
            val friendly = friendlyError(message, backend.displayName)
            val fatal = friendly.contains("API key", ignoreCase = true) ||
                friendly.contains("credits", ignoreCase = true) ||
                friendly.contains("billing", ignoreCase = true)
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

        val wasReplaying = replaying
        replaying = false

        if (!wasReplaying) {
            val capturedAudio = synchronized(replayLock) {
                val bytes = currentTurnAudio.toByteArray()
                currentTurnAudio.reset()
                bytes
            }
            if (capturedAudio.isNotEmpty()) {
                lastReplayPcm = capturedAudio
                lastReplaySpeaker = snapshot.activeSpeaker
            }
            commitTurnIfNeeded(latencyMs)
        }

        audio.cancelPlayback(flushHardware = false)
        _state.update {
            it.copy(
                phase = TurnPhase.IDLE,
                activeSpeaker = null,
                liveSourceText = "",
                liveTranslatedText = "",
                micLevel = 0f,
                canReplay = lastReplayPcm != null,
            )
        }
        backend.updateContext(_state.value.history, currentSettings)
        backend.notifyIdle()
        if (!wasReplaying) refreshSessionIfNeeded()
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

    private fun abortTurn(resetToIdle: Boolean, flushHardware: Boolean) {
        idleFallbackJob?.cancel()
        replaying = false
        receivedAudioThisTurn.set(false)
        synchronized(replayLock) { currentTurnAudio.reset() }
        audio.stopUtterance()
        audio.cancelPlayback(flushHardware = flushHardware)
        touchOwner.set(null)
        if (resetToIdle) {
            _state.update {
                it.copy(
                    phase = TurnPhase.IDLE,
                    activeSpeaker = null,
                    liveSourceText = "",
                    liveTranslatedText = "",
                    micLevel = 0f,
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

    private fun loadSavedApiKeys(): ApiKeysConfig = ApiKeysConfig(
        geminiApiKey = keyPrefs.getString(KEY_GEMINI_API, "").orEmpty(),
        googleCloudTtsKey = keyPrefs.getString(KEY_CLOUD_TTS_API, "").orEmpty(),
        googleCloudProject = keyPrefs.getString(KEY_CLOUD_PROJECT, "").orEmpty(),
        groqApiKey = keyPrefs.getString(KEY_GROQ_API, "").orEmpty(),
        cartesiaApiKey = keyPrefs.getString(KEY_CARTESIA_API, "").orEmpty(),
    ).trimmed()

    private fun persistApiKeys(keys: ApiKeysConfig) {
        keyPrefs.edit()
            .putString(KEY_GEMINI_API, keys.geminiApiKey)
            .putString(KEY_CLOUD_TTS_API, keys.googleCloudTtsKey)
            .putString(KEY_CLOUD_PROJECT, keys.googleCloudProject)
            .putString(KEY_GROQ_API, keys.groqApiKey)
            .putString(KEY_CARTESIA_API, keys.cartesiaApiKey)
            .apply()
    }

    private fun loadInitialBackendKind(keys: ApiKeysConfig): TranslationBackendKind {
        val options = TranslationBackendFactory.availableOptions(keys)
        val savedName = prefs.getString(KEY_BACKEND, null)
        val saved = savedName?.let {
            runCatching { TranslationBackendKind.valueOf(it) }.getOrNull()
        }
        return chooseBackendKind(saved ?: TranslationBackendFactory.kind, options)
    }

    private fun chooseBackendKind(
        preferred: TranslationBackendKind,
        options: List<com.example.translator.model.BackendOption>,
    ): TranslationBackendKind {
        if (options.any { it.kind == preferred && it.configured }) {
            return preferred
        }
        val defaultKind = TranslationBackendFactory.kind
        if (options.any { it.kind == defaultKind && it.configured }) {
            return defaultKind
        }
        return options.firstOrNull { it.configured }?.kind ?: defaultKind
    }

    private fun loadSettings(): TranslationSettings {
        val tone = prefs.getString(KEY_TONE, null)?.let {
            runCatching { VietnameseTone.valueOf(it) }.getOrNull()
        } ?: VietnameseTone.AUTO
        val gender = prefs.getString(KEY_GENDER, null)?.let {
            runCatching { VoiceGender.valueOf(it) }.getOrNull()
        } ?: VoiceGender.FEMALE
        val quality = prefs.getString(KEY_QUALITY, null)?.let {
            runCatching { VoiceQuality.valueOf(it) }.getOrNull()
        } ?: VoiceQuality.FAST
        val speed = prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(0.8f, 1.3f)
        val aboutMe = prefs.getString(KEY_ABOUT_ME, "").orEmpty().trim()
        val interlocutor = prefs.getString(KEY_INTERLOCUTOR, null)?.let {
            runCatching { Interlocutor.valueOf(it) }.getOrNull()
        } ?: Interlocutor.AUTO
        val situation = prefs.getString(KEY_SITUATION, null)?.let {
            runCatching { SituationPreset.valueOf(it) }.getOrNull()
        } ?: SituationPreset.NONE
        val conversationContext = prefs.getString(KEY_CONVERSATION_CONTEXT, "").orEmpty().trim()
        return TranslationSettings(
            tone = tone,
            voiceGender = gender,
            voiceQuality = quality,
            speechSpeed = speed,
            aboutMe = aboutMe,
            interlocutor = interlocutor,
            situation = situation,
            conversationContext = conversationContext,
        )
    }

    companion object {
        private const val PREFS_NAME = "translator_prefs"
        private const val KEY_PREFS_NAME = "translator_api_keys"
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_CLOUD_TTS_API = "google_cloud_tts_key"
        private const val KEY_CLOUD_PROJECT = "google_cloud_project"
        private const val KEY_GROQ_API = "groq_api_key"
        private const val KEY_CARTESIA_API = "cartesia_api_key"
        private const val KEY_BACKEND = "backend_kind"
        private const val KEY_TONE = "vi_tone"
        private const val KEY_GENDER = "voice_gender"
        private const val KEY_QUALITY = "voice_quality"
        private const val KEY_SPEED = "speech_speed"
        private const val KEY_ABOUT_ME = "about_me"
        private const val KEY_INTERLOCUTOR = "interlocutor"
        private const val KEY_SITUATION = "situation"
        private const val KEY_CONVERSATION_CONTEXT = "conversation_context"
        private const val TURNS_PER_SESSION = 4
        private const val MAX_HISTORY = 12

        internal fun friendlyError(message: String, providerLabel: String): String {
            val lower = message.lowercase()
            return when {
                lower.contains("credit") || lower.contains("prepayment") || lower.contains("billing") ->
                    "$providerLabel credits or billing issue"
                lower.contains("api_key") || lower.contains("api key") || lower.contains("403") ||
                    lower.contains("401") ->
                    "$providerLabel API key rejected"
                else -> message
            }
        }
    }
}
