package app.traductorenvivo.service

import android.net.Uri
import app.traductorenvivo.audio.Level
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Sin modelos descargados solo hay captura ([OFF]). */
enum class LiveState { OFF, LOADING, ON }

/** Lo que la pantalla necesita saber del servicio. */
data class CaptureStatus(
    val running: Boolean = false,
    val levelDb: Float = Level.FLOOR_DB,
    val blocked: Boolean = false,
    /** Segundos transcurridos de la prueba, o null si no hay una en curso. */
    val testSeconds: Int? = null,
    val report: String? = null,
    val recording: Uri? = null,
    val events: List<String> = emptyList(),
    val live: LiveState = LiveState.OFF,
    /** Subtítulos de la sesión, del más antiguo al más nuevo. */
    val captions: List<String> = emptyList(),
)

/** Estado compartido dentro del proceso. Lo escriben varios hilos; la pantalla solo lo lee. */
object CaptureStore {
    private const val MAX_EVENTS = 30
    private const val MAX_CAPTIONS = 1_000
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

    @Volatile
    var status = CaptureStatus()
        private set

    /** Con la app a la vista, el subtítulo flotante sobra. */
    @Volatile
    var screenVisible = false

    @Synchronized
    fun update(change: (CaptureStatus) -> CaptureStatus) {
        status = change(status)
    }

    fun addCaption(text: String) = update { it.copy(captions = (it.captions + text).takeLast(MAX_CAPTIONS)) }

    fun log(event: String) = update {
        val line = "${LocalTime.now().format(timeFormat)}  $event"
        it.copy(events = (listOf(line) + it.events).take(MAX_EVENTS))
    }
}
