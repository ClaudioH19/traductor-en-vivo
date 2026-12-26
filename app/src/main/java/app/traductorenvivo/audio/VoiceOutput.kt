package app.traductorenvivo.audio

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams

/** Destino de la voz traducida. Se usa desde un solo hilo. */
interface VoiceSink {
    /** Audio entregado que todavía no suena. */
    val pendingMs: Long

    /** Espera si el búfer está lleno. Devuelve falso si ahora no se puede hablar. */
    fun write(samples: FloatArray, sampleRate: Int, speed: Float): Boolean

    /** Corta lo que quede y devuelve el volumen al original. */
    fun finish()
}

/** Reproduce la voz encima del original, que baja con la primera muestra y vuelve en [finish]. */
class VoiceOutput(private val audioManager: AudioManager, private val ducker: OriginalDucker) : VoiceSink {
    private var track: AudioTrack? = null
    private var throughAlarm = false
    private var written = 0L
    private var speed = 1f

    override val pendingMs: Long
        get() {
            val current = track ?: return 0
            val frames = written - (current.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
            return (frames.coerceAtLeast(0) * 1_000 / current.sampleRate / speed).toLong()
        }

    override fun write(samples: FloatArray, sampleRate: Int, speed: Float): Boolean {
        if (!ducker.lower() || ducker.interrupted) {
            finish()
            return false
        }
        if (track != null && throughAlarm != ducker.usesVolume) releaseTrack()
        val current = track ?: open(sampleRate).also { track = it }
        if (speed != this.speed) {
            // Algunos teléfonos rechazan velocidades fuera de lo que admite su búfer: sigue la anterior.
            runCatching { current.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f) }
                .onSuccess { this.speed = speed }
        }
        val count = current.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        if (count < 0) {
            finish()
            return false
        }
        written += count
        return true
    }

    private fun open(sampleRate: Int): AudioTrack {
        throughAlarm = ducker.usesVolume
        written = 0
        speed = 1f
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        val current = AudioTrack.Builder()
            .setAudioAttributes(ducker.voiceAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBytes * 2, sampleRate * BUFFER_MS / 1_000 * Float.SIZE_BYTES))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        // Las alarmas suenan también por el parlante aunque haya audífonos; así se evita.
        if (throughAlarm) current.preferredDevice = headphones()
        current.play()
        return current
    }

    private fun headphones(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in HEADPHONES }

    override fun finish() {
        releaseTrack()
        ducker.restore()
    }

    private fun releaseTrack() {
        track?.release()
        track = null
    }

    companion object {
        /** Android no empieza a sonar hasta llenar el búfer: cada frase debe traer al menos esto. */
        const val BUFFER_MS = 200

        private val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}
