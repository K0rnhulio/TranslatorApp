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

enum class AppMode {
    VOICE,
    TEXT,
}

enum class TextDirection(val label: String) {
    AUTO("Auto (EN ↔ VI)"),
    VI_TO_EN("VI → EN"),
    EN_TO_VI("EN → VI"),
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

enum class Interlocutor(
    val label: String,
    val shortLabel: String,
    val promptInstruction: String,
) {
    AUTO(
        label = "Auto",
        shortLabel = "",
        promptInstruction = "",
    ),
    OLDER_MAN(
        label = "Older man (chú/anh)",
        shortLabel = "Older man",
        promptInstruction = "Speaking with an older man. Address him respectfully as chú (or anh if only slightly older), use polite particles (dạ/ạ), and matching humble self-pronouns (cháu/con or em).",
    ),
    OLDER_WOMAN(
        label = "Older woman (cô/chị)",
        shortLabel = "Older woman",
        promptInstruction = "Speaking with an older woman. Address her respectfully as cô (or chị if only slightly older), use polite particles (dạ/ạ), and matching humble self-pronouns (cháu/con or em).",
    ),
    ELDER_MAN(
        label = "Elder man (ông)",
        shortLabel = "Elder man",
        promptInstruction = "Speaking with an elderly man. Address him very respectfully as ông (or bác), refer to self as cháu/con, and use warm polite particles (dạ/ạ).",
    ),
    ELDER_WOMAN(
        label = "Elder woman (bà)",
        shortLabel = "Elder woman",
        promptInstruction = "Speaking with an elderly woman. Address her very respectfully as bà (or bác), refer to self as cháu/con, and use warm polite particles (dạ/ạ).",
    ),
    PEER(
        label = "Peer (bạn–mình)",
        shortLabel = "Peer",
        promptInstruction = "Speaking with a peer of similar age. Use natural peer pronouns (bạn / mình).",
    ),
    YOUNGER(
        label = "Younger (em)",
        shortLabel = "Younger",
        promptInstruction = "Speaking with someone younger. Address them warmly as em and use anh/chị for self (matching the English speaker's gender if known).",
    ),
    STAFF(
        label = "Staff / Service",
        shortLabel = "Staff",
        promptInstruction = "Speaking with staff, waiter, driver, or shopkeeper. Keep Vietnamese natural, polite, and practical for everyday service interactions.",
    ),
}

enum class SituationPreset(
    val label: String,
    val shortLabel: String,
    val promptHint: String,
) {
    NONE("None", "", ""),
    MOTORBIKE_REPAIR("Motorbike repair", "Motorbike", "Talking at a motorbike repair shop (parts, mechanical symptoms, repair cost, timing)."),
    PHARMACY_DOCTOR("Pharmacy / Doctor", "Pharmacy", "Talking with a pharmacist or doctor about health symptoms, dosage, or medicine."),
    RESTAURANT_CAFE("Restaurant / Cafe", "Restaurant", "Ordering food or drinks at a restaurant or cafe, dietary preferences, bill."),
    TAXI_GRAB("Taxi / Grab", "Taxi / Grab", "Talking with a taxi/Grab driver about destination, directions, stops, or fare."),
    SHOPPING("Shopping / Price", "Shopping", "Shopping at a market or store, asking about items, sizes, and price."),
    FAMILY("Family / Partner's parents", "Family", "Warm, respectful family conversation with partner's parents or relatives."),
    HOTEL_RENT("Hotel / Rent", "Hotel / Rent", "Talking about accommodation, check-in, room issues, or renting."),
}

data class TranslationSettings(
    val tone: VietnameseTone = VietnameseTone.AUTO,
    val voiceGender: VoiceGender = VoiceGender.FEMALE,
    val voiceQuality: VoiceQuality = VoiceQuality.FAST,
    val speechSpeed: Float = 1.0f,
    val aboutMe: String = "",
    val interlocutor: Interlocutor = Interlocutor.AUTO,
    val situation: SituationPreset = SituationPreset.NONE,
    val conversationContext: String = "",
) {
    val hasConversationContext: Boolean
        get() = interlocutor != Interlocutor.AUTO ||
            situation != SituationPreset.NONE ||
            conversationContext.isNotBlank()

    val hasAnyContext: Boolean
        get() = hasConversationContext || aboutMe.isNotBlank()

    val contextBadgeLabel: String
        get() = when {
            interlocutor != Interlocutor.AUTO -> interlocutor.shortLabel
            situation != SituationPreset.NONE -> situation.shortLabel
            conversationContext.isNotBlank() -> "Active"
            else -> ""
        }

    fun buildPromptGuidance(): String = buildString {
        append(tone.promptInstruction)
        val me = aboutMe.trim()
        if (me.isNotEmpty()) {
            append("\nEnglish speaker profile (about me): ")
            append(me)
            append(". Use this to choose accurate Vietnamese self-pronouns (anh/chị/em/cháu/con/tôi).")
        }
        if (interlocutor != Interlocutor.AUTO) {
            append('\n')
            append(interlocutor.promptInstruction)
        }
        if (situation != SituationPreset.NONE) {
            append("\nSituation: ")
            append(situation.promptHint)
        }
        val note = conversationContext.trim()
        if (note.isNotEmpty()) {
            append("\nConversation context: ")
            append(note)
        }
    }
}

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

data class TextMessage(
    val id: Long,
    val sourceLang: Speaker,
    val sourceText: String,
    val translatedText: String,
    val latencyMs: Long,
)

data class TranslatorUiState(
    val connection: ConnectionState = ConnectionState.DISCONNECTED,
    val connectionDetail: String = "",
    val hasApiKey: Boolean = false,
    val savedApiKeys: ApiKeysConfig = ApiKeysConfig(),
    val effectiveApiKeys: ApiKeysConfig = ApiKeysConfig(),
    val buildConfigApiKeys: ApiKeysConfig = ApiKeysConfig(),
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
    val isDictatingContext: Boolean = false,
    val isTranscribingContext: Boolean = false,
    val contextDictationError: String? = null,
    val appMode: AppMode = AppMode.VOICE,
    val textDirection: TextDirection = TextDirection.AUTO,
    val textMessages: List<TextMessage> = emptyList(),
    val isRecordingTextVoice: Boolean = false,
    val isTranslatingText: Boolean = false,
    val textError: String? = null,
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
