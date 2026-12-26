package app.traductorenvivo.audio

import kotlin.math.sqrt

/**
 * Acorta las pausas largas de una frase a medida que se genera. Pocket TTS deja hasta 1 s de silencio
 * al final de cada parte, y ese tiempo atrasa todas las frases que siguen.
 */
class SilenceTrimmer(sampleRate: Int) {
    private val window = maxOf(1, sampleRate / 100)
    private val limit = MAX_MS / 10

    /** Ventanas seguidas en silencio. Al empezar solo se deja pasar un poco. */
    private var quiet = limit - LEADING_MS / 10

    fun trim(samples: FloatArray): FloatArray {
        val kept = FloatArray(samples.size)
        var size = 0
        for (start in samples.indices step window) {
            val end = minOf(start + window, samples.size)
            quiet = if (isQuiet(samples, start, end)) quiet + 1 else 0
            if (quiet > limit) continue
            samples.copyInto(kept, size, start, end)
            size += end - start
        }
        return kept.copyOf(size)
    }

    private fun isQuiet(samples: FloatArray, start: Int, end: Int): Boolean {
        var sum = 0f
        for (i in start until end) sum += samples[i] * samples[i]
        return sqrt(sum / (end - start)) < QUIET_RMS
    }

    companion object {
        const val MAX_MS = 250
        private const val LEADING_MS = 50

        /** Cerca de −44 dBFS; la voz ronda los −20. */
        private const val QUIET_RMS = 0.006f
    }
}
