package com.example.translator.model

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
    val phase: TurnPhase = TurnPhase.IDLE,
    val activeSpeaker: Speaker? = null,
    val liveSourceText: String = "",
    val liveTranslatedText: String = "",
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
