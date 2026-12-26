package app.traductorenvivo.audio

import kotlin.math.abs
import kotlin.math.log10

/** Nivel de un bloque de audio en escala completa (1.0 = 0 dBFS). */
data class Level(val power: Double, val peak: Float) {
    val dbfs: Float get() = powerToDb(power)

    companion object {
        const val FLOOR_DB = -100f

        fun of(samples: FloatArray, count: Int): Level {
            if (count == 0) return Level(0.0, 0f)
            var sum = 0.0
            var peak = 0f
            for (i in 0 until count) {
                val sample = samples[i]
                sum += sample.toDouble() * sample
                peak = maxOf(peak, abs(sample))
            }
            return Level(sum / count, peak)
        }

        fun powerToDb(power: Double): Float =
            if (power <= 0.0) FLOOR_DB else maxOf(FLOOR_DB, (10 * log10(power)).toFloat())
    }
}
