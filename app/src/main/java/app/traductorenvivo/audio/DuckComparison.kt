package app.traductorenvivo.audio

import kotlin.math.abs

/**
 * Compara el nivel capturado mientras se pide atenuar el original y mientras no.
 *
 * Tras cada cambio se ignora [settleSamples], porque el volumen baja y sube de forma gradual.
 */
class DuckComparison(private val settleSamples: Int) {
    private class Bucket {
        var energy = 0.0
        var activeSamples = 0L
        var totalSamples = 0L

        val db get() = if (activeSamples == 0L) Level.FLOOR_DB else Level.powerToDb(energy / activeSamples)
        val activeRatio get() = if (totalSamples == 0L) 0.0 else activeSamples.toDouble() / totalSamples
    }

    private val normal = Bucket()
    private val ducked = Bucket()
    private var lastDucked = false
    private var sinceChange = Int.MAX_VALUE / 2

    fun add(level: Level, count: Int, isDucked: Boolean, playerActive: Boolean) {
        if (isDucked != lastDucked) {
            lastDucked = isDucked
            sinceChange = 0
        }
        val settled = sinceChange >= settleSamples
        sinceChange = minOf(Int.MAX_VALUE / 2, sinceChange + count)
        if (!settled) return

        val bucket = if (isDucked) ducked else normal
        bucket.totalSamples += count
        if (playerActive) {
            bucket.activeSamples += count
            bucket.energy += level.power * count
        }
    }

    fun result(): Result {
        val difference = ducked.db - normal.db
        val verdict = when {
            ducked.totalSamples == 0L -> Verdict.NO_VOICE
            normal.activeRatio < 0.2 || normal.db < MIN_SIGNAL_DB -> Verdict.NO_SIGNAL
            ducked.activeRatio < 0.8 -> Verdict.ORIGINAL_PAUSED
            abs(difference) <= SAME_DB -> Verdict.CAPTURE_UNAFFECTED
            difference <= -ATTENUATED_DB -> Verdict.CAPTURE_ATTENUATED
            else -> Verdict.INCONCLUSIVE
        }
        return Result(normal.db, ducked.db, difference, ducked.activeRatio, verdict)
    }

    data class Result(
        val normalDb: Float,
        val duckedDb: Float,
        val differenceDb: Float,
        /** Parte del tiempo con voz en que el original siguió activo, de 0 a 1. */
        val activeWhileDucked: Double,
        val verdict: Verdict,
    )

    enum class Verdict {
        NO_VOICE, NO_SIGNAL, ORIGINAL_PAUSED, CAPTURE_UNAFFECTED, CAPTURE_ATTENUATED, INCONCLUSIVE
    }

    private companion object {
        const val MIN_SIGNAL_DB = -60f
        const val SAME_DB = 3f
        const val ATTENUATED_DB = 6f
    }
}
