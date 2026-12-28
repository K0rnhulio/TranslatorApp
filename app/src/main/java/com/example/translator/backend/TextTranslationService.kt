package com.example.translator.backend

import android.util.Base64
import android.util.Log
import com.example.translator.audio.PcmAudioUtils
import com.example.translator.model.ApiKeysConfig
import com.example.translator.model.Speaker
import com.example.translator.model.TextDirection
import com.example.translator.model.TextMessage
import com.example.translator.model.TranslationSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TextTranslationResult(
    val sourceLang: Speaker,
    val translatedText: String,
    val latencyMs: Long,
)

data class TextAudioTranslationResult(
    val sourceLang: Speaker,
    val sourceText: String,
    val translatedText: String,
    val latencyMs: Long,
)

/**
 * Text-to-text EN <-> VI translator for Zalo / chat copy-paste workflows.
 * Uses Vertex AI gemini-3.1-flash-lite (~400-600 ms, billed to Google Cloud credits),
 * falling back to Groq Qwen when only Groq is configured.
 */
class TextTranslationService {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun shutdown() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    suspend fun translate(
        text: String,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        keys: ApiKeysConfig,
    ): TextTranslationResult {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) throw IllegalStateException("Enter or paste text to translate")
        val cleanKeys = keys.trimmed()
        val startMs = System.currentTimeMillis()

        val (detected, translated) = when {
            cleanKeys.geminiApiKey.isNotBlank() -> translateWithVertex(
                text = cleanText,
                direction = direction,
                history = history.takeLast(CONTEXT_TURNS),
                settings = settings,
                apiKey = cleanKeys.geminiApiKey,
            )
            cleanKeys.groqApiKey.isNotBlank() -> translateWithGroq(
                text = cleanText,
                direction = direction,
                history = history.takeLast(CONTEXT_TURNS),
                settings = settings,
                apiKey = cleanKeys.groqApiKey,
            )
            else -> throw IllegalStateException("Configure an API key first")
        }

