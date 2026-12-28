package com.example.translator

import com.example.translator.audio.PcmAudioUtils
import com.example.translator.backend.TextTranslationService
import com.example.translator.backend.TranslationBackendFactory
import com.example.translator.backend.TranslationBackendKind
import com.example.translator.backend.google.GoogleCascadeBackend
import com.example.translator.backend.groq.GroqCascadeBackend
import com.example.translator.model.ApiKeysConfig
import com.example.translator.model.ConnectionState
import com.example.translator.model.Interlocutor
import com.example.translator.model.SituationPreset
import com.example.translator.model.Speaker
import com.example.translator.model.TextDirection
import com.example.translator.model.Transcripts
import com.example.translator.model.TranslationSettings
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.TurnPhase
import com.example.translator.model.VoiceGender
import com.example.translator.model.VoiceQuality
import com.example.translator.session.TranslatorViewModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun accumulate_appends_delta_and_replaces_snapshot() {
        assertEquals("Hello", Transcripts.accumulate("", "Hello"))
        assertEquals("Hello world", Transcripts.accumulate("Hello", "Hello world"))
        assertEquals("Hello world", Transcripts.accumulate("Hello", " world"))
        assertEquals("Xin chào", Transcripts.accumulate("Xin chào", "Xin"))
    }

    @Test
    fun lockout_blocks_opposite_side_while_busy() {
        val recording = TranslatorUiState(
            connection = ConnectionState.READY,
            phase = TurnPhase.RECORDING,
            activeSpeaker = Speaker.ENGLISH,
        )
        assertFalse(recording.isLocked(Speaker.ENGLISH))
        assertTrue(recording.isLocked(Speaker.VIETNAMESE))

        val playing = recording.copy(phase = TurnPhase.PLAYING)
        assertTrue(playing.isLocked(Speaker.ENGLISH))
        assertTrue(playing.isLocked(Speaker.VIETNAMESE))

        val idle = TranslatorUiState(connection = ConnectionState.READY)
        assertFalse(idle.isLocked(Speaker.ENGLISH))
        assertFalse(idle.isLocked(Speaker.VIETNAMESE))
    }

    @Test
    fun long_sentences_scale_down() {
        assertEquals(22f, Transcripts.primaryFontSp(20), 0.01f)
        assertTrue(Transcripts.primaryFontSp(200) < Transcripts.primaryFontSp(40))
        assertTrue(Transcripts.primaryFontSp(400) <= 13f)
        assertTrue(Transcripts.secondaryFontSp(400) <= Transcripts.secondaryFontSp(40))
    }

    @Test
    fun default_backend_is_google_cascade() {
        assertEquals(TranslationBackendKind.GOOGLE_CASCADE, TranslationBackendFactory.kind)
        assertTrue(TranslationBackendKind.entries.contains(TranslationBackendKind.GEMINI_LIVE))
        assertTrue(TranslationBackendKind.entries.contains(TranslationBackendKind.GROQ_CASCADE))
    }

    @Test
    fun wav_roundtrip_extracts_exact_pcm() {
        val raw = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val wav = PcmAudioUtils.pcmToWav(raw, 24_000)
        assertEquals(44 + raw.size, wav.size)
        assertArrayEquals(raw, PcmAudioUtils.extractPcmFromWav(wav))
        // Raw PCM passes through unchanged
        assertArrayEquals(raw, PcmAudioUtils.extractPcmFromWav(raw))
    }

    @Test
    fun silence_gate_rejects_silence_and_accepts_speech() {
        val silence = ByteArray(1600)
        assertFalse(PcmAudioUtils.hasSpeechEnergy(silence))

        val speech = ByteArray(1600)
        for (i in 0 until speech.size step 2) {
            val sample = if ((i / 2) % 2 == 0) 2000 else -2000
            speech[i] = (sample and 0xFF).toByte()
            speech[i + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        assertTrue(PcmAudioUtils.hasSpeechEnergy(speech))
        assertTrue(PcmAudioUtils.rmsNormalized(speech) > 0.2f)
    }

    @Test
    fun google_json_parser_handles_plain_and_fenced_json() {
        val (src1, tr1) = GoogleCascadeBackend.parseTranscriptJson(
            """{"source":"Hello","translation":"Xin chào"}""",
        )
        assertEquals("Hello", src1)
        assertEquals("Xin chào", tr1)

        val (src2, tr2) = GoogleCascadeBackend.parseTranscriptJson(
            "```json\n{\"source\":\"How are you?\",\"translation\":\"Bạn khỏe không?\"}\n```",
        )
        assertEquals("How are you?", src2)
        assertEquals("Bạn khỏe không?", tr2)
    }

    @Test
    fun whisper_hallucination_and_friendly_error_work() {
        assertTrue(GroqCascadeBackend.isWhisperHallucination("Thank you for watching."))
        assertFalse(GroqCascadeBackend.isWhisperHallucination("Thank you very much"))
        val err = TranslatorViewModel.friendlyError("HTTP 401 unauthorized", "Google Chirp 3")
        assertTrue(err.contains("Google Chirp 3"))
        assertFalse(err.contains("Gemini"))
    }

    @Test
    fun trim_silence_and_voice_selection_work() {
        val sampleRate = 16_000
        val totalBytes = sampleRate * 2 // 1.0 s
        val pcm = ByteArray(totalBytes)
        // Put speech in the middle 200 ms (400 ms .. 600 ms)
        val start = (sampleRate * 2 * 4) / 10
        val end = (sampleRate * 2 * 6) / 10
        for (i in start until end step 2) {
            val s = if ((i / 2) % 2 == 0) 2500 else -2500
            pcm[i] = (s and 0xFF).toByte()
            pcm[i + 1] = ((s shr 8) and 0xFF).toByte()
        }
        val trimmed = PcmAudioUtils.trimSilence(pcm, sampleRate = sampleRate, padMs = 80)
        assertTrue(trimmed.size < pcm.size)
        assertTrue(trimmed.size >= (end - start))

        assertEquals(
            "vi-VN" to "vi-VN-Neural2-A",
            GoogleCascadeBackend.selectCloudVoice("vi", VoiceGender.FEMALE, VoiceQuality.FAST),
        )
        assertEquals(
            "vi-VN" to "vi-VN-Chirp3-HD-Schedar",
            GoogleCascadeBackend.selectCloudVoice("vi", VoiceGender.MALE, VoiceQuality.HD),
        )
    }

    @Test
    fun api_keys_resolve_prefers_saved_over_fallback_and_computes_engines() {
        val fallback = ApiKeysConfig(
            geminiApiKey = "AQ.fallback",
            googleCloudTtsKey = "AIzaFallback",
            googleCloudProject = "111",
        )
        val saved = ApiKeysConfig(
            geminiApiKey = "  AQ.override  ",
            googleCloudTtsKey = "   ",
            groqApiKey = "gsk_test",
            cartesiaApiKey = "sk_car_test",
        )
        val resolved = ApiKeysConfig.resolve(saved = saved, fallback = fallback)
        assertEquals("AQ.override", resolved.geminiApiKey)
        assertEquals("AIzaFallback", resolved.googleCloudTtsKey)
        assertEquals("111", resolved.googleCloudProject)
        assertEquals("gsk_test", resolved.groqApiKey)
        assertEquals("sk_car_test", resolved.cartesiaApiKey)
        assertTrue(resolved.hasGoogleCascade)
        assertTrue(resolved.hasGeminiLive)
        assertTrue(resolved.hasGroqCascade)
        assertTrue(resolved.hasAnyBackend)

        val geminiOnly = ApiKeysConfig(geminiApiKey = "AQ.only")
        val options = TranslationBackendFactory.availableOptions(geminiOnly)
        assertTrue(options.first { it.kind == TranslationBackendKind.GOOGLE_CASCADE }.configured)
        assertFalse(options.first { it.kind == TranslationBackendKind.GEMINI_LIVE }.configured)
        assertFalse(options.first { it.kind == TranslationBackendKind.GROQ_CASCADE }.configured)

        assertFalse(ApiKeysConfig().hasAnyBackend)
        assertEquals("AQ.clean", ApiKeysConfig.sanitizeCredential("  AQ.clean\r\n"))
        assertEquals(null, ApiKeysConfig(geminiApiKey = "AQ.valid-key_123").validationError())
        assertTrue(ApiKeysConfig(geminiApiKey = "AQ.bad key").validationError() != null)
        assertTrue(ApiKeysConfig(geminiApiKey = "AQ.bad\u200Bkey").validationError() != null)
    }

    @Test
    fun conversation_context_builds_vietnamese_prompt_guidance_and_badges() {
        val empty = TranslationSettings()
        assertFalse(empty.hasConversationContext)
        assertFalse(empty.hasAnyContext)
        assertEquals("", empty.contextBadgeLabel)
        assertEquals(SituationPreset.NONE, empty.situation)
        assertEquals(Interlocutor.AUTO, empty.interlocutor)

        val profileOnly = TranslationSettings(aboutMe = "35yo male tourist")
        assertFalse(profileOnly.hasConversationContext)
        assertTrue(profileOnly.hasAnyContext)
        assertEquals("", profileOnly.contextBadgeLabel)
        assertTrue(profileOnly.buildPromptGuidance().contains("35yo male tourist"))

        val situationOnly = TranslationSettings(situation = SituationPreset.FAMILY)
        assertTrue(situationOnly.hasConversationContext)
        assertEquals("Family", situationOnly.contextBadgeLabel)

        val full = TranslationSettings(
            aboutMe = "35yo male",
            interlocutor = Interlocutor.OLDER_MAN,
            situation = SituationPreset.MOTORBIKE_REPAIR,
            conversationContext = "Front brake squeaks, ask repair price",
        )
        assertTrue(full.hasConversationContext)
        assertEquals("Older man", full.contextBadgeLabel)
        val prompt = full.buildPromptGuidance()
        assertTrue(prompt.contains("35yo male"))
        assertTrue(prompt.contains("chú"))
        assertTrue(prompt.contains("motorbike repair"))
        assertTrue(prompt.contains("Front brake squeaks, ask repair price"))

        val customOnly = TranslationSettings(
            situation = SituationPreset.NONE,
            conversationContext = "Asking landlord about internet speed",
        )
        assertTrue(customOnly.hasConversationContext)
        assertEquals("Active", customOnly.contextBadgeLabel)
        assertFalse(customOnly.buildPromptGuidance().contains("Situation:"))
        assertTrue(customOnly.buildPromptGuidance().contains("Asking landlord about internet speed"))
    }

    @Test
    fun text_translation_parser_detects_language_and_preserves_multiline() {
        val (viLang, enOut) = TextTranslationService.parseResultJson(
            """{"detectedSourceLang":"vi","translation":"Line one\nLine two"}""",
            TextDirection.AUTO,
        )
        assertEquals(Speaker.VIETNAMESE, viLang)
        assertEquals("Line one\nLine two", enOut)

        val (enLang, viOut) = TextTranslationService.parseResultJson(
            """{"detectedSourceLang":"en","translation":"Dạ để em gửi anh ngay."}""",
            TextDirection.AUTO,
        )
        assertEquals(Speaker.ENGLISH, enLang)
        assertEquals("Dạ để em gửi anh ngay.", viOut)

        val (forced, _) = TextTranslationService.parseResultJson(
            """{"detectedSourceLang":"en","translation":"Hello"}""",
            TextDirection.VI_TO_EN,
        )
        assertEquals(Speaker.VIETNAMESE, forced)
    }
}
