package app.traductorenvivo.bench

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import app.traductorenvivo.audio.VoicePlayer
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.engine.PocketSynthesizer
import app.traductorenvivo.models.ModelCatalog
import app.traductorenvivo.models.ModelStore
import app.traductorenvivo.service.CaptureStore
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BenchmarkState(
    val modelsReady: Boolean = false,
    /** Qué se está haciendo, o null si no hay nada en curso. */
    val task: String? = null,
    /** Avance de 0 a 100, o null si no se puede estimar. */
    val percent: Int? = null,
    val error: String? = null,
    val report: String? = null,
    val translations: List<String> = emptyList(),
)

/** Vive en el proceso, no en la pantalla: girar el teléfono no corta una medición de minutos. */
class BenchmarkSession private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = ModelStore.of(context)
    private val mutableState = MutableStateFlow(BenchmarkState(modelsReady = store.isReady))
    private var job: Job? = null
    private val player = VoicePlayer(context.getSystemService(AudioManager::class.java)) { message ->
        mutableState.update { it.copy(error = message) }
    }

    val state: StateFlow<BenchmarkState> = mutableState
    val downloadMegabytes = store.totalBytes / 1_000_000

    fun download() = start("Descargando modelos") {
        store.download { bytes ->
            val percent = (bytes * 100 / store.totalBytes).toInt()
            mutableState.update { if (it.percent == percent) it else it.copy(percent = percent) }
        }
        mutableState.update { it.copy(modelsReady = store.isReady) }
    }

    fun measure() = start("Preparando la medición") {
        check(!CaptureStore.status.running) { "Detén la captura antes de medir: comparten el procesador y la memoria" }
        val result = Benchmark(context, store).run { step -> mutableState.update { it.copy(task = step) } }
        mutableState.update { it.copy(report = result.toMarkdown(), translations = result.translations) }
    }

    fun playVoice(voice: PocketSynthesizer.Voice) = start("Preparando la voz") {
        val directory = store.file(ModelCatalog.POCKET_DIRECTORY)
        val clip = PocketSynthesizer(directory, voice, threads = 2).use { synthesizer ->
            val blocks = synthesizer.synthesize(SAMPLE_TEXT).toList()
            val samples = ShortArray(blocks.sumOf { it.size })
            var position = 0
            for (block in blocks) for (sample in block) {
                samples[position++] = (sample * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
            }
            Wav(synthesizer.sampleRate, samples)
        }
        player.play(clip)
    }

    fun cancel() {
        job?.cancel()
    }

    private fun start(task: String, block: suspend () -> Unit) {
        // Una tarea cancelada sigue ocupando los modelos hasta que termina de cerrarse.
        if (job?.isCompleted == false) return
        mutableState.update { it.copy(task = task, percent = null, error = null) }
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnknownHostException) {
                mutableState.update { it.copy(error = "Sin conexión a internet. Lo ya descargado se conserva.") }
            } catch (e: Exception) {
                mutableState.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                mutableState.update { it.copy(task = null, percent = null) }
            }
        }
    }

    companion object {
        private const val SAMPLE_TEXT =
            "Hola. Así sonará la traducción de tus videos. ¿Se entiende bien, o prefieres la otra voz?"

        @SuppressLint("StaticFieldLeak") // Guarda el contexto de la aplicación, no el de una pantalla.
        private var instance: BenchmarkSession? = null

        @Synchronized
        fun get(context: Context): BenchmarkSession =
            instance ?: BenchmarkSession(context.applicationContext).also { instance = it }
    }
}
