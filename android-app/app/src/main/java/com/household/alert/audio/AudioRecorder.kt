package com.household.alert.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Push-to-talk PCM 48kHz mono microphone recorder producing standard WAV bytes
 * directly playable on Windows (rodio/hound) and Android, plus normalized amplitude
 * updates for the Liquid Glass waveform UI.
 */
class AudioRecorder {
    private val isRecordingFlag = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var readerThread: Thread? = null
    private var pcmBuffer: ByteArrayOutputStream? = null
    private var startedAtMs: Long = 0L

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    val isRecording: Boolean
        get() = isRecordingFlag.get()

    @SuppressLint("MissingPermission")
    fun startRecording(): Boolean {
        if (isRecordingFlag.get()) return false

        val sampleRate = 48000
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioEncoding)
            .coerceAtLeast(4096)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioEncoding,
                minBuf * 2
            )
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return false
        }

        val bufferStream = ByteArrayOutputStream()
        pcmBuffer = bufferStream
        audioRecord = recorder
        isRecordingFlag.set(true)
        startedAtMs = System.currentTimeMillis()
        _amplitude.value = 0.08f

        val started = runCatching { recorder.startRecording() }.isSuccess
        if (!started) {
            isRecordingFlag.set(false)
            audioRecord = null
            pcmBuffer = null
            _amplitude.value = 0f
            runCatching { recorder.release() }
            return false
        }

        readerThread = thread(start = true, name = "ding-mic-recorder") {
            val temp = ByteArray(minBuf)
            while (isRecordingFlag.get()) {
                val read = recorder.read(temp, 0, temp.size)
                if (read > 0) {
                    synchronized(bufferStream) {
                        bufferStream.write(temp, 0, read)
                    }
                    var peak = 0
                    var i = 0
                    while (i + 1 < read) {
                        val sample = ((temp[i + 1].toInt() shl 8) or (temp[i].toInt() and 0xFF)).toShort().toInt()
                        val absVal = abs(sample)
                        if (absVal > peak) peak = absVal
                        i += 2
                    }
                    _amplitude.value = (peak / 18_000f).coerceIn(0.06f, 1f)
                }
            }
        }
        return true
    }

    fun stopRecording(): Pair<ByteArray, Int> {
        if (!isRecordingFlag.getAndSet(false)) {
            _amplitude.value = 0f
            return ByteArray(0) to 0
        }

        val durationMs = (System.currentTimeMillis() - startedAtMs).toInt().coerceAtLeast(0)
        runCatching { audioRecord?.stop() }
        runCatching { readerThread?.join(500L) }
        runCatching { audioRecord?.release() }

        audioRecord = null
        readerThread = null
        _amplitude.value = 0f

        val pcmBytes = synchronized(pcmBuffer ?: return ByteArray(0) to 0) {
            pcmBuffer?.toByteArray() ?: ByteArray(0)
        }
        pcmBuffer = null

        if (pcmBytes.isEmpty()) return ByteArray(0) to 0
        val wavBytes = AudioPlaybackManager.wrapPcmAsWav(pcmBytes, sampleRate = 48000, channels = 1, bitsPerSample = 16)
        return wavBytes to durationMs
    }
}
