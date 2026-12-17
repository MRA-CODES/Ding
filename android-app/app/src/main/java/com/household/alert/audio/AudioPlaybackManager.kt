package com.household.alert.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Instant zero-click audio playback for incoming alerts and voice clips.
 * All audio routes exclusively via Android Media Volume (USAGE_MEDIA / STREAM_MUSIC).
 */
class AudioPlaybackManager(private val context: Context) {

    private val _isUrgentPlaying = MutableStateFlow(false)
    val isUrgentPlaying: StateFlow<Boolean> = _isUrgentPlaying.asStateFlow()

    @Volatile
    private var urgentCancelRequested = false

    @Volatile
    private var activeUrgentTrack: AudioTrack? = null

    private val urgentQueueLock = Any()
    private var urgentLoopRunning = false
    private var urgentQueuedCount = 0

    suspend fun playDefaultDing(volume: Float = 0.85f) {
        runCatching {
            val wavBytes = generateDingWav()
            playWavOrMediaBytes(wavBytes, "wav", volume)
        }
    }

    /**
     * Plays 10-second Emergency alerts sequentially (queued requests concatenate one after another without overlap)
     * exclusively over Media Audio while respecting the user's mute/volume settings.
     */
    suspend fun playUrgent10sAlert(volume: Float = 1.0f) = withContext(Dispatchers.IO) {
        val shouldStart = synchronized(urgentQueueLock) {
            if (urgentLoopRunning) {
                if (urgentQueuedCount < 3) {
                    urgentQueuedCount += 1
                }
                false
            } else {
                urgentLoopRunning = true
                urgentCancelRequested = false
                true
            }
        }
        if (!shouldStart) return@withContext

        _isUrgentPlaying.value = true
        val wavBytes = generateUrgentSirenWav()
        val effectiveVolume = volume.coerceIn(0f, 1f)

        val minBuf = AudioTrack.getMinBufferSize(
            48000,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track?.release() }
            try {
                while (!urgentCancelRequested) {
                    val endAt = System.currentTimeMillis() + 10_000L
                    while (System.currentTimeMillis() < endAt && !urgentCancelRequested) {
                        playViaMediaPlayer(wavBytes, "wav", effectiveVolume)
                    }
                    val hasNext = synchronized(urgentQueueLock) {
                        if (urgentCancelRequested || urgentQueuedCount <= 0) {
                            urgentQueuedCount = 0
                            urgentLoopRunning = false
                            false
                        } else {
                            urgentQueuedCount -= 1
                            true
                        }
                    }
                    if (!hasNext) break
                }
            } finally {
                synchronized(urgentQueueLock) {
                    urgentQueuedCount = 0
                    urgentLoopRunning = false
                }
                _isUrgentPlaying.value = false
            }
            return@withContext
        }

