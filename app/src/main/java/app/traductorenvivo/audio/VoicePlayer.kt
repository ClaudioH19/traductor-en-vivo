package app.traductorenvivo.audio

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reproduce la voz encima del original. Pide foco para que el sistema atenúe las otras apps
 * y lo suelta siempre al terminar, también si algo falla.
 */
class VoicePlayer(
    private val audioManager: AudioManager,
    private val onEvent: (String) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "voz") }
    private val busy = AtomicBoolean(false)

    @Volatile
    private var cancelled = false

    /** Verdadero mientras se le pide al original que baje el volumen. */
    @Volatile
    var isDucking = false
        private set

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(::onFocusChange, Handler(Looper.getMainLooper()))
            .build()

    /** Devuelve falso si ya hay una voz sonando. */
    fun play(clip: Wav): Boolean {
        if (cancelled || !busy.compareAndSet(false, true)) return false
        executor.execute {
            try {
                playWithFocus(clip)
            } catch (e: RuntimeException) {
                onEvent("No se pudo reproducir la voz: ${e.message}")
            } finally {
                busy.set(false)
            }
        }
        return true
    }

    private fun playWithFocus(clip: Wav) {
        val granted = audioManager.requestAudioFocus(focusRequest)
        if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            onEvent("Android no concedió el foco de audio. ¿Hay una llamada en curso?")
            return
        }
        interrupted = false
        isDucking = true
        try {
            playClip(clip)
        } finally {
            isDucking = false
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    private fun playClip(clip: Wav) {
        val minBytes = AudioTrack.getMinBufferSize(
            clip.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(clip.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBytes, clip.sampleRate / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            // El silencio final empuja las últimas muestras fuera del búfer.
            val samples = clip.samples.copyOf(clip.samples.size + clip.sampleRate / 5)
            val chunk = clip.sampleRate / 20
            var offset = 0
            while (offset < samples.size && !shouldStop()) {
                val written = track.write(samples, offset, minOf(chunk, samples.size - offset))
                check(written >= 0) { "código $written" }
                offset += written
            }
            val deadline = SystemClock.elapsedRealtime() + 1_500
            while (track.playbackHeadPosition < clip.samples.size && !shouldStop() &&
                SystemClock.elapsedRealtime() < deadline
            ) {
                SystemClock.sleep(10)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    @Volatile
    private var interrupted = false

    private fun shouldStop() = cancelled || interrupted

    private fun onFocusChange(change: Int) {
        // Una llamada o alarma tiene prioridad sobre la traducción.
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            interrupted = true
        }
    }

    fun close() {
        cancelled = true
        executor.shutdown()
    }
}