        if (translated.isBlank()) throw IllegalStateException("Empty translation returned")
        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        return TextTranslationResult(
            sourceLang = detected,
            translatedText = translated,
            latencyMs = elapsed,
        )
    }

    suspend fun translateAudio(
        pcm16k: ByteArray,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        keys: ApiKeysConfig,
    ): TextAudioTranslationResult {
        if (pcm16k.size < MIN_PCM_BYTES) {
            throw IllegalStateException("Hold a bit longer and speak")
        }
        if (!PcmAudioUtils.hasSpeechEnergy(pcm16k)) {
            throw IllegalStateException("No speech detected")
        }
        val trimmed = PcmAudioUtils.trimSilence(pcm16k)
        val cleanKeys = keys.trimmed()
        val startMs = System.currentTimeMillis()

        val (detected, source, translated) = when {
            cleanKeys.geminiApiKey.isNotBlank() -> translateAudioWithVertex(
                pcm16k = trimmed,
                direction = direction,
                history = history.takeLast(CONTEXT_TURNS),
                settings = settings,
                apiKey = cleanKeys.geminiApiKey,
            )
            cleanKeys.groqApiKey.isNotBlank() -> translateAudioWithGroq(
                pcm16k = trimmed,
                direction = direction,
                history = history.takeLast(CONTEXT_TURNS),
                settings = settings,
                apiKey = cleanKeys.groqApiKey,
            )
            else -> throw IllegalStateException("Configure an API key first")
        }

        if (source.isBlank() || translated.isBlank()) {
            throw IllegalStateException("No speech detected")
        }
        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        return TextAudioTranslationResult(
            sourceLang = detected,
            sourceText = source,
            translatedText = translated,
            latencyMs = elapsed,
        )
    }

    private suspend fun translateAudioWithVertex(
        pcm16k: ByteArray,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        apiKey: String,
    ): Triple<Speaker, String, String> {
        val wav = PcmAudioUtils.pcmToWav(pcm16k, 16_000)
        val audioB64 = Base64.encodeToString(wav, Base64.NO_WRAP)
        val dirInstruction = when (direction) {
            TextDirection.EN_TO_VI -> "Source language is English (en). Target language is Vietnamese (vi)."
            TextDirection.VI_TO_EN -> "Source language is Vietnamese (vi). Target language is English (en)."
            TextDirection.AUTO -> "Auto-detect whether the spoken audio is English (en) or Vietnamese (vi), and translate it into the other language."
        }
        val systemText = buildString {
            appendLine("You are an expert English-Vietnamese chat translator.")
            appendLine("Listen to the audio clip, transcribe what the speaker said verbatim in \"source\", and write the natural translation in \"translation\" ready to paste into chat.")
            appendLine(dirInstruction)
            appendLine(settings.buildPromptGuidance())
            appendLine("Handle EN-VI code-switching naturally. Do not invent words not spoken.")
            append("Return ONLY valid JSON with keys \"detectedSourceLang\" (\"en\" or \"vi\"), \"source\", and \"translation\". If there is no intelligible speech, return empty strings.")
        }
        val promptText = buildString {
            if (history.isNotEmpty()) {
                appendLine("Recent chat context (keep pronouns and topic consistent):")
                for (msg in history) {
                    val tag = if (msg.sourceLang == Speaker.ENGLISH) "EN->VI" else "VI->EN"
                    appendLine("[$tag] ${msg.sourceText} => ${msg.translatedText}")
                }
                appendLine()
            }
            append("Transcribe and translate this spoken message.")
        }

        val schema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "detectedSourceLang",
                        JSONObject()
                            .put("type", "STRING")
                            .put("enum", JSONArray().put("en").put("vi")),
                    )
                    .put("source", JSONObject().put("type", "STRING"))
                    .put("translation", JSONObject().put("type", "STRING")),
            )
            .put("propertyOrdering", JSONArray().put("detectedSourceLang").put("source").put("translation"))
            .put("required", JSONArray().put("detectedSourceLang").put("source").put("translation"))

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
                                .put(JSONObject().put("text", promptText))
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
                    .put("temperature", 0.2)
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema)
                    .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")),
            )

        val request = Request.Builder()
            .url("$VERTEX_BASE/models/$VERTEX_MODEL:generateContent")
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        Log.i(TAG, "Vertex audio-to-chat start wav=${wav.size} dir=$direction")
        val raw = executeCancellable(request, "Vertex AI")
        val content = extractFirstGeminiText(raw)
        return parseAudioResultJson(content, direction)
    }

    private suspend fun translateAudioWithGroq(
        pcm16k: ByteArray,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        apiKey: String,
    ): Triple<Speaker, String, String> {
        val wav = PcmAudioUtils.pcmToWav(pcm16k, 16_000)
        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_STT_MODEL)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
        when (direction) {
            TextDirection.EN_TO_VI -> builder.addFormDataPart("language", "en")
            TextDirection.VI_TO_EN -> builder.addFormDataPart("language", "vi")
            TextDirection.AUTO -> Unit
        }
        val body = builder
            .addFormDataPart("file", "voice.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val sttReq = Request.Builder()
            .url(GROQ_STT_URL)
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()
        val sttRaw = executeCancellable(sttReq, "Groq STT")
        val sourceText = JSONObject(sttRaw).optString("text").trim()
        if (sourceText.isBlank()) throw IllegalStateException("No speech detected")
        val (detected, translated) = translateWithGroq(sourceText, direction, history, settings, apiKey)
        return Triple(detected, sourceText, translated)
    }

    private suspend fun translateWithVertex(
        text: String,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        apiKey: String,
    ): Pair<Speaker, String> {
        val dirInstruction = when (direction) {
            TextDirection.EN_TO_VI -> "Source language is English (en). Target language is Vietnamese (vi)."
            TextDirection.VI_TO_EN -> "Source language is Vietnamese (vi). Target language is English (en)."
            TextDirection.AUTO -> "Auto-detect whether the current message is English (en) or Vietnamese (vi), and translate it into the other language."
        }

        val systemText = buildString {
            appendLine("You are an expert English-Vietnamese chat translator (used for Zalo messages and replies).")
            appendLine(dirInstruction)
            appendLine(settings.buildPromptGuidance())
            appendLine("Preserve exact meaning, line breaks, and natural conversational flow. Handle EN-VI code-switching naturally.")
            append("Return ONLY valid JSON with keys \"detectedSourceLang\" (\"en\" or \"vi\") and \"translation\".")
        }

        val userText = buildString {
            if (history.isNotEmpty()) {
                appendLine("Recent chat context (use this to keep Vietnamese pronouns and topic consistent):")
                for (msg in history) {
                    val tag = if (msg.sourceLang == Speaker.ENGLISH) "EN->VI" else "VI->EN"
                    appendLine("[$tag] ${msg.sourceText} => ${msg.translatedText}")
                }
                appendLine()
            }
            appendLine("Current message to translate:")
            append(text)
        }

        val schema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "detectedSourceLang",
                        JSONObject()
                            .put("type", "STRING")
                            .put("enum", JSONArray().put("en").put("vi")),
                    )
                    .put("translation", JSONObject().put("type", "STRING")),
            )
            .put("propertyOrdering", JSONArray().put("detectedSourceLang").put("translation"))
            .put("required", JSONArray().put("detectedSourceLang").put("translation"))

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
                        .put("parts", JSONArray().put(JSONObject().put("text", userText))),
                ),
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema)
                    .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")),
            )

        val request = Request.Builder()
            .url("$VERTEX_BASE/models/$VERTEX_MODEL:generateContent")
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        Log.i(TAG, "Vertex text translate start chars=${text.length} dir=$direction history=${history.size}")
        val raw = executeCancellable(request, "Vertex AI")
        val content = extractFirstGeminiText(raw)
        return parseResultJson(content, direction)
    }

    private suspend fun translateWithGroq(
        text: String,
        direction: TextDirection,
        history: List<TextMessage>,
        settings: TranslationSettings,
        apiKey: String,
    ): Pair<Speaker, String> {
        val dirInstruction = when (direction) {
            TextDirection.EN_TO_VI -> "Source language is English (en). Target language is Vietnamese (vi)."
            TextDirection.VI_TO_EN -> "Source language is Vietnamese (vi). Target language is English (en)."
            TextDirection.AUTO -> "Auto-detect whether the current message is English (en) or Vietnamese (vi), and translate it into the other language."
        }
        val systemText = buildString {
            appendLine("You are an expert English-Vietnamese chat translator.")
            appendLine(dirInstruction)
            appendLine(settings.buildPromptGuidance())
            append("Return ONLY valid JSON: {\"detectedSourceLang\":\"en\"|\"vi\",\"translation\":\"...\"}.")
        }
        val userText = buildString {
            if (history.isNotEmpty()) {
                appendLine("Recent chat context:")
                for (msg in history) {
                    val tag = if (msg.sourceLang == Speaker.ENGLISH) "EN->VI" else "VI->EN"
                    appendLine("[$tag] ${msg.sourceText} => ${msg.translatedText}")
                }
                appendLine()
            }
            append(text)
        }
        val payload = JSONObject()
            .put("model", GROQ_MODEL)
            .put("temperature", 0.2)
            .put("max_tokens", 1024)
            .put("reasoning_effort", "none")
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemText))
                    .put(JSONObject().put("role", "user").put("content", userText)),
            )

        val request = Request.Builder()
            .url(GROQ_URL)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        Log.i(TAG, "Groq text translate start chars=${text.length}")
        val raw = executeCancellable(request, "Groq")
        val content = JSONObject(raw)
            .optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
        return parseResultJson(content, direction)
    }

    private suspend fun executeCancellable(request: Request, label: String): String =
        suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val raw = res.body?.string().orEmpty()
                        if (!res.isSuccessful) {
                            val msg = try {
                                JSONObject(raw).optJSONObject("error")?.optString("message")
                            } catch (_: Throwable) {
                                null
                            }
                            val err = IllegalStateException(
                                msg?.ifBlank { null } ?: "$label HTTP ${res.code}",
                            )
                            if (cont.isActive) cont.resumeWithException(err)
                            return
                        }
                        if (cont.isActive) cont.resume(raw)
                    }
                }
            })
        }

    companion object {
        private const val TAG = "TextTranslation"
        private const val VERTEX_BASE = "https://aiplatform.googleapis.com/v1/publishers/google"
        private const val VERTEX_MODEL = "gemini-3.1-flash-lite"
        private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
        private const val GROQ_STT_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
        private const val GROQ_STT_MODEL = "whisper-large-v3-turbo"
        private const val GROQ_MODEL = "qwen/qwen3.6-27b"
        private const val CONTEXT_TURNS = 6
        private const val MIN_PCM_BYTES = 16_000 * 2 / 5 // 200 ms
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        internal fun parseAudioResultJson(
            rawText: String,
            direction: TextDirection,
        ): Triple<Speaker, String, String> {
            val cleaned = rawText.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            var detectedCode = ""
            var source = ""
            var translation = ""
            try {
                val obj = JSONObject(cleaned)
                detectedCode = obj.optString("detectedSourceLang").trim().lowercase()
                source = obj.optString("source").trim()
                translation = obj.optString("translation").trim()
            } catch (_: Throwable) {
                detectedCode = extractJsonField(cleaned, "detectedSourceLang").orEmpty().trim().lowercase()
                source = extractJsonField(cleaned, "source").orEmpty().trim()
                translation = extractJsonField(cleaned, "translation").orEmpty().trim()
            }
            val speaker = when (direction) {
                TextDirection.EN_TO_VI -> Speaker.ENGLISH
                TextDirection.VI_TO_EN -> Speaker.VIETNAMESE
                TextDirection.AUTO -> if (detectedCode == "vi") Speaker.VIETNAMESE else Speaker.ENGLISH
            }
            return Triple(speaker, source, translation)
        }

        internal fun parseResultJson(
            rawText: String,
            direction: TextDirection,
        ): Pair<Speaker, String> {
            val cleaned = rawText.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            var detectedCode = ""
            var translation = ""
            try {
                val obj = JSONObject(cleaned)
                detectedCode = obj.optString("detectedSourceLang").trim().lowercase()
                translation = obj.optString("translation").trim()
            } catch (_: Throwable) {
                detectedCode = extractJsonField(cleaned, "detectedSourceLang").orEmpty().trim().lowercase()
                translation = extractJsonField(cleaned, "translation")?.trim() ?: cleaned
            }
            val speaker = when (direction) {
                TextDirection.EN_TO_VI -> Speaker.ENGLISH
                TextDirection.VI_TO_EN -> Speaker.VIETNAMESE
                TextDirection.AUTO -> if (detectedCode == "vi") Speaker.VIETNAMESE else Speaker.ENGLISH
            }
            return speaker to translation
        }

        private fun extractJsonField(json: String, field: String): String? {
            val pattern = Regex(""""$field"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
            return raw
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\\\", "\\")
        }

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
    }
}