        activeUrgentTrack = track
        try {
            track.setVolume(effectiveVolume)
            track.play()
            val dataOffset = 44
            val dataSize = wavBytes.size - dataOffset
            while (!urgentCancelRequested) {
                val deadline = System.currentTimeMillis() + 10_000L
                while (System.currentTimeMillis() < deadline && !urgentCancelRequested) {
                    var pos = dataOffset
                    val end = dataOffset + dataSize
                    while (pos < end && System.currentTimeMillis() < deadline && !urgentCancelRequested) {
                        val chunk = minOf(minBuf, end - pos)
                        val written = track.write(wavBytes, pos, chunk, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) break
                        pos += written
                    }
                }
                val hasNext = synchronized(urgentQueueLock) {
                    if (urgentCancelRequested || urgentQueuedCount <= 0) {
                        urgentQueuedCount = 0
                        urgentLoopRunning = false
                        false
                    } else {
                        urgentQueuedCount -= 1
                        true
                    }
                }
                if (!hasNext) break
            }
        } catch (_: Throwable) {
            // Stop gracefully
        } finally {
            synchronized(urgentQueueLock) {
                urgentQueuedCount = 0
                urgentLoopRunning = false
            }
            activeUrgentTrack = null
            _isUrgentPlaying.value = false
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun stopUrgentPlayback() {
        synchronized(urgentQueueLock) {
            urgentQueuedCount = 0
            urgentCancelRequested = true
            urgentLoopRunning = false
        }
        _isUrgentPlaying.value = false
        runCatching { activeUrgentTrack?.pause() }
        runCatching { activeUrgentTrack?.flush() }
    }

    suspend fun playAudioBytes(bytes: ByteArray, format: String = "wav", volume: Float = 0.85f) {
        runCatching {
            if (bytes.isEmpty()) {
                playDefaultDing(volume)
                return
            }
            playWavOrMediaBytes(bytes, format, volume)
        }
    }

    private suspend fun playWavOrMediaBytes(bytes: ByteArray, format: String, volume: Float) =
        withContext(Dispatchers.IO) {
            val clampedVol = volume.coerceIn(0f, 1f)
            if (format.equals("wav", ignoreCase = true) && isStandardPcmWav(bytes)) {
                playPcmWavDirect(bytes, clampedVol)
            } else {
                playViaMediaPlayer(bytes, format, clampedVol)
            }
        }

    private fun isStandardPcmWav(bytes: ByteArray): Boolean {
        if (bytes.size < 44) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[20].toInt() == 1 && bytes[21].toInt() == 0 // PCM = 1
    }

    private fun playPcmWavDirect(wavBytes: ByteArray, volume: Float) {
        val header = ByteBuffer.wrap(wavBytes, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        val channels = header.getShort(22).toInt()
        val sampleRate = header.getInt(24)
        val bitsPerSample = header.getShort(34).toInt()
        if (channels !in 1..2 || sampleRate !in 8000..192_000 || (bitsPerSample != 8 && bitsPerSample != 16)) {
            return
        }

        // Find "data" chunk offset safely
        var dataOffset = 12
        var dataSize = 0
        while (dataOffset + 8 <= wavBytes.size) {
            val chunkId = String(wavBytes, dataOffset, 4, Charsets.US_ASCII)
            val chunkLen = ByteBuffer.wrap(wavBytes, dataOffset + 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int
            if (chunkLen < 0) break
            if (chunkId == "data") {
                dataOffset += 8
                dataSize = minOf(chunkLen, wavBytes.size - dataOffset)
                break
            }
            val nextOffset = dataOffset.toLong() + 8L + chunkLen.toLong()
            if (nextOffset > wavBytes.size.toLong() || nextOffset <= dataOffset.toLong()) break
            dataOffset = nextOffset.toInt()
        }
        if (dataSize <= 0) return

        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val encoding = if (bitsPerSample == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT

        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding).coerceAtLeast(4096)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .setEncoding(encoding)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track?.release() }
            playViaMediaPlayer(wavBytes, "wav", volume)
            return
        }

        try {
            track.setVolume(volume)
            track.play()
            var writtenTotal = 0
            var pos = dataOffset
            val end = dataOffset + dataSize
            while (pos < end) {
                val chunk = minOf(minBuf, end - pos)
                val written = track.write(wavBytes, pos, chunk, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                writtenTotal += written
                pos += written
            }
            if (writtenTotal <= 0) {
                playViaMediaPlayer(wavBytes, "wav", volume)
            } else {
                // Allow trailing buffered audio frames to drain before stopping
                Thread.sleep(160L)
            }
        } catch (_: Throwable) {
            playViaMediaPlayer(wavBytes, "wav", volume)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun playViaMediaPlayer(bytes: ByteArray, format: String, volume: Float) {
        val ext = format.lowercase().ifBlank { "wav" }
        val tempFile = File.createTempFile("ding_ephemeral_", ".$ext", context.cacheDir)
        val player = MediaPlayer()
        try {
            tempFile.writeBytes(bytes)
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setLegacyStreamType(AudioManager.STREAM_MUSIC)
                    .build()
            )
            player.setDataSource(tempFile.absolutePath)
            player.prepare()
            player.setVolume(volume, volume)
            val lock = Object()
            player.setOnCompletionListener {
                synchronized(lock) { lock.notifyAll() }
            }
            player.setOnErrorListener { _, _, _ ->
                synchronized(lock) { lock.notifyAll() }
                true
            }
            player.start()
            synchronized(lock) { lock.wait(15_000L) }
        } catch (_: Throwable) {
            // Ignore malformed media errors cleanly
        } finally {
            runCatching { player.release() }
            runCatching { tempFile.delete() }
        }
    }

    data class BuiltInPreset(
        val id: String,
        val name: String,
        val subtitle: String,
        val wavBytes: () -> ByteArray
    )

    companion object {
        val BUILT_IN_PRESETS: List<BuiltInPreset> = listOf(
            BuiltInPreset(
                id = "preset_dinner_ready",
                name = "Dinner Ready",
                subtitle = "Warm ascending chime",
                wavBytes = { generateChordSequenceWav(doubleArrayOf(523.25, 659.25, 783.99), 0.22) }
            ),
            BuiltInPreset(
                id = "preset_come_here",
                name = "Come Here",
                subtitle = "Double friendly ding",
                wavBytes = { generateChordSequenceWav(doubleArrayOf(880.0, 1046.5), 0.26) }
            ),
            BuiltInPreset(
                id = "preset_urgent",
                name = "Urgent",
                subtitle = "Triple attention pulse",
                wavBytes = { generateChordSequenceWav(doubleArrayOf(1174.66, 987.77, 1174.66), 0.18) }
            )
        )

        fun generateChordSequenceWav(notesHz: DoubleArray, noteDurationSec: Double): ByteArray {
            val sampleRate = 48000
            val samplesPerNote = (sampleRate * noteDurationSec).toInt()
            val totalSamples = samplesPerNote * notesHz.size
            val pcmBytes = ByteArray(totalSamples * 2)
            val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

            for (nIdx in notesHz.indices) {
                val freq = notesHz[nIdx]
                for (i in 0 until samplesPerNote) {
                    val t = i.toDouble() / sampleRate
                    val env = exp(-t * 5.2) * (1.0 - exp(-t * 120.0))
                    val sample = (sin(2.0 * PI * freq * t) + 0.35 * sin(2.0 * PI * (freq * 1.5) * t)) * env * 0.32
                    val s16 = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    buf.putShort(s16)
                }
            }
            return wrapPcmAsWav(pcmBytes, sampleRate, 1, 16)
        }

        /**
         * Matches `windows-widget/src/audio/mod.rs::generate_ding_wav`:
         * 48kHz, 16-bit mono, 0.8s decaying harmonic chime (880Hz + 1320Hz).
         */
        fun generateDingWav(): ByteArray {
            val sampleRate = 48000
            val durationSec = 0.8f
            val totalSamples = (sampleRate * durationSec).toInt()
            val pcmBytes = ByteArray(totalSamples * 2)
            val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

            val freq1 = 880.0
            val freq2 = 1320.0
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val envelope = exp(-t * 4.0)
                val sample = (sin(2.0 * PI * freq1 * t) + 0.5 * sin(2.0 * PI * freq2 * t)) * envelope * 0.3
                val s16 = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                buf.putShort(s16)
            }
            return wrapPcmAsWav(pcmBytes, sampleRate, 1, 16)
        }

        /**
         * Generates a 1.0-second high-urgency dual-tone siren pulse looped for 10s on Urgent alerts.
         */
        fun generateUrgentSirenWav(): ByteArray {
            val sampleRate = 48000
            val durationSec = 1.0
            val totalSamples = (sampleRate * durationSec).toInt()
            val pcmBytes = ByteArray(totalSamples * 2)
            val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                // Rapid 3-pulse burst inside each 1-second cycle
                val phase = (t % 0.333) / 0.333
                val gate = if (phase < 0.72) 1.0 else 0.08
                val freq = if ((i / (sampleRate / 6)) % 2 == 0) 1174.66 else 987.77
                val sample = (sin(2.0 * PI * freq * t) + 0.4 * sin(2.0 * PI * (freq * 1.5) * t)) * gate * 0.42
                val s16 = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                buf.putShort(s16)
            }
            return wrapPcmAsWav(pcmBytes, sampleRate, 1, 16)
        }

        fun wrapPcmAsWav(
            pcmData: ByteArray,
            sampleRate: Int = 48000,
            channels: Int = 1,
            bitsPerSample: Int = 16
        ): ByteArray {
            val out = ByteArrayOutputStream(44 + pcmData.size)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)

            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + pcmData.size)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM fmt chunk size
            header.putShort(1) // PCM format
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(bitsPerSample.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(pcmData.size)

            out.write(header.array())
            out.write(pcmData)
            return out.toByteArray()
        }
    }
}
