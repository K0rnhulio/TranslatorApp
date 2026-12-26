package com.example.translator.backend.gemini

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.example.translator.backend.TranslationBackend
import com.example.translator.backend.TranslationBackendListener
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.TranslationSettings
import com.example.translator.model.VoiceGender
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pre-warmed persistent Vertex AI Gemini Live session.
 * VAD is disabled so Push-to-Talk owns turn boundaries.
 */
class GeminiLiveBackend(
    private val apiKey: String,
    private val projectId: String,
    private val listener: TranslationBackendListener,
) : TranslationBackend {

    override val id: String = "vertex-gemini-live"
    override val displayName: String = "Gemini Live"
    override val isConfigured: Boolean
        get() = apiKey.isNotBlank() && projectId.isNotBlank()
    override val configurationHint: String =
        "Put GEMINI_API_KEY and GOOGLE_CLOUD_PROJECT in local.properties, then rebuild."
    override val isReady: Boolean get() = setupDone.get()

    private val main = Handler(Looper.getMainLooper())
    private val opened = AtomicBoolean(false)
    private val setupDone = AtomicBoolean(false)
    private val generation = AtomicInteger(0)

    private val http = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var currentSettings: TranslationSettings = TranslationSettings()

    private val outbound = LinkedBlockingQueue<Outgoing>(256)
    private val sending = AtomicBoolean(false)
    private val rotating = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)
    private var sender: Thread? = null
    private val promoteLock = Any()
    @Volatile private var pendingSocket: WebSocket? = null
    @Volatile private var pendingGen: Int = 0

    private sealed interface Outgoing {
        data object Start : Outgoing
        class Audio(val pcm: ByteArray) : Outgoing
        data object End : Outgoing
    }

    override fun connect() {
        if (!isConfigured) {
            emit { listener.onError("Missing GEMINI_API_KEY") }
            return
        }
        val gen = generation.incrementAndGet()
        closeSocket()
        opened.set(false)
        setupDone.set(false)
        emit { listener.onConnecting() }
        Log.i(TAG, "Connecting gen=$gen model=$MODEL")
        val url = "$WS_URL?key=${apiKey.trim()}"
        socket = http.newWebSocket(Request.Builder().url(url).build(), SocketListener(gen))
        startSender()
    }

    override fun updateContext(history: List<ConversationTurn>, settings: TranslationSettings) {
        val changed = settings.tone != currentSettings.tone ||
            settings.voiceGender != currentSettings.voiceGender ||
            settings.aboutMe != currentSettings.aboutMe ||
            settings.interlocutor != currentSettings.interlocutor ||
            settings.situation != currentSettings.situation ||
            settings.conversationContext != currentSettings.conversationContext
        currentSettings = settings
        if (changed && setupDone.get()) {
            rotateSession()
        }
    }

    override fun beginUtterance(source: Speaker) {
        busy.set(true)
        outbound.offer(Outgoing.Start)
    }

    override fun sendPcm16k(pcm: ByteArray) {
        if (pcm.isEmpty() || !setupDone.get()) return
        outbound.offer(Outgoing.Audio(pcm))
    }

    override fun endUtterance() {
        outbound.offer(Outgoing.End)
    }

    override fun cancelTurn() {
        outbound.clear()
        busy.set(false)
        if (setupDone.get()) {
            rotateSession()
        }
    }

    override fun rotateSession() {
        if (!isConfigured || !setupDone.get()) return
        if (!rotating.compareAndSet(false, true)) return
        val newGen = generation.get() + 1
        Log.i(TAG, "Hot-rotating session to gen=$newGen")
        val url = "$WS_URL?key=${apiKey.trim()}"
        pendingGen = newGen
        pendingSocket = http.newWebSocket(
            Request.Builder().url(url).build(),
            SocketListener(newGen, standby = true),
        )
    }

    override fun notifyIdle() {
        busy.set(false)
        tryPromote()
    }

    override fun disconnect() {
        generation.incrementAndGet()
        rotating.set(false)
        pendingSocket?.cancel()
        pendingSocket = null
        closeSocket()
    }

    private fun closeSocket() {
        setupDone.set(false)
        opened.set(false)
        outbound.clear()
        sending.set(false)
        sender?.interrupt()
        sender = null
        socket?.close(1000, "client close")
        socket?.cancel()
        socket = null
    }

    private fun startSender() {
        if (sending.getAndSet(true)) return
        sender = Thread({
            while (sending.get()) {
                val item = try {
                    outbound.poll(50, TimeUnit.MILLISECONDS) ?: continue
                } catch (_: InterruptedException) {
                    break
                }
                if (!opened.get()) continue
                writeOutgoing(item)
            }
        }, "gemini-sender").also { it.start() }
    }

    private fun writeOutgoing(item: Outgoing) {
        when (item) {
            Outgoing.Start -> sendJson(
                JSONObject().put(
                    "realtimeInput",
                    JSONObject().put("activityStart", JSONObject()),
                ),
            )
            is Outgoing.Audio -> {
                val encoded = Base64.encodeToString(item.pcm, Base64.NO_WRAP)
                sendJson(
                    JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "audio",
                            JSONObject()
                                .put("data", encoded)
                                .put("mimeType", "audio/pcm;rate=16000"),
                        ),
                    ),
                )
            }
            Outgoing.End -> sendJson(
                JSONObject().put(
                    "realtimeInput",
                    JSONObject().put("activityEnd", JSONObject()),
                ),
            )
        }
    }

    override fun shutdown() {
        disconnect()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun tryPromote() {
        if (pendingSocket == null || busy.get()) return
        synchronized(promoteLock) {
            val socketToPromote = pendingSocket ?: return
            if (busy.get()) return
            pendingSocket = null
            val old = socket
            socket = socketToPromote
            generation.set(pendingGen)
            opened.set(true)
            setupDone.set(true)
            rotating.set(false)
            Log.i(TAG, "Hot-rotate promoted gen=$pendingGen")
            try {
                old?.close(1000, "rotated")
            } catch (_: Throwable) {
            }
        }
    }

    private fun abortRotate() {
        pendingSocket?.cancel()
        pendingSocket = null
        rotating.set(false)
    }

    private fun sendJson(body: JSONObject) {
        val ws = socket ?: return
        if (!opened.get()) return
        val ok = ws.send(body.toString())
        if (!ok) {
            Log.w(TAG, "WebSocket send queue full")
            emit { listener.onDisconnected("send queue full") }
        }
    }

    private inner class SocketListener(
        private val gen: Int,
        private val standby: Boolean = false,
    ) : WebSocketListener() {
        private fun isCurrent(): Boolean = gen == generation.get()

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!standby && !isCurrent()) return
            if (!standby) opened.set(true)
            Log.i(TAG, "WebSocket open standby=$standby gen=$gen")
            webSocket.send(setupMessage().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (standby && !isCurrent()) {
                handleStandby(webSocket, text)
                return
            }
            if (!isCurrent()) return
            handleMessage(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
            onMessage(webSocket, bytes.utf8())
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (standby && !isCurrent()) {
                Log.w(TAG, "Hot-rotate failed: ${t.message}")
                abortRotate()
                return
            }
            if (!isCurrent()) return
            setupDone.set(false)
            opened.set(false)
            val detail = t.message ?: "WebSocket failure"
            Log.e(TAG, "WebSocket failure: $detail", t)
            if (isFatal(detail)) {
                emit { listener.onError(detail) }
            } else {
                emit { listener.onDisconnected(detail) }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (!standby) Log.w(TAG, "WebSocket closing $code $reason")
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (standby && !isCurrent()) {
                if (pendingSocket === webSocket) abortRotate()
                return
            }
            if (!isCurrent()) return
            setupDone.set(false)
            opened.set(false)
            val detail = reason.ifBlank { "closed $code" }
            Log.w(TAG, "WebSocket closed $code $detail")
            if (isFatal(detail)) {
                emit { listener.onError(detail) }
            } else {
                emit { listener.onDisconnected(detail) }
            }
        }
    }

    private fun handleStandby(webSocket: WebSocket, text: String) {
        val json = try {
            JSONObject(text)
        } catch (_: Throwable) {
            return
        }
        if (json.has("setupComplete")) {
            Log.i(TAG, "Hot-rotate setupComplete")
            if (pendingSocket == null) pendingSocket = webSocket
            tryPromote()
        } else if (json.has("error")) {
            Log.w(TAG, "Hot-rotate error: $text")
            abortRotate()
        }
    }

    private fun handleMessage(text: String) {
        val json = try {
            JSONObject(text)
        } catch (_: Throwable) {
            return
        }
        when {
            json.has("setupComplete") -> {
                setupDone.set(true)
                Log.i(TAG, "setupComplete")
                emit { listener.onReady() }
            }
            json.has("goAway") -> emit { listener.onDisconnected("goAway") }
            json.has("serverContent") -> handleServerContent(json.getJSONObject("serverContent"))
            json.has("error") -> {
                val message = json.optJSONObject("error")
                    ?.optString("message")
                    .orEmpty()
                    .ifBlank { json.toString() }
                Log.e(TAG, "Live error: $message")
                emit { listener.onError(message) }
            }
            else -> Log.d(TAG, "Live message: ${text.take(180)}")
        }
    }

    private fun handleServerContent(content: JSONObject) {
        if (content.optBoolean("interrupted", false)) {
            emit { listener.onInterrupted() }
        }
        content.optJSONObject("inputTranscription")?.optString("text")
            ?.takeIf { it.isNotEmpty() }
            ?.let { chunk -> emit { listener.onInputTranscript(chunk) } }
        content.optJSONObject("outputTranscription")?.optString("text")
            ?.takeIf { it.isNotEmpty() }
            ?.let { chunk -> emit { listener.onOutputTranscript(chunk) } }

        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                val data = inline?.optString("data").orEmpty().ifBlank { part.optString("data") }
                if (data.isBlank()) continue
                val pcm = try {
                    Base64.decode(data, Base64.DEFAULT)
                } catch (_: Throwable) {
                    continue
                }
                if (pcm.isNotEmpty()) {
                    listener.onAudio(pcm, OUTPUT_SAMPLE_RATE)
                }
            }
        }
        if (content.optBoolean("generationComplete", false)) {
            emit { listener.onGenerationComplete() }
        }
        if (content.optBoolean("turnComplete", false)) {
            emit { listener.onTurnComplete() }
        }
    }

    private fun emit(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post(block)
        }
    }

    private fun setupMessage(): JSONObject {
        val voiceName = if (currentSettings.voiceGender == VoiceGender.MALE) "Charon" else "Aoede"
        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            .put(
                "speechConfig",
                JSONObject().put(
                    "voiceConfig",
                    JSONObject().put(
                        "prebuiltVoiceConfig",
                        JSONObject().put("voiceName", voiceName),
                    ),
                ),
            )
        val instruction = "$SYSTEM_INSTRUCTION\n${currentSettings.buildPromptGuidance()}"
        val modelResource = "projects/${projectId.trim()}/locations/$REGION/publishers/google/models/$MODEL"
        return JSONObject().put(
            "setup",
            JSONObject()
                .put("model", modelResource)
                .put("generationConfig", generationConfig)
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", instruction)),
                    ),
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
                .put(
                    "realtimeInputConfig",
                    JSONObject().put(
                        "automaticActivityDetection",
                        JSONObject().put("disabled", true),
                    ),
                )
                .put(
                    "contextWindowCompression",
                    JSONObject()
                        .put("triggerTokens", 8_000)
                        .put("slidingWindow", JSONObject().put("targetTokens", 4_000)),
                ),
        )
    }

    private fun isFatal(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("credit") ||
            lower.contains("billing") ||
            lower.contains("prepayment") ||
            lower.contains("api_key") ||
            lower.contains("api key") ||
            lower.contains("permission") ||
            lower.contains("blocked") ||
            lower.contains("not found") ||
            lower.contains("403") ||
            lower.contains("401")
    }

    companion object {
        private const val TAG = "GeminiLiveBackend"
        private const val REGION = "us-west1"
        private const val MODEL = "gemini-live-2.5-flash-native-audio"
        private const val OUTPUT_SAMPLE_RATE = 24_000
        private const val WS_URL =
            "wss://$REGION-aiplatform.googleapis.com/ws/google.cloud.aiplatform.v1beta1.LlmBidiService/BidiGenerateContent"

        private val SYSTEM_INSTRUCTION = """
You are ONLY a consecutive speech translator sitting between an English speaker and a Vietnamese speaker at a table.

Output:
- NEVER answer questions, converse, greet, confirm, apologize, explain, or repeat the source language.
- English speech → speak ONLY the natural Vietnamese translation.
- Vietnamese speech → speak ONLY the natural English translation.

Vietnamese quality:
- Conversational, spoken Vietnamese — not textbook or overly formal.
- Keep the speaker's intent, urgency, and politeness level.

Translate only the current utterance. If the audio is silence or noise, say nothing.
""".trim()
    }
}
