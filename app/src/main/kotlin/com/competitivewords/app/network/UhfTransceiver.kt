package com.competitivewords.app.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.competitivewords.core.util.UhfAcousticModem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

data class UhfTransceiverStatus(
    val isListening: Boolean = false,
    val isTransmitting: Boolean = false,
    val signalLevel: Float = 0f,
    val chunksReceived: Int = 0,
    val chunksExpected: Int = 0,
    val transmitChunkIndex: Int = 0,
    val transmitChunkTotal: Int = 0,
    val crcErrors: Int = 0,
    val retryAttempt: Int = 0,
    val lastError: String? = null
)

/**
 * Real Android audio transceiver for UHF near-ultrasonic (`18.0–19.44 kHz`) and audible fallback
 * (`2.76–4.20 kHz`) game joining and turn-by-turn multiplayer.
 *
 * Uses Android [AudioTrack] for 4-FSK packet transmission and [AudioRecord] (gated behind runtime
 * `Manifest.permission.RECORD_AUDIO`) for continuous Goertzel DSP demodulation.
 */
class UhfTransceiver(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _status = MutableStateFlow(UhfTransceiverStatus())
    val status: StateFlow<UhfTransceiverStatus> = _status.asStateFlow()

    private val packetCounter = AtomicInteger(1)
    @Volatile private var lastAckedPacketId: Int = -1
    private var listenJob: Job? = null
    @Volatile
    private var listenerToken: Any? = null
    private var transmitJob: Job? = null

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startListening(
        band: UhfAcousticModem.UhfBand,
        onPacketReceived: (UhfAcousticModem.DecodedPacket) -> Unit
    ) {
        stopListening()
        if (!hasRecordAudioPermission()) {
            _status.value = _status.value.copy(
                isListening = false,
                lastError = "RECORD_AUDIO_REQUIRED"
            )
            return
        }
        val demod = UhfAcousticModem.StreamDemodulator(band)
        // Each listener owns the shared status only while it is current; a stopped listener that is
        // still unwinding can't dispatch packets or overwrite its replacement's status.
        val token = Any()
        listenerToken = token
        fun owns() = listenerToken === token
        _status.value = _status.value.copy(
            isListening = true,
            signalLevel = 0f,
            chunksReceived = 0,
            chunksExpected = 0,
            lastError = null
        )

        listenJob = scope.launch(Dispatchers.Default) {
            val minBuf = AudioRecord.getMinBufferSize(
                UhfAcousticModem.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = createBestAudioRecord(minBuf * 2)
            if (recorder == null) {
                _status.value = _status.value.copy(
                    isListening = false,
                    lastError = "AUDIO_RECORD_UNAVAILABLE"
                )
                return@launch
            }

            try {
                recorder.startRecording()
                val readBuf = ShortArray(2048)
                while (isActive && owns()) {
                    val n = recorder.read(readBuf, 0, readBuf.size)
                    if (n > 0) {
                        // Skip decoding while our own speaker is actively transmitting to prevent self-loopback
                        if (_status.value.isTransmitting) continue
                        demod.feed(
                            chunk = readBuf,
                            length = n,
                            onPacket = { packet ->
                                if (owns()) {
                                    if (packet.type == UhfAcousticModem.PacketType.ACK) {
                                        lastAckedPacketId = packet.packetId
                                    }
                                    scope.launch(Dispatchers.Main) {
                                        if (owns()) onPacketReceived(packet)
                                    }
                                }
                            }
                        )
                        if (!owns()) break
                        val (rxDone, rxTotal) = demod.chunkProgress
                        _status.value = _status.value.copy(
                            signalLevel = demod.lastSignalLevel,
                            chunksReceived = rxDone,
                            chunksExpected = rxTotal,
                            crcErrors = demod.crcErrorsDetected
                        )
                    } else if (n < 0) {
                        delay(25L)
                    }
                }
            } catch (se: SecurityException) {
                if (owns()) {
                    _status.value = _status.value.copy(
                        isListening = false,
                        lastError = "RECORD_AUDIO_REQUIRED"
                    )
                }
            } catch (t: Throwable) {
                if (owns()) {
                    _status.value = _status.value.copy(
                        isListening = false,
                        lastError = t.message ?: "AUDIO_RECORD_ERROR"
                    )
                }
            } finally {
                // Always release this listener's recorder, but only reset status it still owns.
                try { recorder.stop() } catch (_: Throwable) {}
                try { recorder.release() } catch (_: Throwable) {}
                if (owns()) {
                    _status.value = _status.value.copy(
                        isListening = false,
                        signalLevel = 0f,
                        chunksReceived = 0,
                        chunksExpected = 0
                    )
                }
            }
        }
    }

    fun stopListening() {
        listenerToken = null
        listenJob?.cancel()
        listenJob = null
        _status.value = _status.value.copy(
            isListening = false,
            signalLevel = 0f,
            chunksReceived = 0,
            chunksExpected = 0
        )
    }

    fun transmitPacket(
        type: UhfAcousticModem.PacketType,
        payload: ByteArray,
        band: UhfAcousticModem.UhfBand,
        maxAttempts: Int = if (band == UhfAcousticModem.UhfBand.NARROWBAND_VOICE) 2 else 1,
        onComplete: (Boolean) -> Unit = {}
    ) {
        transmitJob?.cancel()
        val id = ((packetCounter.getAndIncrement() - 1) and 0x7F) + 1
        lastAckedPacketId = -1
        transmitJob = scope.launch(Dispatchers.Default) {
            val bursts = runCatching {
                UhfAcousticModem.modulatePacket(type, payload, band, packetId = id)
            }.getOrNull()
            if (bursts == null) {
                _status.value = _status.value.copy(
                    isTransmitting = false,
                    lastError = "PAYLOAD_TOO_LARGE"
                )
                withContext(Dispatchers.Main) { onComplete(false) }
                return@launch
            }
            var ok = true
            val attempts = maxAttempts.coerceIn(1, 3)
            try {
                for (attempt in 1..attempts) {
                    if (!isActive || lastAckedPacketId == id) break
                    _status.value = _status.value.copy(
                        isTransmitting = true,
                        transmitChunkIndex = 0,
                        transmitChunkTotal = bursts.size,
                        retryAttempt = attempt,
                        lastError = null
                    )
                    for ((idx, burst) in bursts.withIndex()) {
                        if (!isActive) {
                            ok = false
                            break
                        }
                        _status.value = _status.value.copy(transmitChunkIndex = idx + 1)
                        playPcmBurst(burst)
                        if (idx < bursts.lastIndex) {
                            delay(if (band == UhfAcousticModem.UhfBand.NARROWBAND_VOICE) 180L else 120L)
                        }
                    }
                    if (!ok || attempt >= attempts) break
                    // Briefly release transmitter so receiver can send an ACK before we retry
                    _status.value = _status.value.copy(isTransmitting = false)
                    delay(900L)
                }
            } catch (t: Throwable) {
                ok = false
                _status.value = _status.value.copy(lastError = t.message ?: "AUDIO_TX_ERROR")
            } finally {
                _status.value = _status.value.copy(
                    isTransmitting = false,
                    transmitChunkIndex = 0,
                    transmitChunkTotal = 0,
                    retryAttempt = 0
                )
                withContext(Dispatchers.Main) { onComplete(ok) }
            }
        }
    }

    /** Plays an ACK burst; join the returned job to know playback finished before tearing down. */
    fun transmitAck(packetId: Int, band: UhfAcousticModem.UhfBand): Job =
        scope.launch(Dispatchers.Default) {
            if (_status.value.isTransmitting) return@launch
            val burst = UhfAcousticModem.modulateAck(packetId, band)
            _status.value = _status.value.copy(isTransmitting = true)
            try {
                playPcmBurst(burst)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _status.value = _status.value.copy(lastError = t.message ?: "AUDIO_TX_ERROR")
            } finally {
                _status.value = _status.value.copy(isTransmitting = false)
            }
        }

    fun stopAll() {
        stopListening()
        transmitJob?.cancel()
        transmitJob = null
        _status.value = UhfTransceiverStatus()
    }

    private fun createBestAudioRecord(bufferBytes: Int): AudioRecord? {
        if (!hasRecordAudioPermission()) return null
        val sources = intArrayOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val rec = runCatching {
                @Suppress("MissingPermission")
                AudioRecord(
                    source,
                    UhfAcousticModem.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            try { rec?.release() } catch (_: Throwable) {}
        }
        return null
    }

    private suspend fun playPcmBurst(samples: ShortArray) {
        val byteLen = samples.size * 2
        val minBuf = AudioTrack.getMinBufferSize(
            UhfAcousticModem.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(UhfAcousticModem.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuf * 2, 8192))
            .build()

        try {
            track.play()
            var written = 0
            while (written < samples.size) {
                val count = minOf(2048, samples.size - written)
                val res = track.write(samples, written, count, AudioTrack.WRITE_BLOCKING)
                // A failed write leaves the frame incomplete; report it rather than claiming the burst was sent.
                if (res <= 0) throw java.io.IOException("AUDIO_WRITE_FAILED ($res)")
                written += res
            }
            // Wait for audio pipeline to drain cleanly
            val durationMs = (byteLen.toLong() * 1000L) / (UhfAcousticModem.SAMPLE_RATE * 2L)
            delay(minOf(250L, durationMs.coerceAtLeast(40L)))
        } finally {
            try { track.stop() } catch (_: Throwable) {}
            try { track.release() } catch (_: Throwable) {}
        }
    }
}
