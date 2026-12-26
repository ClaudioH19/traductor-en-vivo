package app.traductorenvivo.pipeline

import java.util.Locale

/** Lleva la cuenta de una sesión de subtítulos para comprobar el criterio del hito 3. */
class LiveStats(private val startMs: Long) {
    private class Caption(val minute: Int, val delaySeconds: Double)

    private val captions = ArrayList<Caption>()
    private var skippedSeconds = 0.0
    private var interruptions = 0
    private var peakRamMb = 0

    @Synchronized
    fun caption(nowMs: Long, delayMs: Long, ramMb: Int) {
        captions += Caption(((nowMs - startMs) / 60_000).toInt(), delayMs / 1_000.0)
        peakRamMb = maxOf(peakRamMb, ramMb)
    }

    @Synchronized
    fun skipped(seconds: Double) {
        skippedSeconds += seconds
    }

    @Synchronized
    fun interrupted() {
        interruptions++
    }

    /** Informe para compartir, o null si no hubo subtítulos. */
    @Synchronized
    fun report(nowMs: Long, device: String): String? {
        if (captions.isEmpty()) return null
        val minutes = (nowMs - startMs) / 60_000.0
        val delays = captions.map { it.delaySeconds }
        val third = maxOf(1, delays.size / 3)
        val first = delays.take(third).average()
        val last = delays.takeLast(third).average()
        val problems = buildList {
            if (minutes < TARGET_MINUTES) add("la prueba debe durar $TARGET_MINUTES minutos")
            if (last > first + MAX_GROWTH_SECONDS) add("el retraso creció de ${number(first)} a ${number(last)} s")
            if (skippedSeconds > 0) add("se saltaron ${number(skippedSeconds)} s de audio")
        }
        val byMinute = captions.groupBy({ it.minute }, { it.delaySeconds }).toSortedMap().values
            .joinToString(" · ") { number(it.average()) }
        return """
            Subtítulos en vivo: $device
            ${if (problems.isEmpty()) "Cumple el criterio del hito 3." else "Todavía no cumple: ${problems.joinToString("; ")}."}
            - Duración: ${number(minutes)} min, ${captions.size} frases
            - Retraso medio: ${number(delays.average())} s; el peor: ${number(delays.max())} s
            - Retraso en cada minuto con voz: $byMinute
            - Interrupciones de audio superadas: $interruptions
            - RAM máxima: $peakRamMb MB
        """.trimIndent()
    }

    private fun number(value: Double) = "%.1f".format(Locale.ROOT, value).replace('.', ',')

    private companion object {
        const val TARGET_MINUTES = 10
        const val MAX_GROWTH_SECONDS = 1.0
    }
}
