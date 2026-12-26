package app.traductorenvivo.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Convierte PCM estéreo de 48 kHz (16 bits, intercalado) en mono de 16 kHz float32.
 *
 * Mezcla a mono, filtra lo que está sobre 8 kHz (si no, se plegaría como ruido) y conserva una
 * de cada tres muestras. Guarda estado entre bloques: no es seguro usarlo desde varios hilos.
 */
class Downsampler {
    private val history = FloatArray(TAPS)
    private var writeIndex = 0
    private var phase = 0

    /** Escribe en [out] y devuelve cuántas muestras mono produjo. */
    fun process(stereo: ShortArray, shortCount: Int, out: FloatArray): Int {
        var produced = 0
        for (frame in 0 until shortCount / 2) {
            history[writeIndex] = (stereo[2 * frame] + stereo[2 * frame + 1]) / 65536f
            writeIndex = (writeIndex + 1) % TAPS
            if (++phase == FACTOR) {
                phase = 0
                out[produced++] = filter()
            }
        }
        return produced
    }

    private fun filter(): Float {
        var sum = 0f
        var index = writeIndex // muestra más antigua
        for (coefficient in COEFFICIENTS) {
            sum += coefficient * history[index]
            if (++index == TAPS) index = 0
        }
        return sum
    }

    companion object {
        const val INPUT_RATE = 48_000
        const val OUTPUT_RATE = 16_000
        const val FACTOR = INPUT_RATE / OUTPUT_RATE

        private const val TAPS = 127
        private const val CUTOFF_HZ = 7_000.0

        /** Pasa bajos: sinc con ventana de Blackman, normalizado a ganancia 1. */
        private val COEFFICIENTS: FloatArray = run {
            val normalizedCutoff = CUTOFF_HZ / INPUT_RATE
            val center = (TAPS - 1) / 2
            val raw = DoubleArray(TAPS) { i ->
                val x = (i - center).toDouble()
                val sinc = if (i == center) 2 * normalizedCutoff
                else sin(2 * PI * normalizedCutoff * x) / (PI * x)
                val angle = 2 * PI * i / (TAPS - 1)
                sinc * (0.42 - 0.5 * cos(angle) + 0.08 * cos(2 * angle))
            }
            val gain = raw.sum()
            FloatArray(TAPS) { (raw[it] / gain).toFloat() }
        }
    }
}
