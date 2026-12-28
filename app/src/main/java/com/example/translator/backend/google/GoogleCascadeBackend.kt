package com.example.translator.backend.google

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.example.translator.audio.PcmAudioUtils
import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.TranslationSettings
import com.example.translator.model.VoiceGender
import com.example.translator.model.VoiceQuality
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Low-latency 100% Google Cloud consecutive full-clip cascade (billed via Vertex AI + Cloud TTS):
 *  1. Vertex AI Gemini 3.1 Flash Lite (`streamGenerateContent?alt=sse`) with "translation" ordered
 *     FIRST in the JSON schema.
 *  2. The instant the "translation" string closes in the SSE stream, full-clip Cloud TTS
 *     (Neural2 ~200 ms or Chirp 3 HD ~650 ms) launches in parallel while "source" finishes streaming.
 *  3. Automatic fallback to Vertex AI Gemini 3.8 Flash Lite TTS if Cloud TTS is unavailable.
 */
class GoogleCascadeBackend(
    private val geminiApiKey: String,
    private val cloudTtsApiKey: String,
    private val listener: TranslationBackendListener,
) : TranslationBackend {

    override val id: String = "google-cascade"
    override val displayName: String
        get() = if (cloudTtsApiKey.isNotBlank()) "Google Cloud" else "Google Vertex"
    override val isConfigured: Boolean
        get() = geminiApiKey.isNotBlank()
    override val configurationHint: String =
        "Put GEMINI_API_KEY (and optional GOOGLE_CLOUD_TTS_KEY) in local.properties, then rebuild."
    override val isReady: Boolean get() = ready.get()

    private val main = Handler(Looper.getMainLooper())
    private val ready = AtomicBoolean(false)
    private val pcmLock = Any()
    private val pcm = ByteArrayOutputStream()
    private val turnSeq = AtomicInteger(0)
    private val activeGeminiCall = AtomicReference<Call?>(null)
    private val activeTtsCall = AtomicReference<Call?>(null)
    @Volatile private var speaker: Speaker? = null
    @Volatile private var recentHistory: List<ConversationTurn> = emptyList()
    @Volatile private var currentSettings: TranslationSettings = TranslationSettings()

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "google-cascade").apply { isDaemon = true }
    }
    private val ttsWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "google-tts").apply { isDaemon = true }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    override fun connect() {
        if (!isConfigured) {
            emit { listener.onError(configurationHint) }
            return
        }
        emit { listener.onConnecting() }
        ready.set(true)
        emit { listener.onReady() }
    }

    override fun updateContext(history: List<ConversationTurn>, settings: TranslationSettings) {
        recentHistory = history.takeLast(CONTEXT_TURNS)
        currentSettings = settings
    }

    override fun beginUtterance(source: Speaker) {
        speaker = source
        turnSeq.incrementAndGet()
        cancelActiveCalls()
        synchronized(pcmLock) { pcm.reset() }
    }

    override fun sendPcm16k(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(pcmLock) { this.pcm.write(pcm) }
    }

    override fun endUtterance() {
        val side = speaker
        if (side == null) {
            Log.w(TAG, "endUtterance with no speaker")
            emit { listener.onError("No speaker") }
            emit { listener.onTurnComplete() }
            return
        }
        val captured = synchronized(pcmLock) { pcm.toByteArray() }
        val id = turnSeq.get()
        val historySnapshot = recentHistory
        val settingsSnapshot = currentSettings
        Log.i(TAG, "endUtterance side=$side pcm=${captured.size} turn=$id")
        worker.execute {
            if (id != turnSeq.get()) {
                Log.w(TAG, "skip stale turn $id")
                return@execute
            }
            runCascade(id, side, captured, historySnapshot, settingsSnapshot)
        }
    }

    override fun cancelTurn() {
        turnSeq.incrementAndGet()
        cancelActiveCalls()
        synchronized(pcmLock) { pcm.reset() }
    }

    override fun disconnect() {
        ready.set(false)
        cancelTurn()
    }

    override fun shutdown() {
        disconnect()
        worker.shutdownNow()
        ttsWorker.shutdownNow()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    private fun cancelActiveCalls() {
        activeGeminiCall.getAndSet(null)?.cancel()
        activeTtsCall.getAndSet(null)?.cancel()
    }

    private fun runCascade(
        id: Int,
        side: Speaker,
        pcm16k: ByteArray,
        history: List<ConversationTurn>,
        settings: TranslationSettings,
    ) {
        try {
            if (pcm16k.size < MIN_PCM_BYTES) {
                Log.w(TAG, "Utterance too short (${pcm16k.size} bytes)")
                emit { listener.onError("Hold a bit longer and speak") }
                emit { listener.onTurnComplete() }
                return
            }
            if (!PcmAudioUtils.hasSpeechEnergy(pcm16k)) {
                Log.w(TAG, "Audio below speech energy threshold")
                emit { listener.onError("No speech detected") }
                emit { listener.onTurnComplete() }
                return
            }

            val trimmedPcm = PcmAudioUtils.trimSilence(pcm16k)
            val sourceName = if (side == Speaker.ENGLISH) "English" else "Vietnamese"
            val targetName = if (side == Speaker.ENGLISH) "Vietnamese" else "English"
            val targetLang = if (side == Speaker.ENGLISH) "vi" else "en"

            var earlyTtsFuture: Future<ByteArray>? = null
            var earlyTranslationEmitted = false

            val (sourceText, translated) = streamTranscribeAndTranslate(
                id = id,
                pcm16k = trimmedPcm,
                sourceName = sourceName,
                targetName = targetName,
                history = history,
                settings = settings,
                onTranslationReady = { earlyTranslation ->
                    if (id == turnSeq.get() && earlyTranslation.isNotBlank() && earlyTtsFuture == null) {
                        earlyTranslationEmitted = true
                        emit { listener.onOutputTranscript(earlyTranslation) }
                        earlyTtsFuture = ttsWorker.submit<ByteArray> {
                            synthesize(earlyTranslation, targetLang, settings)
                        }
                    }
                },
            )
            if (id != turnSeq.get()) {
                earlyTtsFuture?.cancel(true)
                return
            }
            if (sourceText.isBlank() || translated.isBlank()) {
                earlyTtsFuture?.cancel(true)
                emit { listener.onError("No speech detected") }
                emit { listener.onTurnComplete() }
                return
            }
            Log.i(TAG, "STT+MT source='$sourceText' translated='$translated'")
            emit {
                listener.onInputTranscript(sourceText)
                if (!earlyTranslationEmitted) {
                    listener.onOutputTranscript(translated)
                }
            }

            val audioPcm = try {
                earlyTtsFuture?.get() ?: synthesize(translated, targetLang, settings)
            } catch (e: java.util.concurrent.ExecutionException) {
                throw (e.cause ?: e)
            }
            if (id != turnSeq.get()) return
            Log.i(TAG, "TTS pcmBytes=${audioPcm.size}")
            if (audioPcm.isNotEmpty()) {
                listener.onAudio(audioPcm, OUTPUT_SAMPLE_RATE)
            } else {
                emit { listener.onError("No audio from Google TTS") }
            }
            emit {
                listener.onGenerationComplete()
                listener.onTurnComplete()
            }
        } catch (t: Throwable) {
            if (id != turnSeq.get() || isCancellation(t)) {
                Log.i(TAG, "Turn $id cancelled")
                return
            }
            Log.e(TAG, "Google cascade failed", t)
            emit { listener.onError(t.message ?: "Translation failed") }
            emit { listener.onTurnComplete() }
        }
    }

    private fun streamTranscribeAndTranslate(
        id: Int,
        pcm16k: ByteArray,
        sourceName: String,
        targetName: String,
        history: List<ConversationTurn>,
        settings: TranslationSettings,
        onTranslationReady: (String) -> Unit,
    ): Pair<String, String> {
        val wav = PcmAudioUtils.pcmToWav(pcm16k, 16_000)
        val audioB64 = Base64.encodeToString(wav, Base64.NO_WRAP)

        val systemText = buildString {
            appendLine("You are a consecutive EN-VI interpreter. Output JSON with \"translation\" FIRST, then \"source\".")
            appendLine("Translate the audio into natural spoken target language; transcribe the audio verbatim in \"source\".")
            appendLine(settings.buildPromptGuidance())
            appendLine("Preserve exact meaning (do not invent words not spoken). Handle EN-VI code-switching naturally.")
            append("If there is no intelligible speech, return {\"translation\": \"\", \"source\": \"\"}.")
        }

        val promptText = buildString {
            if (history.isNotEmpty()) {
                appendLine("Recent context:")
                for (turn in history) {
                    val label = if (turn.speaker == Speaker.ENGLISH) "EN" else "VI"
                    appendLine("[$label] ${turn.sourceText} => ${turn.translatedText}")
                }
            }
            append("Source: $sourceName. Target: $targetName.")
        }

        val schema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("translation", JSONObject().put("type", "STRING"))
                    .put("source", JSONObject().put("type", "STRING")),
            )
            .put("propertyOrdering", JSONArray().put("translation").put("source"))
            .put("required", JSONArray().put("translation").put("source"))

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

        val request = try {
            Request.Builder()
                .url("$VERTEX_BASE/models/$AUDIO_MT_MODEL:streamGenerateContent?alt=sse")
                .header("x-goog-api-key", geminiApiKey.trim())
                .header("Content-Type", "application/json; charset=utf-8")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
        } catch (_: IllegalArgumentException) {
            throw IllegalStateException("Vertex AI API key format is invalid")
        }

        Log.i(TAG, "STT+MT SSE start model=$AUDIO_MT_MODEL wav=${wav.size} history=${history.size}")
        val call = http.newCall(request)
        activeGeminiCall.set(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string().orEmpty()
                    throw IllegalStateException(googleError(err, response.code, "Vertex AI"))
                }
                val body = response.body ?: return "" to ""
                val reader = body.charStream().buffered()
                val accumulated = StringBuilder()
                var translationFired = false

                while (true) {
                    if (id != turnSeq.get()) break
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val chunkText = try {
                        extractFirstText(data)
                    } catch (_: Throwable) {
                        ""
                    }
                    if (chunkText.isEmpty()) continue
                    accumulated.append(chunkText)
                    if (!translationFired) {
                        val readyTranslation = extractJsonStringField(accumulated.toString(), "translation")
                        if (readyTranslation != null) {
                            translationFired = true
                            val cleanTr = readyTranslation.trim()
                            Log.i(TAG, "SSE translation early ready: '$cleanTr'")
                            if (cleanTr.isNotEmpty()) {
                                onTranslationReady(cleanTr)
                            }
                        }
                    }
                }
                val fullText = accumulated.toString()
                if (fullText.isBlank()) return "" to ""
                return parseTranscriptJson(fullText)
            }
        } finally {
            activeGeminiCall.compareAndSet(call, null)
        }
    }

    private fun synthesize(
        text: String,
        targetLang: String,
        settings: TranslationSettings,
    ): ByteArray {
        if (cloudTtsApiKey.isNotBlank()) {
            try {
                return synthesizeCloudTts(text, targetLang, settings)
            } catch (t: Throwable) {
                if (isCancellation(t)) throw t
                Log.w(TAG, "Cloud TTS failed, falling back to Gemini TTS: ${t.message}")
            }
        }
        return synthesizeGeminiTts(text, settings)
    }

    private fun synthesizeCloudTts(
        text: String,
        targetLang: String,
        settings: TranslationSettings,
    ): ByteArray {
        val (languageCode, voiceName) = selectCloudVoice(
            targetLang = targetLang,
            gender = settings.voiceGender,
            quality = settings.voiceQuality,
        )

        val payload = JSONObject()
            .put("input", JSONObject().put("text", text))
            .put(
                "voice",
                JSONObject()
                    .put("languageCode", languageCode)
                    .put("name", voiceName),
            )
            .put(
                "audioConfig",
                JSONObject()
                    .put("audioEncoding", "LINEAR16")
                    .put("sampleRateHertz", OUTPUT_SAMPLE_RATE)
                    .put("speakingRate", settings.speechSpeed.toDouble().coerceIn(0.5, 2.0)),
            )

        val request = Request.Builder()
            .url("$CLOUD_TTS_URL?key=${cloudTtsApiKey.trim()}")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        Log.i(TAG, "Cloud TTS start voice=$voiceName rate=${settings.speechSpeed}")
        val raw = executeTtsCall(request, "Cloud TTS")
        val audioB64 = JSONObject(raw).optString("audioContent")
        if (audioB64.isBlank()) throw IllegalStateException("Empty audioContent from Cloud TTS")
        val decoded = Base64.decode(audioB64, Base64.DEFAULT)
        return PcmAudioUtils.extractPcmFromWav(decoded)
    }

    private fun synthesizeGeminiTts(
        text: String,
        settings: TranslationSettings,
    ): ByteArray {
        val voiceName = if (settings.voiceGender == VoiceGender.MALE) {
            GEMINI_TTS_VOICE_MALE
        } else {
            GEMINI_TTS_VOICE_FEMALE
        }
        val payload = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", text))),
                ),
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", voiceName),
                            ),
                        ),
                    ),
            )

        val request = try {
            Request.Builder()
                .url("$VERTEX_BASE/models/$GEMINI_TTS_MODEL:generateContent")
                .header("x-goog-api-key", geminiApiKey.trim())
                .header("Content-Type", "application/json; charset=utf-8")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
        } catch (_: IllegalArgumentException) {
            throw IllegalStateException("Vertex AI API key format is invalid")
        }

        Log.i(TAG, "Gemini TTS start model=$GEMINI_TTS_MODEL voice=$voiceName")
        val raw = executeTtsCall(request, "Gemini TTS")
        val audioB64 = extractFirstAudioBase64(raw)
        if (audioB64.isBlank()) throw IllegalStateException("Empty audio from Gemini TTS")
        val decoded = Base64.decode(audioB64, Base64.DEFAULT)
        return PcmAudioUtils.extractPcmFromWav(decoded)
    }

    private fun executeTtsCall(request: Request, label: String): String {
        val call = http.newCall(request)
        activeTtsCall.set(call)
        try {
            call.execute().use { response ->
                val raw = response.body?.string().orEmpty()
                Log.i(TAG, "$label HTTP ${response.code} len=${raw.length}")
                if (!response.isSuccessful) {
                    throw IllegalStateException(googleError(raw, response.code, label))
                }
                return raw
            }
        } finally {
            activeTtsCall.compareAndSet(call, null)
        }
    }

    private fun emit(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post(block)
        }
    }

    companion object {
        private const val TAG = "GoogleCascade"
        private const val VERTEX_BASE = "https://aiplatform.googleapis.com/v1/publishers/google"
        private const val CLOUD_TTS_URL = "https://texttospeech.googleapis.com/v1/text:synthesize"
        private const val AUDIO_MT_MODEL = "gemini-3.1-flash-lite"
        private const val GEMINI_TTS_MODEL = "gemini-3.8-flash-lite-tts"

        // Fast Neural2 voices (~150-300 ms, 1M free chars/month)
        private const val NEURAL2_EN_FEMALE = "en-US-Neural2-F"
        private const val NEURAL2_EN_MALE = "en-US-Neural2-D"
        private const val NEURAL2_VI_FEMALE = "vi-VN-Neural2-A"
        private const val NEURAL2_VI_MALE = "vi-VN-Neural2-D"

        // HD Chirp 3 voices (~650-900 ms)
        private const val CHIRP3_EN_FEMALE = "en-US-Chirp3-HD-Aoede"
        private const val CHIRP3_EN_MALE = "en-US-Chirp3-HD-Charon"
        private const val CHIRP3_VI_FEMALE = "vi-VN-Chirp3-HD-Aoede"
        private const val CHIRP3_VI_MALE = "vi-VN-Chirp3-HD-Schedar"

        private const val GEMINI_TTS_VOICE_FEMALE = "Aoede"
        private const val GEMINI_TTS_VOICE_MALE = "Charon"

        private const val OUTPUT_SAMPLE_RATE = 24_000
        private const val MIN_PCM_BYTES = 16_000 * 2 / 5 // 200 ms
        private const val CONTEXT_TURNS = 6
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        internal fun selectCloudVoice(
            targetLang: String,
            gender: VoiceGender,
            quality: VoiceQuality,
        ): Pair<String, String> = when (quality) {
            VoiceQuality.FAST -> when {
                targetLang == "vi" && gender == VoiceGender.MALE -> "vi-VN" to NEURAL2_VI_MALE
                targetLang == "vi" -> "vi-VN" to NEURAL2_VI_FEMALE
                gender == VoiceGender.MALE -> "en-US" to NEURAL2_EN_MALE
                else -> "en-US" to NEURAL2_EN_FEMALE
            }
            VoiceQuality.HD -> when {
                targetLang == "vi" && gender == VoiceGender.MALE -> "vi-VN" to CHIRP3_VI_MALE
                targetLang == "vi" -> "vi-VN" to CHIRP3_VI_FEMALE
                gender == VoiceGender.MALE -> "en-US" to CHIRP3_EN_MALE
                else -> "en-US" to CHIRP3_EN_FEMALE
            }
        }

        internal fun parseTranscriptJson(rawText: String): Pair<String, String> {
            val cleaned = rawText.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            try {
                val obj = JSONObject(cleaned)
                val src = obj.optString("source").trim()
                val tr = obj.optString("translation").trim()
                if (src.isNotEmpty() || tr.isNotEmpty()) return src to tr
            } catch (_: Throwable) {
                // Fallback below handles JVM unit test org.json stubs and minor formatting drift.
            }
            val src = extractJsonStringField(cleaned, "source")
            val tr = extractJsonStringField(cleaned, "translation")
            return if (src != null || tr != null) {
                src.orEmpty().trim() to tr.orEmpty().trim()
            } else {
                "" to cleaned
            }
        }

        internal fun extractJsonStringField(json: String, field: String): String? {
            val pattern = Regex(""""$field"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
            return raw
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\\\", "\\")
        }

        private fun extractFirstText(raw: String): String {
            val parts = JSONObject(raw)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return ""
            for (i in 0 until parts.length()) {
                val text = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (text.isNotBlank()) return text
            }
            return ""
        }

        private fun extractFirstAudioBase64(raw: String): String {
            val parts = JSONObject(raw)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return ""
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val data = inline.optString("data")
                if (data.isNotBlank()) return data
            }
            return ""
        }

        private fun googleError(raw: String, code: Int, label: String): String {
            val msg = try {
                JSONObject(raw).optJSONObject("error")?.optString("message")
            } catch (_: Throwable) {
                null
            }
            return msg?.ifBlank { null } ?: "$label HTTP $code"
        }

        private fun isCancellation(t: Throwable): Boolean =
            t is IOException && t.message?.contains("Canceled", ignoreCase = true) == true
    }
}
