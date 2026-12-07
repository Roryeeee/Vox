package app.vox

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import app.vox.core.Adpcm
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Microphone capture and speaker playback for calls and voice notes. 8 kHz mono 16-bit PCM. */
@SuppressLint("MissingPermission") // RECORD_AUDIO is requested by the UI; failures are caught below.
class AudioIO(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private companion object {
        const val RATE = 8000
        const val MAX_CLIP_FRAMES = 500 // 15 seconds
    }

    // ------------------------------------------------------------------ recording

    private class Recorder(val onFrame: (ByteArray) -> Unit, val onStatus: (String) -> Unit = {}) {
        @Volatile var running = true
        private val thread = Thread {
            var rec: AudioRecord? = null
            try {
                onStatus("STARTING")
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8000),
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    onStatus("NO MIC ACCESS")
                    return@Thread
                }
                rec.startRecording()
                onStatus(if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) "LIVE" else "MIC BUSY")
                val pcm = ShortArray(Adpcm.FRAME_SAMPLES)
                val encoder = Adpcm.Encoder()
                while (running) {
                    var n = 0
                    while (n < pcm.size && running) {
                        val r = rec.read(pcm, n, pcm.size - n)
                        if (r <= 0) {
                            onStatus("MIC ERROR")
                            return@Thread
                        }
                        n += r
                    }
                    if (n == pcm.size) onFrame(encoder.encodeFrame(pcm))
                }
            } catch (t: SecurityException) {
                onStatus("NO MIC ACCESS")
            } catch (t: Throwable) {
                onStatus("MIC ERROR")
            } finally {
                try {
                    rec?.stop()
                } catch (t: Throwable) {
                }
                rec?.release()
            }
        }.also {
            it.isDaemon = true
            it.start()
        }

        fun stop() {
            running = false
            thread.join(400)
        }
    }

    // ------------------------------------------------------------------ playback

    private fun newTrack(usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION): AudioTrack {
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(min, 4800))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Plays incoming call frames with a small jitter buffer. */
    private class CallPlayer(val track: AudioTrack) {
        val queue = LinkedBlockingDeque<ShortArray>()
        @Volatile var running = true
        private val thread = Thread {
            try {
                // Wait for a few frames before starting so short network gaps do not stutter.
                var waited = 0
                while (running && queue.size < 3 && waited < 1000) {
                    Thread.sleep(20)
                    waited += 20
                }
                track.play()
                val silence = ShortArray(Adpcm.FRAME_SAMPLES)
                while (running) {
                    val frame = queue.poll(60, TimeUnit.MILLISECONDS) ?: silence
                    track.write(frame, 0, frame.size)
                }
            } catch (t: Throwable) {
            } finally {
                try {
                    track.stop()
                } catch (t: Throwable) {
                }
                track.release()
            }
        }.also {
            it.isDaemon = true
            it.start()
        }

        fun add(pcm: ShortArray) {
            while (queue.size > 12) queue.pollFirst() // too far behind: drop the oldest
            queue.add(pcm)
        }

        fun stop() {
            running = false
            thread.join(400)
        }
    }

    // ------------------------------------------------------------------ call API

    private var callRecorder: Recorder? = null
    private var callPlayer: CallPlayer? = null

    fun startCall(sendFrame: (ByteArray) -> Unit) {
        stopCall()
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = true // loudspeaker by default, so both phones can be heard on a table
        raiseCallVolume()
        callPlayer = CallPlayer(newTrack(AudioAttributes.USAGE_VOICE_COMMUNICATION))
        callRecorder = Recorder(sendFrame, { micStatus.value = it })
    }

    /** The call has its own volume. If it was left low, bring it to a comfortable level. */
    private fun raiseCallVolume() {
        try {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            if (audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL) < (max * 0.7).toInt()) {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, (max * 0.8).toInt(), 0)
            }
        } catch (e: SecurityException) {
            // Do-not-disturb can block volume changes; the user can still use the volume buttons.
        }
    }

    fun onCallFrame(frame: ByteArray) {
        val pcm = Adpcm.decodeFrame(frame) ?: return
        callPlayer?.add(pcm)
    }

    private val _micStatus = MutableStateFlow("OFF")
    val micStatus: MutableStateFlow<String> get() = _micStatus

    fun stopCall() {
        _micStatus.value = "OFF"
        callRecorder?.stop()
        callRecorder = null
        callPlayer?.stop()
        callPlayer = null
        audioManager.mode = AudioManager.MODE_NORMAL
        audioManager.isSpeakerphoneOn = false
    }

    fun setSpeaker(on: Boolean) {
        audioManager.isSpeakerphoneOn = on
    }

    // ------------------------------------------------------------------ push-to-talk clips

    private var clipRecorder: Recorder? = null
    private val clipBuffer = ByteArrayOutputStream()
    private var clipFrames = 0

    fun startClip() {
        stopClipRecording()
        clipBuffer.reset()
        clipFrames = 0
        clipRecorder = Recorder(onFrame = { frame ->
            synchronized(clipBuffer) {
                if (clipFrames < MAX_CLIP_FRAMES) {
                    clipBuffer.write(frame)
                    clipFrames++
                }
            }
        })
    }

    /** Stops recording and returns the clip (frames back to back), or null if it was too short. */
    fun finishClip(): ByteArray? {
        stopClipRecording()
        val bytes = synchronized(clipBuffer) { clipBuffer.toByteArray() }
        return if (bytes.size >= Adpcm.FRAME_BYTES * 15) bytes else null // at least ~0.45 s
    }

    private fun stopClipRecording() {
        clipRecorder?.stop()
        clipRecorder = null
    }

    @Volatile private var clipPlaying: Thread? = null

    fun playClip(path: String) {
        stopClipPlayback()
        val thread = Thread {
            var track: AudioTrack? = null
            try {
                val data = File(path).readBytes()
                track = newTrack(AudioAttributes.USAGE_MEDIA)
                track.play()
                var off = 0
                while (off + Adpcm.FRAME_BYTES <= data.size && !Thread.currentThread().isInterrupted) {
                    val pcm = Adpcm.decodeFrame(data.copyOfRange(off, off + Adpcm.FRAME_BYTES)) ?: break
                    track.write(pcm, 0, pcm.size)
                    off += Adpcm.FRAME_BYTES
                }
            } catch (t: Throwable) {
            } finally {
                try {
                    track?.stop()
                } catch (t: Throwable) {
                }
                track?.release()
            }
        }
        thread.isDaemon = true
        clipPlaying = thread
        thread.start()
    }

    fun stopClipPlayback() {
        clipPlaying?.interrupt()
        clipPlaying = null
    }

    fun clipSeconds(path: String): Float = (File(path).length() / Adpcm.FRAME_BYTES) * Adpcm.FRAME_MS / 1000f
}
