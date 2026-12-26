package app.traductorenvivo.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Hace que el original suene más bajo mientras habla la traducción.
 *
 * Parte pidiendo foco de audio, para que Android atenúe las otras apps. Si el original se pausa en vez
 * de bajar, cambia por el resto de la sesión: reduce el volumen multimedia y la voz usa el de alarmas.
 */
class OriginalDucker(
    context: Context,
    private val onEvent: (String) -> Unit,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val savedVolume = savedVolume(context)
    private var closed = false
    private var lowered = false
    private var loweredAtMs = 0L

    /** Otra app tomó el audio, por ejemplo una llamada o un video nuevo. */
    @Volatile
    var interrupted = false
        private set

    /** Verdadero si el original se pausó y ahora se baja el volumen multimedia. */
    @Volatile
    var usesVolume = false
        private set

    val voiceAttributes: AudioAttributes get() = if (usesVolume) ALARM else ASSISTANT

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(ASSISTANT)
        .setOnAudioFocusChangeListener(
            { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    interrupted = true
                }
            },
            Handler(Looper.getMainLooper()),
        )
        .build()

    /** Devuelve falso si ahora no corresponde hablar. */
    @Synchronized
    fun lower(): Boolean {
        if (closed || audioManager.mode != AudioManager.MODE_NORMAL) return false
        if (lowered) return true
        interrupted = false
        loweredAtMs = clockMs()
        if (usesVolume) {
            lowerVolume()
        } else if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return false
        }
        lowered = true
        return true
    }

    @Synchronized
    fun restore() {
        if (!lowered) return
        lowered = false
        if (usesVolume) restoreVolume(audioManager, savedVolume) else audioManager.abandonAudioFocusRequest(focusRequest)
    }

    /** Avisar cada vez que el original deja de sonar. */
    @Synchronized
    fun onOriginalStopped() {
        if (usesVolume || !lowered || clockMs() - loweredAtMs > PAUSE_WINDOW_MS) return
        audioManager.abandonAudioFocusRequest(focusRequest) // con esto el original suele seguir solo
        usesVolume = true
        lowerVolume()
        onEvent(
            "El video se pausó al hablar. Desde ahora baja el volumen multimedia y la voz usa el volumen de " +
                "alarmas. Si el video no sigue solo, reprodúcelo",
        )
    }

    private fun lowerVolume() {
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = maxOf(1, current / 2)
        if (target >= current) return
        // Se guarda antes de bajar: si la app muere hablando, se restaura al volver a abrirla.
        savedVolume.edit().putInt(ORIGINAL, current).putInt(LOWERED, target).commit()
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }

    @Synchronized
    fun close() {
        restore()
        closed = true
    }

    companion object {
        private const val ORIGINAL = "original"
        private const val LOWERED = "bajado"

        /** Una app que se pausa por el foco lo hace enseguida; más tarde fue el usuario o terminó el video. */
        private const val PAUSE_WINDOW_MS = 1_500L

        private val ASSISTANT = attributes(AudioAttributes.USAGE_ASSISTANT)
        private val ALARM = attributes(AudioAttributes.USAGE_ALARM)

        private fun attributes(usage: Int) = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        private fun savedVolume(context: Context) = context.getSharedPreferences("volumen", Context.MODE_PRIVATE)

        /** Repone el volumen si la app se cerró de golpe mientras hablaba. */
        fun recover(context: Context) =
            restoreVolume(context.getSystemService(AudioManager::class.java), savedVolume(context))

        private fun restoreVolume(audioManager: AudioManager, saved: SharedPreferences) {
            val original = saved.getInt(ORIGINAL, -1)
            if (original < 0) return
            // Si el usuario movió el volumen entretanto, se respeta.
            if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == saved.getInt(LOWERED, -1)) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0)
            }
            saved.edit().clear().commit()
        }
    }
}
