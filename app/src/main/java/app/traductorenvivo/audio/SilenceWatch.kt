package app.traductorenvivo.audio

/**
 * Una app que bloquea la captura entrega silencio digital, no un error. Se sospecha un bloqueo
 * cuando hay un reproductor activo y durante varios segundos no llega ninguna señal.
 */
class SilenceWatch(private val limitSamples: Int) {
    private var silentSamples = 0

    fun isBlocked(level: Level, count: Int, playerActive: Boolean): Boolean {
        silentSamples = if (playerActive && level.peak < SILENCE_PEAK) {
            minOf(limitSamples, silentSamples + count)
        } else {
            0
        }
        return silentSamples >= limitSamples
    }

    private companion object {
        const val SILENCE_PEAK = 1e-4f // -80 dBFS
    }
}
