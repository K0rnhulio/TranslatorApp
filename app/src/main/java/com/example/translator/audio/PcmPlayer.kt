package com.example.translator.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent 16-bit mono stream player. The AudioTrack stays open across turns
 * so capture and playback can run at the same time. PCM is never written to disk.
 */
class PcmPlayer(
    private val onFirstAudio: () -> Unit,
    private val onPlaybackFinished: () -> Unit,
) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val generationComplete = AtomicBoolean(false)
    private val firstAudioEmitted = AtomicBoolean(false)
    private val finishedEmitted = AtomicBoolean(false)

    @Volatile
    private var running = false

    @Volatile
    private var sampleRateHz = SAMPLE_RATE_24K
    private var thread: Thread? = null
    private var track: AudioTrack? = null

    fun prewarm(sampleRateHz: Int = SAMPLE_RATE_24K) {
        this.sampleRateHz = sampleRateHz
        if (running) return
        running = true
        resetTurnFlags()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            playLoop()
        }, "pcm-player").also { it.start() }
    }

    fun beginTurn() {
        queue.clear()
        resetTurnFlags()
    }

    fun enqueue(pcm: ByteArray) {
        if (!running || pcm.isEmpty()) return
        queue.offer(pcm)
    }

    fun markGenerationComplete() {
        generationComplete.set(true)
    }

    fun stopAndFlush() {
        running = false
        queue.clear()
        thread?.interrupt()
        thread?.join(400)
        thread = null
        releaseTrack()
    }

    private fun resetTurnFlags() {
        generationComplete.set(false)
        firstAudioEmitted.set(false)
        finishedEmitted.set(false)
    }

    private fun playLoop() {
        val created = createTrack(sampleRateHz) ?: run {
            emitFinished()
            return
        }
        track = created
        try {
            created.setVolume(AudioTrack.getMaxVolume())
            created.play()
            var quietSince = 0L
            while (running) {
                val chunk = try {
                    queue.poll(40, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (chunk != null) {
                    quietSince = 0L
                    if (firstAudioEmitted.compareAndSet(false, true)) {
                        onFirstAudio()
                    }
                    created.write(chunk, 0, chunk.size)
                } else if (generationComplete.get() && queue.isEmpty()) {
                    val now = SystemClock.elapsedRealtime()
                    if (quietSince == 0L) {
                        quietSince = now
                    } else if (now - quietSince >= 800L) {
                        emitFinished()
                        generationComplete.set(false)
                        quietSince = 0L
                    }
                } else {
                    quietSince = 0L
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AudioTrack loop failed", t)
        } finally {
            try {
                created.pause()
                created.flush()
                created.stop()
            } catch (_: Throwable) {
            }
            created.release()
            if (track === created) track = null
            running = false
        }
    }

    private fun createTrack(rate: Int): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            Log.e(TAG, "Invalid AudioTrack buffer size: $minBuf")
            return null
        }
        return try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuf, rate * 2 * 3 / 10))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                .build()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create AudioTrack", t)
            null
        }
    }

    private fun emitFinished() {
        if (finishedEmitted.compareAndSet(false, true)) {
            onPlaybackFinished()
        }
    }

    private fun releaseTrack() {
        try {
            track?.pause()
            track?.flush()
            track?.stop()
        } catch (_: Throwable) {
        }
        track?.release()
        track = null
    }

    companion object {
        private const val TAG = "PcmPlayer"
        const val SAMPLE_RATE_24K = 24_000
    }
}
