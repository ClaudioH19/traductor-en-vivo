package app.traductorenvivo.engine

import app.traductorenvivo.audio.Wav
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Pocket TTS en español con una voz fija. Cargarlo tarda: no construirlo en el hilo principal. */
class PocketSynthesizer(directory: File, voice: Voice, threads: Int) : SpeechSynthesizer {
    enum class Voice(val fileName: String) { ANDREA("andrea.wav"), ENRIQUE("enrique.wav") }

    private val mutex = Mutex()
    private val tts = OfflineTts(
        config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                pocket = OfflineTtsPocketModelConfig(
                    lmFlow = File(directory, "lm_flow.int8.onnx").path,
                    lmMain = File(directory, "lm_main.int8.onnx").path,
                    encoder = File(directory, "encoder.onnx").path,
                    decoder = File(directory, "decoder.int8.onnx").path,
                    textConditioner = File(directory, "text_conditioner.onnx").path,
                    vocabJson = File(directory, "vocab.json").path,
                    tokenScoresJson = File(directory, "token_scores.json").path,
                    voiceEmbeddingCacheCapacity = 1,
                ),
                numThreads = threads,
            ),
        ),
    )
    private val generation = Wav.parse(File(directory, voice.fileName).readBytes()).let { reference ->
        val length = minOf(reference.samples.size, REFERENCE_SECONDS * reference.sampleRate)
        GenerationConfig(
            referenceAudio = FloatArray(length) { reference.samples[it] / 32768f },
            referenceSampleRate = reference.sampleRate,
            numSteps = FLOW_STEPS,
            extra = mapOf("chunk_size" to "$CHUNK_FRAMES", "max_char_in_sentence" to "$MAX_SENTENCE"),
        )
    }

    override val sampleRate = tts.sampleRate()

    override fun synthesize(text: String): Flow<FloatArray> = channelFlow {
        mutex.withLock {
            for (piece in SpokenText.pieces(SpokenText.normalize(text))) {
                ensureActive()
                tts.generateWithConfigAndCallback(piece, generation) { samples ->
                    // Devolver 0 interrumpe la generación si ya nadie escucha.
                    if (trySendBlocking(samples.copyOf()).isSuccess) 1 else 0
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    override fun close() = tts.release()

    private companion object {
        /** La RAM crece con la referencia: con 10 s ocupa cerca del doble que con 5 s. */
        const val REFERENCE_SECONDS = 5
        const val FLOW_STEPS = 2

        /** Cuadros de 80 ms por bloque de audio. */
        const val CHUNK_FRAMES = 4
        const val MAX_SENTENCE = 100
    }
}
