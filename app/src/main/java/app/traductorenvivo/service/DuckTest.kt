package app.traductorenvivo.service

import app.traductorenvivo.audio.Downsampler
import app.traductorenvivo.audio.DuckComparison
import app.traductorenvivo.audio.Level
import app.traductorenvivo.audio.Wav

/**
 * Prueba de 30 s: tres ciclos de 5 s sin voz y 5 s con voz. El reloj es el audio capturado.
 * Toda la memoria se reserva al inicio, porque [onBlock] corre en el hilo de captura.
 */
class DuckTest(keepAudio: Boolean, private val playVoice: () -> Unit) {
    private val recording = if (keepAudio) ShortArray(TOTAL_SAMPLES) else null
    private val comparison = DuckComparison(settleSamples = Downsampler.OUTPUT_RATE)
    private var position = 0
    private var voicesStarted = 0

    val seconds get() = position / Downsampler.OUTPUT_RATE

    /** Devuelve verdadero cuando la prueba terminó. */
    fun onBlock(
        samples: FloatArray, count: Int, level: Level, ducking: Boolean, playerActive: Boolean,
    ): Boolean {
        val used = minOf(count, TOTAL_SAMPLES - position)
        if (recording != null) {
            for (i in 0 until used) {
                recording[position + i] =
                    (samples[i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
            }
        }
        comparison.add(level, count, ducking, playerActive)
        position += used

        val nextVoiceAt = PHASE_SAMPLES * (2 * voicesStarted + 1)
        if (voicesStarted < CYCLES && position >= nextVoiceAt) {
            voicesStarted++
            playVoice()
        }
        return position >= TOTAL_SAMPLES
    }

    fun result() = comparison.result()

    fun wav() = recording?.let { Wav(Downsampler.OUTPUT_RATE, it) }

    companion object {
        const val TOTAL_SECONDS = 30
        private const val CYCLES = 3
        private const val TOTAL_SAMPLES = TOTAL_SECONDS * Downsampler.OUTPUT_RATE
        private const val PHASE_SAMPLES = TOTAL_SAMPLES / (2 * CYCLES)
    }
}
