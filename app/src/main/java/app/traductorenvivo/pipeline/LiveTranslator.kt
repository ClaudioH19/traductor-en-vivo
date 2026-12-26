package app.traductorenvivo.pipeline

import app.traductorenvivo.engine.SpeechTranslator
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Audio capturado → subtítulos en español.
 *
 * El corte en frases y la traducción corren por separado, unidos por colas con límite. La captura
 * nunca espera: si algo no da abasto, se salta audio y se avisa.
 */
class LiveTranslator(
    private val openSplitter: () -> SpeechSplitter,
    private val openTranslator: () -> SpeechTranslator,
    private val listener: Listener,
    private val clockMs: () -> Long,
) : AutoCloseable {

    /** Las llamadas llegan desde hilos de trabajo, incluido el de captura: deben volver enseguida. */
    interface Listener {
        /** Los modelos terminaron de cargar. */
        fun onReady()

        /** [delayMs] va desde que la frase terminó de sonar hasta tener el texto. */
        fun onCaption(text: String, delayMs: Long)

        /** Se descartó audio para no acumular retraso. */
        fun onSkipped(seconds: Double)

        /** La traducción se detuvo y no va a seguir. */
        fun onFailure(error: Throwable)
    }

    private class Block(val samples: FloatArray, val capturedAtMs: Long)
    private class Pending(val samples: FloatArray, val endedAtMs: Long)

    private val scope = CoroutineScope(
        Job() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> listener.onFailure(error) },
    )
    private val audio = Channel<Block>(MAX_AUDIO_BLOCKS)
    private val phrases = PhraseQueue<Pending>(MAX_WAITING_SECONDS * SAMPLE_RATE) { it.samples.size }

    fun start() {
        scope.launch { split() }
        scope.launch { translate() }
    }

    /** Copia el bloque, que el llamador puede reutilizar. */
    fun accept(samples: FloatArray, count: Int) {
        val sent = audio.trySend(Block(samples.copyOf(count), clockMs()))
        if (sent.isFailure && !sent.isClosed) listener.onSkipped(count.toDouble() / SAMPLE_RATE)
    }

    private suspend fun split() = openSplitter().use { splitter ->
        for (block in audio) {
            splitter.accept(block.samples, block.samples.size) { phrase ->
                val endedAt = block.capturedAtMs - phrase.trailingSamples * 1_000L / SAMPLE_RATE
                val dropped = phrases.put(Pending(phrase.samples, endedAt))
                if (dropped > 0) listener.onSkipped(dropped.toDouble() / SAMPLE_RATE)
            }
        }
    }

    private suspend fun translate() = openTranslator().use { translator ->
        listener.onReady()
        while (true) {
            val phrase = phrases.take()
            val text = translator.translate(phrase.samples)
            if (text.isNotBlank()) listener.onCaption(text, clockMs() - phrase.endedAtMs)
        }
    }

    /** No espera: cada etapa libera su modelo en cuanto termina la frase que tiene entre manos. */
    override fun close() {
        audio.close()
        scope.cancel()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000

        /** 30 s en bloques de 100 ms: cubre la carga de los modelos. */
        const val MAX_AUDIO_BLOCKS = 300
        const val MAX_WAITING_SECONDS = 15
    }
}
