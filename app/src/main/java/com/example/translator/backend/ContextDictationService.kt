package com.example.translator.backend

import android.util.Base64
import android.util.Log
import com.example.translator.audio.PcmAudioUtils
import com.example.translator.model.ApiKeysConfig
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Fast speech-to-context-note transcription for the in-app Context sheet.
 * Uses Vertex AI Gemini 3.1 Flash Lite when GEMINI_API_KEY is available,
 * falling back to Groq Whisper if only Groq is configured.
 */
class ContextDictationService {
    private val activeCall = AtomicReference<Call?>(null)
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun cancel() {
        activeCall.getAndSet(null)?.cancel()
    }

    fun shutdown() {
        cancel()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    fun transcribeContextNote(
        pcm16k: ByteArray,
        keys: ApiKeysConfig,
    ): String {
        val clean = keys.trimmed()
        if (pcm16k.size < MIN_PCM_BYTES) {
            throw IllegalStateException("Hold a bit longer and speak")
        }
        if (!PcmAudioUtils.hasSpeechEnergy(pcm16k)) {
            throw IllegalStateException("No speech detected")
        }
        val trimmed = PcmAudioUtils.trimSilence(pcm16k)
        return when {
            clean.geminiApiKey.isNotBlank() -> transcribeWithGemini(trimmed, clean.geminiApiKey)
            clean.groqApiKey.isNotBlank() -> transcribeWithGroq(trimmed, clean.groqApiKey)
            else -> throw IllegalStateException("Configure an API key first")
        }
    }

    private fun transcribeWithGemini(pcm16k: ByteArray, apiKey: String): String {
        val wav = PcmAudioUtils.pcmToWav(pcm16k, 16_000)
        val audioB64 = Base64.encodeToString(wav, Base64.NO_WRAP)

        val systemText =
            "Transcribe the user's spoken description of conversation context into a concise, clean note " +
                "(1-2 sentences max) for an English-Vietnamese translator. Keep all details about who they " +
                "are talking to (age, gender, relationship), the topic, and desired tone. " +
                "Output ONLY the clean plain text note, with no quotes or extra commentary. " +
                "If there is no intelligible speech, output an empty string."

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))),
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", "Transcribe this context note:"))
                                .put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject()
                                            .put("mimeType", "audio/wav")
                                            .put("data", audioB64),
                                    ),
                                ),
                        ),
                ),
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.1)
                    .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")),
            )

        val request = Request.Builder()
            .url("$VERTEX_BASE/models/$GEMINI_MODEL:generateContent")
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        Log.i(TAG, "Gemini context dictation start wav=${wav.size}")
        val raw = execute(request, "Vertex AI")
        val text = extractFirstGeminiText(raw).trim().trim('"')
        if (text.isBlank()) throw IllegalStateException("No speech detected")
        return text
    }

    private fun transcribeWithGroq(pcm16k: ByteArray, apiKey: String): String {
        val wav = PcmAudioUtils.pcmToWav(pcm16k, 16_000)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_STT_MODEL)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
            .addFormDataPart("language", "en")
            .addFormDataPart("file", "context.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()

        val request = Request.Builder()
            .url(GROQ_STT_URL)
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()

        Log.i(TAG, "Groq context dictation start wav=${wav.size}")
        val raw = execute(request, "Groq")
        val text = JSONObject(raw).optString("text").trim()
        if (text.isBlank()) throw IllegalStateException("No speech detected")
        return text
    }

    private fun execute(request: Request, label: String): String {
        val call = http.newCall(request)
        activeCall.set(call)
        try {
            call.execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val msg = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Throwable) {
                        null
                    }
                    throw IllegalStateException(msg?.ifBlank { null } ?: "$label HTTP ${response.code}")
                }
                return raw
            }
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    companion object {
        private const val TAG = "ContextDictation"
        private const val VERTEX_BASE = "https://aiplatform.googleapis.com/v1/publishers/google"
        private const val GEMINI_MODEL = "gemini-3.1-flash-lite"
        private const val GROQ_STT_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
        private const val GROQ_STT_MODEL = "whisper-large-v3-turbo"
        private const val MIN_PCM_BYTES = 16_000 * 2 / 5 // 200 ms
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private fun extractFirstGeminiText(raw: String): String {
            val parts = JSONObject(raw)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (t.isNotBlank()) sb.append(t)
            }
            return sb.toString()
        }

        internal fun isCancellation(t: Throwable): Boolean =
            t is IOException && t.message?.contains("Canceled", ignoreCase = true) == true
    }
}
