package com.example.translator.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Always-on 16 kHz capture for a pre-warmed mic. PCM is forwarded only while
 * [setForwarding] is true; otherwise buffers are drained in memory (never to disk)
 * so AEC stays locked to playback.
 */
class PcmRecorder(
    private val onChunk: (ByteArray) -> Unit,
    private val onLevel: (Float) -> Unit = {},
) {
    @Volatile
    private var recording = false
    private val forwarding = AtomicBoolean(false)
    private var thread: Thread? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (recording) return
        recording = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            runLoop()
        }, "pcm-recorder").also { it.start() }
    }

    fun setForwarding(enabled: Boolean) {
        forwarding.set(enabled)
        if (!enabled) onLevel(0f)
    }

    fun stop() {
        forwarding.set(false)
        onLevel(0f)
        recording = false
        thread?.join(500)
        thread = null
    }

    fun release() {
        stop()
    }

    @SuppressLint("MissingPermission")
    private fun runLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            Log.e(TAG, "Invalid AudioRecord buffer size: $minBuf")
            recording = false
            return
        }
        val chunkBytes = SAMPLE_RATE * BYTES_PER_SAMPLE / CHUNKS_PER_SECOND
        val bufferSize = maxOf(minBuf, chunkBytes * 2)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create AudioRecord", t)
            recording = false
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord not initialized")
            record.release()
            recording = false
            return
        }
        attachEffects(record.audioSessionId)
        val buffer = ByteArray(chunkBytes)
        try {
            record.startRecording()
            while (recording) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0 && recording && forwarding.get()) {
                    val copy = buffer.copyOf(read)
                    onLevel(PcmAudioUtils.rmsNormalized(copy))
                    onChunk(copy)
                } else if (read < 0) {
                    Log.w(TAG, "AudioRecord read error: $read")
                    break
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord loop failed", t)
        } finally {
            try {
                record.stop()
            } catch (_: Throwable) {
            }
            releaseEffects()
            record.release()
        }
    }

    private fun attachEffects(sessionId: Int) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Audio effects unavailable", t)
        }
    }

    private fun releaseEffects() {
        echoCanceler?.release()
        noiseSuppressor?.release()
        agc?.release()
        echoCanceler = null
        noiseSuppressor = null
        agc = null
    }

    companion object {
        private const val TAG = "PcmRecorder"
        const val SAMPLE_RATE = 16_000
        private const val BYTES_PER_SAMPLE = 2
        private const val CHUNKS_PER_SECOND = 20
    }
}
