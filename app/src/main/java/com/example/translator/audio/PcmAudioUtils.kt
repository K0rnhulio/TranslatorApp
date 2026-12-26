package com.example.translator.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure in-memory PCM / WAV helpers. Audio never touches disk.
 */
object PcmAudioUtils {
    private const val SILENCE_WINDOW_SAMPLES = 320 // 20 ms at 16 kHz

    fun pcmToWav(pcm: ByteArray, sampleRate: Int = 16_000): ByteArray {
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

    /**
     * Strips a RIFF/WAVE header if present (scanning chunks for "data");
     * returns raw bytes unchanged if the input is already raw PCM.
     */
    fun extractPcmFromWav(bytes: ByteArray): ByteArray {
        if (bytes.size < 12) return bytes
        if (bytes[0] != 'R'.code.toByte() ||
            bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() ||
            bytes[3] != 'F'.code.toByte()
        ) {
            return bytes
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val isData = bytes[offset] == 'd'.code.toByte() &&
                bytes[offset + 1] == 'a'.code.toByte() &&
                bytes[offset + 2] == 't'.code.toByte() &&
                bytes[offset + 3] == 'a'.code.toByte()
            val chunkSize = buf.getInt(offset + 4)
            val payloadStart = offset + 8
            if (isData) {
                val safeLen = if (chunkSize <= 0 || payloadStart + chunkSize > bytes.size) {
                    bytes.size - payloadStart
                } else {
                    chunkSize
                }
                return if (safeLen > 0) {
                    bytes.copyOfRange(payloadStart, payloadStart + safeLen)
                } else {
                    ByteArray(0)
                }
            }
            if (chunkSize < 0) break
            // RIFF chunks are word-aligned (padded to even byte boundary)
            val paddedSize = chunkSize + (chunkSize and 1)
            offset = payloadStart + paddedSize
        }
        return if (bytes.size > 44) bytes.copyOfRange(44, bytes.size) else ByteArray(0)
    }

    /** Returns normalized 0f..1f loudness for live UI meter feedback. */
    fun rmsNormalized(pcm16le: ByteArray): Float {
        val rms = computeRms(pcm16le, 0, pcm16le.size)
        // Map typical voice RMS (~150..8000) into a visually responsive 0..1 range
        return ((rms - 100.0) / 5_500.0).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Checks whether any 20 ms window in the capture exceeds [minWindowRms].
     * Conservative default (~-46 dBFS) preserves quiet voices while blocking dead taps.
     */
    fun hasSpeechEnergy(pcm16le: ByteArray, minWindowRms: Double = 160.0): Boolean {
        val windowBytes = SILENCE_WINDOW_SAMPLES * 2
        if (pcm16le.size < windowBytes) {
            return computeRms(pcm16le, 0, pcm16le.size) >= minWindowRms
        }
        var offset = 0
        while (offset + windowBytes <= pcm16le.size) {
            if (computeRms(pcm16le, offset, windowBytes) >= minWindowRms) return true
            offset += windowBytes
        }
        return false
    }

    /**
     * Trims dead leading and trailing silence while keeping [padMs] of audio on each side
     * so word onsets/releases are never clipped. Shrinks upload size and Gemini audio tokens.
     */
    fun trimSilence(
        pcm16le: ByteArray,
        sampleRate: Int = 16_000,
        minWindowRms: Double = 140.0,
        padMs: Int = 80,
    ): ByteArray {
        val windowBytes = SILENCE_WINDOW_SAMPLES * 2
        if (pcm16le.size <= windowBytes * 4) return pcm16le
        var firstSpeech = -1
        var lastSpeech = -1
        var offset = 0
        while (offset + windowBytes <= pcm16le.size) {
            if (computeRms(pcm16le, offset, windowBytes) >= minWindowRms) {
                if (firstSpeech == -1) firstSpeech = offset
                lastSpeech = offset + windowBytes
            }
            offset += windowBytes
        }
        if (firstSpeech == -1) return pcm16le
        val padBytes = ((sampleRate * 2 * padMs) / 1000) and 1.inv()
        val start = (firstSpeech - padBytes).coerceAtLeast(0) and 1.inv()
        val end = (lastSpeech + padBytes).coerceAtMost(pcm16le.size) and 1.inv()
        if (end - start < windowBytes * 2 || (start == 0 && end == pcm16le.size)) {
            return pcm16le
        }
        return pcm16le.copyOfRange(start, end)
    }

    private fun computeRms(pcm16le: ByteArray, offset: Int, length: Int): Double {
        val samples = length / 2
        if (samples <= 0) return 0.0
        var sumSq = 0.0
        var i = offset
        val end = offset + samples * 2
        while (i < end) {
            val lo = pcm16le[i].toInt() and 0xFF
            val hi = pcm16le[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble()
            sumSq += sample * sample
            i += 2
        }
        return sqrt(sumSq / samples)
    }
}
