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
 *
 * Uses USAGE_VOICE_COMMUNICATION (required on Vivo X200 Ultra under MODE_IN_COMMUNICATION).
 */
class PcmPlayer(
    private val onFirstAudio: () -> Unit,
    private val onPlaybackFinished: () -> Unit,
) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val generationComplete = AtomicBoolean(false)
    private val firstAudioEmitted = AtomicBoolean(false)
    private val finishedEmitted = AtomicBoolean(false)
    private val flushRequested = AtomicBoolean(false)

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

    fun beginTurn(flushHardware: Boolean = false) {
        queue.clear()
        resetTurnFlags()
        if (flushHardware) {
            flushRequested.set(true)
        }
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
            var headReachedSince = 0L
            var turnStartHead = 0L
            var turnFramesWritten = 0L

            while (running) {
                if (flushRequested.compareAndSet(true, false)) {
                    try {
                        created.pause()
                        created.flush()
                        created.play()
                    } catch (_: Throwable) {
                    }
                    quietSince = 0L
                    headReachedSince = 0L
                    turnFramesWritten = 0L
                }

                val chunk = try {
                    queue.poll(10, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (chunk != null) {
                    quietSince = 0L
                    headReachedSince = 0L
                    if (firstAudioEmitted.compareAndSet(false, true)) {
                        turnStartHead = created.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                        turnFramesWritten = 0L
                        onFirstAudio()
                    }
                    val written = created.write(chunk, 0, chunk.size)
                    if (written > 0) {
                        turnFramesWritten += (written / 2).toLong()
                    }
                } else if (generationComplete.get() && queue.isEmpty()) {
                    val now = SystemClock.elapsedRealtime()
                    if (quietSince == 0L) quietSince = now
                    val currentHead = created.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    val playedFrames = (currentHead - turnStartHead).coerceAtLeast(0L)
                    val hardwareDone = turnFramesWritten == 0L || playedFrames >= turnFramesWritten

                    if (hardwareDone) {
                        if (headReachedSince == 0L) headReachedSince = now
                        if (now - headReachedSince >= TAIL_MARGIN_MS) {
                            emitFinished()
                            generationComplete.set(false)
                            quietSince = 0L
                            headReachedSince = 0L
                            turnFramesWritten = 0L
                        }
                    } else if (now - quietSince >= QUIET_FALLBACK_MS) {
                        emitFinished()
                        generationComplete.set(false)
                        quietSince = 0L
                        headReachedSince = 0L
                        turnFramesWritten = 0L
                    }
                } else {
                    quietSince = 0L
                    headReachedSince = 0L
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
        // Acoustic tail safety margin once AudioTrack head reaches written frames.
        private const val TAIL_MARGIN_MS = 180L
        // Upper-bound quiet fallback if a device HAL stalls playbackHeadPosition.
        private const val QUIET_FALLBACK_MS = 800L
    }
}
