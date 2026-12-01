package ai.tama.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Owns the hardware handles for one foreground session. No PCM is written to disk. */
internal class AndroidLiveAudio private constructor(
    private val manager: AudioManager,
    private val focus: AudioFocusRequest,
    private val mic: AudioRecord,
    private val track: AudioTrack,
    private val echoCanceler: AcousticEchoCanceler?,
) : LiveAudio {
    private val playbackLock = Any()
    private val readBuffer = ByteArray(GeminiLiveProtocol.INPUT_FRAME_BYTES)

    override suspend fun read(): ByteArray {
        while (true) {
            currentCoroutineContext().ensureActive()
            val size = mic.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_NON_BLOCKING)
            if (size < 0) throw LiveFailure(LiveEnd.AUDIO)
            if (size > 0) return readBuffer.copyOf(size)
            delay(10)
        }
    }

    override suspend fun play(pcm: ByteArray, current: () -> Boolean) {
        var offset = 0
        while (offset < pcm.size) {
            currentCoroutineContext().ensureActive()
            val size = synchronized(playbackLock) {
                if (!current()) return
                track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            }
            if (size < 0) throw LiveFailure(LiveEnd.AUDIO)
            if (size == 0) delay(8) else offset += size
        }
    }

    override fun interruptPlayback() = synchronized(playbackLock) {
        track.pause()
        track.flush()
        track.play()
    }

    override fun close() {
        // Capture and playback jobs have joined before handles are released.
        runCatching { mic.stop() }
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { echoCanceler?.release() }
        runCatching { mic.release() }
        runCatching { track.release() }
        runCatching { manager.abandonAudioFocusRequest(focus) }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun open(context: Context, focusLost: () -> Unit): AndroidLiveAudio {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw LiveFailure(LiveEnd.AUDIO)
            }
            val manager = context.getSystemService(AudioManager::class.java) ?: throw LiveFailure(LiveEnd.AUDIO)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener({ if (it < 0) focusLost() }, Handler(Looper.getMainLooper()))
                .build()
            var mic: AudioRecord? = null
            var track: AudioTrack? = null
            var echo: AcousticEchoCanceler? = null
            try {
                if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) throw LiveFailure(LiveEnd.AUDIO)
                val inputRate = GeminiLiveProtocol.INPUT_RATE
                val outputRate = GeminiLiveProtocol.OUTPUT_RATE
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val inputMin = AudioRecord.getMinBufferSize(inputRate, AudioFormat.CHANNEL_IN_MONO, encoding)
                val outputMin = AudioTrack.getMinBufferSize(outputRate, AudioFormat.CHANNEL_OUT_MONO, encoding)
                if (inputMin <= 0 || outputMin <= 0) throw LiveFailure(LiveEnd.AUDIO)
                mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, inputRate, AudioFormat.CHANNEL_IN_MONO,
                    encoding, maxOf(inputMin, GeminiLiveProtocol.INPUT_FRAME_BYTES * 4))
                if (mic.state != AudioRecord.STATE_INITIALIZED) throw LiveFailure(LiveEnd.AUDIO)
                if (AcousticEchoCanceler.isAvailable()) {
                    echo = runCatching { AcousticEchoCanceler.create(mic.audioSessionId) }.getOrNull()
                    runCatching { echo?.setEnabled(true) }
                }
                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(outputRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(outputMin, outputRate * 2 / 10))
                    .build()
                if (track.state != AudioTrack.STATE_INITIALIZED) throw LiveFailure(LiveEnd.AUDIO)
                track.play()
                mic.startRecording()
                if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw LiveFailure(LiveEnd.AUDIO)
                return AndroidLiveAudio(manager, focus, mic, track, echo)
            } catch (_: Exception) {
                runCatching { mic?.stop() }
                runCatching { echo?.release() }
                runCatching { mic?.release() }
                runCatching { track?.release() }
                runCatching { manager.abandonAudioFocusRequest(focus) }
                throw LiveFailure(LiveEnd.AUDIO)
            }
        }
    }
}
