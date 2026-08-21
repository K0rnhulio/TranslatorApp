package com.example.translator

import com.example.translator.backend.TranslationBackendFactory
import com.example.translator.backend.TranslationBackendKind
import com.example.translator.model.ConnectionState
import com.example.translator.model.Speaker
import com.example.translator.model.Transcripts
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.TurnPhase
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
    fun v1_backend_is_gemini_live_with_groq_swap_point() {
        assertEquals(TranslationBackendKind.GEMINI_LIVE, TranslationBackendFactory.kind)
        assertEquals(2, TranslationBackendKind.entries.size)
        assertTrue(TranslationBackendKind.entries.contains(TranslationBackendKind.GROQ_CASCADE))
    }
}
