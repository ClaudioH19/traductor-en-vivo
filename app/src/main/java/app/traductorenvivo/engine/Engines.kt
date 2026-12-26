package app.traductorenvivo.engine

import kotlinx.coroutines.flow.Flow

/** Voz en inglés → texto en español. */
interface SpeechTranslator : AutoCloseable {
    /** Recibe PCM de 16 kHz mono y devuelve texto en español, vacío si no hay habla. */
    suspend fun translate(samples: FloatArray): String
}

/**
 * Texto en español → voz. La velocidad se ajusta al reproducir, no aquí: Pocket TTS no admite
 * cambiarla al generar.
 */
interface SpeechSynthesizer : AutoCloseable {
    val sampleRate: Int

    /** Entrega audio por bloques a medida que se genera. */
    fun synthesize(text: String): Flow<FloatArray>
}
