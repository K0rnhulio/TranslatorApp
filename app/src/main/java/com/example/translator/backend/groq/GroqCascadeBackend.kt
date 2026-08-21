package com.example.translator.backend.groq

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.Speaker
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Consecutive cascade:
 * Groq Whisper Large V3 Turbo → Groq Qwen → Cartesia Sonic TTS.
 *
 * Groq decommissioned `qwen-2.5-32b`; `qwen/qwen3.6-27b` is the hosted Qwen
 * replacement, with reasoning disabled for low latency.
 */
class GroqCascadeBackend(
    private val groqApiKey: String,
    private val cartesiaApiKey: String,
    private val listener: TranslationBackendListener,
) : TranslationBackend {

    override val id: String = "groq-cascade"
    override val isConfigured: Boolean
        get() = groqApiKey.isNotBlank() && cartesiaApiKey.isNotBlank()
    override val configurationHint: String =
        "Put GROQ_API_KEY and CARTESIA_API_KEY in local.properties, then rebuild."
    override val isReady: Boolean get() = ready.get()

    private val main = Handler(Looper.getMainLooper())
    private val ready = AtomicBoolean(false)
    private val pcmLock = Any()
    private val pcm = ByteArrayOutputStream()
    private val turnSeq = AtomicInteger(0)
    private var speaker: Speaker? = null
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "groq-cascade").apply { isDaemon = true }
    }

    private val http = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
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

    override fun beginUtterance(source: Speaker) {
        speaker = source
        turnSeq.incrementAndGet()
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
        Log.i(TAG, "endUtterance side=$side pcm=${captured.size} turn=$id")
        worker.execute {
            if (id != turnSeq.get()) {
                Log.w(TAG, "skip stale turn $id")
                return@execute
            }
            runCascade(id, side, captured)
        }
    }

    override fun disconnect() {
        ready.set(false)
        turnSeq.incrementAndGet()
        synchronized(pcmLock) { pcm.reset() }
    }

    override fun shutdown() {
        disconnect()
        worker.shutdownNow()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    private fun runCascade(id: Int, side: Speaker, pcm16k: ByteArray) {
        try {
            Log.i(TAG, "cascade start pcm=${pcm16k.size}")
            if (pcm16k.size < MIN_PCM_BYTES) {
                Log.w(TAG, "Utterance too short (${pcm16k.size} bytes)")
                emit { listener.onError("Hold a bit longer and speak") }
                emit { listener.onTurnComplete() }
                return
            }
            val sourceLang = if (side == Speaker.ENGLISH) "en" else "vi"
            val targetLang = if (side == Speaker.ENGLISH) "vi" else "en"
            val sourceName = if (side == Speaker.ENGLISH) "English" else "Vietnamese"
            val targetName = if (side == Speaker.ENGLISH) "Vietnamese" else "English"

            var sourceText = transcribe(pcm16k, sourceLang).trim()
            if (sourceText.isEmpty()) {
                sourceText = transcribe(pcm16k, language = null).trim()
            }
            Log.i(TAG, "STT: $sourceText")
            if (id != turnSeq.get()) return
            if (sourceText.isEmpty()) {
                emit { listener.onError("No speech detected") }
                emit { listener.onTurnComplete() }
                return
            }
            emit { listener.onInputTranscript(sourceText) }

            val translated = translate(sourceText, sourceName, targetName).trim()
            Log.i(TAG, "MT: $translated")
            if (id != turnSeq.get()) return
            if (translated.isEmpty()) {
                emit { listener.onError("Empty translation") }
                emit { listener.onTurnComplete() }
                return
            }
            emit { listener.onOutputTranscript(translated) }

            val audio = synthesize(translated, targetLang)
            Log.i(TAG, "TTS bytes=${audio.size}")
            if (id != turnSeq.get()) return
            if (audio.isNotEmpty()) {
                listener.onAudio(audio, OUTPUT_SAMPLE_RATE)
            } else {
                emit { listener.onError("No audio from Cartesia") }
            }
            emit {
                listener.onGenerationComplete()
                listener.onTurnComplete()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Cascade failed", t)
            emit { listener.onError(t.message ?: "Translation failed") }
            emit { listener.onTurnComplete() }
        }
    }

    private fun transcribe(pcm16k: ByteArray, language: String?): String {
        Log.i(TAG, "STT start lang=$language wav=${pcm16k.size + 44}")
        val wav = pcmToWav(pcm16k, 16_000)
        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", STT_MODEL)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
        if (language != null) {
            builder.addFormDataPart("language", language)
        }
        val body = builder
            .addFormDataPart(
                "file",
                "speech.wav",
                wav.toRequestBody("audio/wav".toMediaType()),
            )
            .build()
        val request = Request.Builder()
            .url("$GROQ_BASE/audio/transcriptions")
            .header("Authorization", "Bearer $groqApiKey")
            .post(body)
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            Log.i(TAG, "STT HTTP ${response.code} ${raw.take(180)}")
            if (!response.isSuccessful) {
                throw IllegalStateException(groqError(raw, response.code))
            }
            return JSONObject(raw).optString("text")
        }
    }

    private fun translate(source: String, sourceName: String, targetName: String): String {
        val payload = JSONObject()
            .put("model", TRANSLATE_MODEL)
            .put("temperature", 0.3)
            .put("max_tokens", 512)
            .put("reasoning_effort", "none")
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", TRANSLATE_SYSTEM),
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "content",
                                "Source language: $sourceName\nTarget language: $targetName\n\n$source",
                            ),
                    ),
            )
        val request = Request.Builder()
            .url("$GROQ_BASE/chat/completions")
            .header("Authorization", "Bearer $groqApiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Log.i(TAG, "MT start")
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            Log.i(TAG, "MT HTTP ${response.code} ${raw.take(220)}")
            if (!response.isSuccessful) {
                throw IllegalStateException(groqError(raw, response.code))
            }
            val content = JSONObject(raw)
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            return stripThinking(content)
        }
    }

    private fun synthesize(text: String, language: String): ByteArray {
        val voiceId = if (language == "vi") TTS_VOICE_VI else TTS_VOICE_EN
        val payload = JSONObject()
            .put("model_id", TTS_MODEL)
            .put("transcript", text)
            .put("voice", JSONObject().put("id", voiceId))
            .put("language", language)
            .put(
                "generation_config",
                JSONObject()
                    .put("speed", 1)
                    .put("volume", 1),
            )
            .put(
                "output_format",
                JSONObject()
                    .put("container", "raw")
                    .put("encoding", "pcm_s16le")
                    .put("sample_rate", OUTPUT_SAMPLE_RATE),
            )
        val request = Request.Builder()
            .url(CARTESIA_TTS)
            .header("Authorization", "Bearer $cartesiaApiKey")
            .header("Cartesia-Version", CARTESIA_VERSION)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Log.i(TAG, "TTS start lang=$language voice=$voiceId")
        http.newCall(request).execute().use { response ->
            val body = response.body ?: throw IllegalStateException("Empty TTS body")
            if (!response.isSuccessful) {
                val err = body.string()
                Log.e(TAG, "TTS HTTP ${response.code} $err")
                throw IllegalStateException(cartesiaError(err, response.code))
            }
            val bytes = body.bytes()
            Log.i(TAG, "TTS HTTP ${response.code} bytes=${bytes.size}")
            return bytes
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
        private const val TAG = "GroqCascade"
        private const val GROQ_BASE = "https://api.groq.com/openai/v1"
        private const val STT_MODEL = "whisper-large-v3-turbo"
        private const val TRANSLATE_MODEL = "qwen/qwen3.6-27b"
        private const val TTS_MODEL = "sonic-3.5"
        // Skylar is native en-US. Using her for Vietnamese produces an English accent.
        private const val TTS_VOICE_EN = "db6b0ed5-d5d3-463d-ae85-518a07d3c2b4"
        // Lien is native southern Vietnamese (vi-VN).
        private const val TTS_VOICE_VI = "8e8f222d-c817-4cc5-822b-8bf76ca7e98d"
        private const val CARTESIA_TTS = "https://api.cartesia.ai/tts/bytes"
        private const val CARTESIA_VERSION = "2026-08-14"
        private const val OUTPUT_SAMPLE_RATE = 24_000
        private const val MIN_PCM_BYTES = 16_000 * 2 / 5
        private val TRANSLATE_SYSTEM = """
You are a professional consecutive interpreter for English and Vietnamese.
Return ONLY the translation of the current utterance.
No quotes, labels, romanization, or commentary.
Vietnamese must be natural and conversational, with correct pronouns and honorifics (bạn, mình, tôi, anh, chị, em) from context.
Preserve tone and intent.
""".trim()

        private fun stripThinking(text: String): String {
            var out = text.trim()
            val think = Regex("(?s)<think>.*?</think>")
            out = think.replace(out, "").trim()
            return out
        }

        private fun groqError(raw: String, code: Int): String {
            val msg = try {
                JSONObject(raw).optJSONObject("error")?.optString("message")
            } catch (_: Throwable) {
                null
            }
            return msg?.ifBlank { null } ?: "Groq HTTP $code"
        }

        private fun cartesiaError(raw: String, code: Int): String {
            val msg = try {
                JSONObject(raw).optString("error").ifBlank {
                    JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                }
            } catch (_: Throwable) {
                raw.take(180)
            }
            return msg.ifBlank { "Cartesia HTTP $code" }
        }

        internal fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
            val channels = 1
            val bits = 16
            val byteRate = sampleRate * channels * bits / 8
            val dataSize = pcm.size
            val out = ByteArray(44 + dataSize)
            val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataSize)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort((channels * bits / 8).toShort())
            header.putShort(bits.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataSize)
            System.arraycopy(pcm, 0, out, 44, dataSize)
            return out
        }
    }
}
