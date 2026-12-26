package app.traductorenvivo.engine

import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Canary 180M Flash. Cargarlo tarda: no construirlo en el hilo principal ni por cada frase. */
class CanaryTranslator(directory: File, threads: Int) : SpeechTranslator {
    private val mutex = Mutex()
    private val recognizer = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                canary = OfflineCanaryModelConfig(
                    encoder = File(directory, "encoder.int8.onnx").path,
                    decoder = File(directory, "decoder.int8.onnx").path,
                    srcLang = "en",
                    tgtLang = "es",
                ),
                tokens = File(directory, "tokens.txt").path,
                numThreads = threads,
            ),
        ),
    )

    override suspend fun translate(samples: FloatArray): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                recognizer.decode(stream)
                recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    override fun close() = recognizer.release()

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
