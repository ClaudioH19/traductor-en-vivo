package app.traductorenvivo.pipeline

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/** Corta el audio de 16 kHz en frases. No es seguro usarlo desde varios hilos. */
class PhraseSplitter(model: File) : AutoCloseable {
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = model.path,
                minSilenceDuration = 0.35f,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW,
                // Pasado este largo el VAD busca una pausa con más ganas; no es un corte exacto.
                maxSpeechDuration = 8f,
            ),
        ),
    )
    private val window = FloatArray(WINDOW)
    private var filled = 0

    fun accept(samples: FloatArray, count: Int = samples.size, onPhrase: (FloatArray) -> Unit) {
        for (i in 0 until count) {
            window[filled++] = samples[i]
            if (filled == WINDOW) {
                filled = 0
                vad.acceptWaveform(window)
                drain(onPhrase)
            }
        }
    }

    /** Entrega lo que quede pendiente al terminar el audio. */
    fun flush(onPhrase: (FloatArray) -> Unit) {
        vad.flush()
        drain(onPhrase)
    }

    private fun drain(onPhrase: (FloatArray) -> Unit) {
        while (!vad.empty()) {
            onPhrase(vad.front().samples)
            vad.pop()
        }
    }

    override fun close() = vad.release()

    private companion object {
        const val WINDOW = 512
    }
}
