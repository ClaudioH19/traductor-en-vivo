package app.traductorenvivo.pipeline

import app.traductorenvivo.service.Health
import java.util.Locale

/** Lleva la cuenta de una sesión para comprobar los criterios de los hitos 3 (subtítulos) y 4 (voz). */
class LiveStats(private val startMs: Long, private val withVoice: Boolean) {
    private inner class Delays {
        private val byMinute = sortedMapOf<Int, MutableList<Double>>()
        val all = ArrayList<Double>()

        fun add(nowMs: Long, delayMs: Long) {
            all += delayMs / 1_000.0
            byMinute.getOrPut(((nowMs - startMs) / 60_000).toInt()) { ArrayList() } += delayMs / 1_000.0
        }

        fun perMinute() = byMinute.values.joinToString(" · ") { number(it.average()) }

        /** Promedios del primer y del último tercio, si creció más de lo tolerable. */
        fun growth(): Pair<Double, Double>? {
            val third = maxOf(1, all.size / 3)
            return (all.take(third).average() to all.takeLast(third).average())
                .takeIf { (first, last) -> last > first + MAX_GROWTH_SECONDS }
        }
    }

    private val captions = Delays()
    private val voice = Delays()
    private val health = ArrayList<Health>()
    private var skippedSeconds = 0.0
    private val unqueuedVoice = ArrayList<Double>()
    private var skippedVoices = 0
    private var maxSpeed = 1f
    private var reopenings = 0
    private var peakRamMb = 0

    @Synchronized
    fun caption(nowMs: Long, delayMs: Long, ramMb: Int) {
        captions.add(nowMs, delayMs)
        peakRamMb = maxOf(peakRamMb, ramMb)
    }

    @Synchronized
    fun skipped(seconds: Double) {
        skippedSeconds += seconds
    }

    @Synchronized
    fun spoken(nowMs: Long, delayMs: Long, speed: Float, queued: Boolean) {
        voice.add(nowMs, delayMs)
        if (!queued) unqueuedVoice += delayMs / 1_000.0
        maxSpeed = maxOf(maxSpeed, speed)
    }

    @Synchronized
    fun voiceSkipped() {
        skippedVoices++
    }

    @Synchronized
    fun reopened() {
        reopenings++
    }

    @Synchronized
    fun health(reading: Health) {
        health += reading
    }

    /** Informe para compartir, o null si no hubo subtítulos. */
    @Synchronized
    fun report(nowMs: Long, device: String): String? {
        if (captions.all.isEmpty()) return null
        val minutes = (nowMs - startMs) / 60_000.0
        val target = if (withVoice) VOICE_MINUTES else CAPTION_MINUTES
        val problems = buildList {
            if (minutes < target) add("la prueba debe durar $target minutos")
            captions.growth()?.let { (first, last) ->
                add("el retraso de los subtítulos creció de ${number(first)} a ${number(last)} s")
            }
            if (skippedSeconds > 0) add("se saltaron ${number(skippedSeconds)} s de audio")
            if (peakRamMb > MAX_RAM_MB) add("la RAM pasó de $MAX_RAM_MB MB")
            if (withVoice) addAll(voiceProblems())
        }
        return buildList {
            add("${if (withVoice) "Voz en off" else "Subtítulos en vivo"}: $device")
            val milestone = if (withVoice) 4 else 3
            add(if (problems.isEmpty()) "Cumple el criterio del hito $milestone." else "Todavía no cumple: ${problems.joinToString("; ")}.")
            add("- Duración: ${number(minutes)} min, ${captions.all.size} frases")
            add("- Subtítulos: retraso medio ${number(captions.all.average())} s; el peor, ${number(captions.all.max())} s")
            add("- Subtítulos, minuto a minuto: ${captions.perMinute()}")
            if (withVoice) addAll(voiceLines())
            add("- Veces que hubo que reabrir la captura: $reopenings")
            add("- RAM máxima: $peakRamMb MB")
            addAll(healthLines())
        }.joinToString("\n")
    }

    private fun voiceProblems(): List<String> = buildList {
        if (voice.all.isEmpty()) {
            add("la voz no llegó a sonar")
            return@buildList
        }
        val mean = voice.all.average()
        if (mean > MAX_VOICE_DELAY_SECONDS) add("la voz tarda ${number(mean)} s en empezar y la meta es 2 s")
        voice.growth()?.let { (first, last) -> add("el retraso de la voz creció de ${number(first)} a ${number(last)} s") }
        if (skippedVoices > 0) add("frases sin voz: $skippedVoices")
    }

    private fun voiceLines(): List<String> {
        if (voice.all.isEmpty()) return listOf("- Voz: ninguna frase")
        val onTime = voice.all.count { it <= MAX_VOICE_DELAY_SECONDS } * 100 / voice.all.size
        // Separa lo que tarda el teléfono de lo que agrega esperar a la frase anterior.
        val direct = if (unqueuedVoice.isEmpty()) "ninguna" else "${unqueuedVoice.size}, en ${number(unqueuedVoice.average())} s"
        return listOf(
            "- Voz: empieza en ${number(voice.all.average())} s de promedio; el peor, ${number(voice.all.max())} s; " +
                "$onTime % en 2 s o menos",
            "- Frases que no esperaron a la anterior: $direct",
            "- Voz, minuto a minuto: ${voice.perMinute()}",
            "- Frases sin voz: $skippedVoices; velocidad máxima: ${"%.2f".format(Locale.ROOT, maxSpeed).replace('.', ',')}×",
        )
    }

    private fun healthLines(): List<String> {
        if (health.isEmpty()) return emptyList()
        val charger = if (health.any { it.charging }) "con cargador" else "sin cargador"
        return listOf(
            "- Batería: de ${health.first().batteryPercent} a ${health.last().batteryPercent} % $charger",
            "- Temperatura: de ${number(health.first().celsius)} a ${number(health.maxOf { it.celsius })} °C como máximo; " +
                "estado: ${Health.describe(health.maxOf { it.thermalStatus })}",
        )
    }

    private fun number(value: Double) = "%.1f".format(Locale.ROOT, value).replace('.', ',')

    private companion object {
        const val CAPTION_MINUTES = 10
        const val VOICE_MINUTES = 30
        const val MAX_GROWTH_SECONDS = 1.0
        const val MAX_VOICE_DELAY_SECONDS = 2.0
        const val MAX_RAM_MB = 1536
    }
}
