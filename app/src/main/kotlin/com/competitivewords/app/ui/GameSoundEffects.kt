package com.competitivewords.app.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Lightweight, zero-asset synthesized sound effects for tactile tile placement,
 * scored plays, invalid moves, and turn notifications (Issue #9).
 *
 * Uses short PCM 16-bit mono clips played asynchronously via [AudioTrack] and safely
 * ignores failures on headless/muted devices.
 */
object GameSoundEffects {

    private const val SAMPLE_RATE = 22_050
    // One player thread with room for a single waiting cue: when taps come faster than clips
    // play, the oldest waiting cue is dropped so the newest action is heard without delay.
    private val executor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { r -> Thread(r, "cw-sfx").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )

    private val tileClackPcm: ShortArray by lazy { synthesizeWoodClack() }
    private val invalidThudPcm: ShortArray by lazy { synthesizeSoftThud() }
    private val scoreChimePcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(523.25, 659.25), noteMs = 70) }
    private val bigScoreChimePcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(523.25, 659.25, 783.99), noteMs = 75) }
    private val bingoFanfarePcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(523.25, 659.25, 783.99, 1046.50), noteMs = 80) }
    private val bidirectionalChimePcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(587.33, 880.0, 880.0, 587.33), noteMs = 68) }
    private val palindromeChimePcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(523.25, 659.25, 783.99, 1046.50, 783.99, 659.25, 523.25), noteMs = 62) }
    private val badgeUnlockedPcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(587.33, 739.99, 880.0, 1174.66), noteMs = 75) }
    private val turnDingPcm: ShortArray by lazy { synthesizeChime(doubleArrayOf(880.0), noteMs = 85) }

    fun playTileTap() = playPcmAsync(tileClackPcm)

    fun playWordScored(isBigScore: Boolean = false) =
        playPcmAsync(if (isBigScore) bigScoreChimePcm else scoreChimePcm)

    fun playBingoFanfare() = playPcmAsync(bingoFanfarePcm)

    fun playBidirectionalBonus() = playPcmAsync(bidirectionalChimePcm)

    fun playPalindromeBonus() = playPcmAsync(palindromeChimePcm)

    fun playBadgeUnlocked() = playPcmAsync(badgeUnlockedPcm)

    fun playInvalidMove() = playPcmAsync(invalidThudPcm)

    fun playTurnReady() = playPcmAsync(turnDingPcm)

    private fun playPcmAsync(samples: ShortArray) {
        executor.execute {
            try {
                val byteCount = samples.size * 2
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(byteCount)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                try {
                    track.write(samples, 0, samples.size)
                    track.play()
                    val durationMs = (samples.size * 1000L / SAMPLE_RATE) + 35L
                    Thread.sleep(durationMs)
                    track.stop()
                } finally {
                    track.release()
                }
            } catch (_: Throwable) {}
        }
    }

    /** Crisp wooden tile clack (~38ms damped woody resonance + subtle click transient). */
    private fun synthesizeWoodClack(): ShortArray {
        val count = (SAMPLE_RATE * 0.038).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 105.0)
            val woody = 0.65 * sin(2.0 * PI * 680.0 * t) + 0.35 * sin(2.0 * PI * 1420.0 * t)
            val snap = if (t < 0.004) 0.45 * sin(2.0 * PI * 2600.0 * t) else 0.0
            ((woody + snap) * env * 13_500.0).toInt().coerceIn(-32_767, 32_767).toShort()
        }
    }

    /** Gentle low thud for blocked/invalid moves (~65ms). */
    private fun synthesizeSoftThud(): ShortArray {
        val count = (SAMPLE_RATE * 0.065).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 52.0)
            val wave = sin(2.0 * PI * 165.0 * t) + 0.3 * sin(2.0 * PI * 110.0 * t)
            (wave * env * 12_000.0).toInt().coerceIn(-32_767, 32_767).toShort()
        }
    }

    /** Warm marimba-like chime sequence. */
    private fun synthesizeChime(freqs: DoubleArray, noteMs: Int): ShortArray {
        val noteSamples = (SAMPLE_RATE * noteMs) / 1000
        val tailSamples = (SAMPLE_RATE * 60) / 1000
        val total = freqs.size * noteSamples + tailSamples
        val mix = DoubleArray(total)
        for (nIdx in freqs.indices) {
            val start = nIdx * noteSamples
            val freq = freqs[nIdx]
            val len = noteSamples + tailSamples
            for (j in 0 until len) {
                val pos = start + j
                if (pos >= total) break
                val t = j.toDouble() / SAMPLE_RATE
                val attack = minOf(1.0, t / 0.004)
                val env = attack * exp(-t * 22.0)
                val tone = 0.78 * sin(2.0 * PI * freq * t) + 0.22 * sin(2.0 * PI * freq * 2.0 * t)
                mix[pos] += tone * env * 10_500.0
            }
        }
        return ShortArray(total) { i -> mix[i].toInt().coerceIn(-32_767, 32_767).toShort() }
    }
}
