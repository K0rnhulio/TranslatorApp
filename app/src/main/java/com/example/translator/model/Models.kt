package com.example.translator.model

import com.example.translator.backend.TranslationBackendKind

enum class Speaker {
    ENGLISH,
    VIETNAMESE,
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    READY,
    RECONNECTING,
    ERROR,
}

enum class TurnPhase {
    IDLE,
    RECORDING,
    PROCESSING,
    PLAYING,
}

enum class VietnameseTone(
    val label: String,
    val promptInstruction: String,
) {
    AUTO(
        label = "Auto",
        promptInstruction = "Choose natural Vietnamese pronouns and honorifics (bạn, mình, tôi, anh, chị, em) from conversation context.",
    ),
    CASUAL(
        label = "Casual (bạn–mình)",
        promptInstruction = "Use friendly, casual peer Vietnamese pronouns (bạn / mình) suitable for friends or peers.",
    ),
    RESPECTFUL(
        label = "Respectful (anh/chị–em)",
        promptInstruction = "Use warm, respectful Vietnamese pronouns and polite particles (anh / chị / em / dạ / ạ) suitable for polite everyday conversation.",
    ),
    FORMAL(
        label = "Formal",
        promptInstruction = "Use polite, formal Vietnamese (tôi / anh / chị / ạ) suitable for elders, strangers, or business settings.",
    ),
}

enum class VoiceGender(val label: String) {
    FEMALE("Female"),
    MALE("Male"),
}

enum class VoiceQuality(val label: String) {
    FAST("Fast (Neural2)"),
    HD("HD (Chirp 3)"),
}

data class TranslationSettings(
    val tone: VietnameseTone = VietnameseTone.AUTO,
    val voiceGender: VoiceGender = VoiceGender.FEMALE,
    val voiceQuality: VoiceQuality = VoiceQuality.FAST,
    val speechSpeed: Float = 1.0f,
)

data class BackendOption(
    val kind: TranslationBackendKind,
    val title: String,
    val subtitle: String,
    val configured: Boolean,
)

data class ConversationTurn(
    val id: Long,
    val speaker: Speaker,
    val sourceText: String,
    val translatedText: String,
    val latencyMs: Long?,
)

data class TranslatorUiState(
    val connection: ConnectionState = ConnectionState.DISCONNECTED,
    val connectionDetail: String = "",
    val hasApiKey: Boolean = false,
    val backendKind: TranslationBackendKind = TranslationBackendKind.GOOGLE_CASCADE,
    val backendLabel: String = "",
    val availableBackends: List<BackendOption> = emptyList(),
    val settings: TranslationSettings = TranslationSettings(),
    val phase: TurnPhase = TurnPhase.IDLE,
    val activeSpeaker: Speaker? = null,
    val liveSourceText: String = "",
    val liveTranslatedText: String = "",
    val micLevel: Float = 0f,
    val canReplay: Boolean = false,
    val history: List<ConversationTurn> = emptyList(),
    val lastLatencyMs: Long? = null,
    val errorMessage: String? = null,
) {
    val isBusy: Boolean get() = phase != TurnPhase.IDLE

    fun isLocked(side: Speaker): Boolean {
        if (connection != ConnectionState.READY) return true
        return when (phase) {
            TurnPhase.IDLE -> false
            TurnPhase.RECORDING -> activeSpeaker != side
            TurnPhase.PROCESSING, TurnPhase.PLAYING -> true
        }
    }
}
