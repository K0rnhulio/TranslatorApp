package com.example.translator.audio

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * After release, wait for a short preroll of translation audio then play
 * continuously. Whole network frames are kept intact so speech stays smooth.
 */
class DuplexAudioEngine(
    onCapture: (ByteArray) -> Unit,
    onCaptureLevel: (Float) -> Unit = {},
    onFirstPlayback: () -> Unit,
    onPlaybackFinished: () -> Unit,
) {
    private val clipBuffer = ConcurrentLinkedQueue<ByteArray>()
    private val bufferedBytes = AtomicInteger(0)

    @Volatile
    private var playbackLive = false

    @Volatile
    private var playerStarted = false

    private val recorder = PcmRecorder(
        onChunk = onCapture,
        onLevel = onCaptureLevel,
    )
    private val player = PcmPlayer(
        onFirstAudio = onFirstPlayback,
        onPlaybackFinished = onPlaybackFinished,
    )

    fun prewarm() {
        recorder.start()
        player.prewarm()
    }

    fun startUtterance() {
        playbackLive = false
        playerStarted = false
        clipBuffer.clear()
        bufferedBytes.set(0)
        player.beginTurn(flushHardware = false)
        recorder.setForwarding(true)
    }

    fun stopUtterance() {
        recorder.setForwarding(false)
    }

    fun startPlayback() {
        playbackLive = true
        flushIfReady(force = false)
    }

    fun play(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        if (!playbackLive || !playerStarted) {
            clipBuffer.add(pcm)
            bufferedBytes.addAndGet(pcm.size)
            if (playbackLive) flushIfReady(force = false)
        } else {
            player.enqueue(pcm)
        }
    }

    fun markPlaybackComplete() {
        flushIfReady(force = true)
        player.markGenerationComplete()
    }

    fun cancelPlayback(flushHardware: Boolean = false) {
        playbackLive = false
        playerStarted = false
        clipBuffer.clear()
        bufferedBytes.set(0)
        player.beginTurn(flushHardware = flushHardware)
    }

    fun release() {
        recorder.setForwarding(false)
        playbackLive = false
        playerStarted = false
        clipBuffer.clear()
        bufferedBytes.set(0)
        recorder.release()
        player.stopAndFlush()
    }

    private fun flushIfReady(force: Boolean) {
        if (playerStarted) {
            if (force) enqueueDrained()
            return
        }
        if (!force && bufferedBytes.get() < PREROLL_BYTES) return
        val combined = drainClip()
        playerStarted = true
        if (combined.isNotEmpty()) player.enqueue(combined)
    }

    private fun enqueueDrained() {
        val combined = drainClip()
        if (combined.isNotEmpty()) player.enqueue(combined)
    }

    private fun drainClip(): ByteArray {
        val parts = ArrayList<ByteArray>()
        var total = 0
        while (true) {
            val chunk = clipBuffer.poll() ?: break
            parts.add(chunk)
            total += chunk.size
        }
        bufferedBytes.set(0)
        if (parts.isEmpty()) return ByteArray(0)
        if (parts.size == 1) return parts[0]
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, offset, part.size)
            offset += part.size
        }
        return out
    }

    companion object {
        // ~180 ms at 24 kHz 16-bit mono — enough to avoid underruns, short enough to feel snappy.
        private const val PREROLL_BYTES = 24_000 * 2 * 180 / 1000
    }
}
