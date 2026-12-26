package app.traductorenvivo.pipeline

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/** Frase cerrada, de 16 kHz. [trailingSamples] es el audio que pasó desde su final hasta detectarlo. */
class Phrase(val samples: FloatArray, val trailingSamples: Int = 0)

/** Corta el audio de 16 kHz en frases. No es seguro usarlo desde varios hilos. */
interface SpeechSplitter : AutoCloseable {
    fun accept(samples: FloatArray, count: Int, onPhrase: (Phrase) -> Unit)

    /** Entrega lo que quede pendiente al terminar el audio. */
    fun flush(onPhrase: (Phrase) -> Unit)
}

/** Silero VAD. */
class PhraseSplitter(model: File) : SpeechSplitter {
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = model.path,
                minSilenceDuration = PAUSE_SECONDS,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW,
                maxSpeechDuration = MAX_SECONDS,
            ),
        ),
    )
    private val window = FloatArray(WINDOW)
    private var filled = 0
    private var received = 0L

    override fun accept(samples: FloatArray, count: Int, onPhrase: (Phrase) -> Unit) {
        for (i in 0 until count) {
            window[filled++] = samples[i]
            if (filled == WINDOW) {
                filled = 0
                received += WINDOW
                vad.acceptWaveform(window)
                drain(onPhrase)
            }
        }
    }

    override fun flush(onPhrase: (Phrase) -> Unit) {
        vad.flush()
        drain(onPhrase)
    }

    private fun drain(onPhrase: (Phrase) -> Unit) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val trailing = received - (segment.start + segment.samples.size)
            onPhrase(Phrase(segment.samples, trailing.coerceAtLeast(0).toInt()))
        }
    }

    override fun close() = vad.release()

    companion object {
        /** Silencio que cierra una frase. Se eligió midiendo: ver docs/benchmarks.md. */
        const val PAUSE_SECONDS = 0.25f

        /**
         * Pasado este largo el VAD acepta pausas más breves; no es un corte exacto. Con frases largas la
         * voz se atrasa, porque cada una espera a que termine la anterior.
         */
        private const val MAX_SECONDS = 4f
        private const val WINDOW = 512
    }
}
