package app.traductorenvivo.bench

import java.util.Locale

/** Mediciones de una etapa. [latencies] es lo que espera el usuario por cada frase, en segundos. */
data class StageResult(
    val name: String,
    val loadSeconds: Double,
    val audioSeconds: Double,
    val computeSeconds: Double,
    val latencies: List<Double>,
) {
    /** Tiempo de cómputo ÷ duración del audio. Menor que 1 es más rápido que el tiempo real. */
    val realTimeFactor get() = if (audioSeconds > 0) computeSeconds / audioSeconds else Double.NaN
    val meanLatency get() = if (latencies.isEmpty()) Double.NaN else latencies.average()
    val worstLatency get() = latencies.maxOrNull() ?: Double.NaN
}

data class BenchmarkResult(
    val device: String,
    val threads: Int,
    val translatorAlone: StageResult,
    val synthesizerAlone: StageResult,
    val translatorTogether: StageResult,
    val synthesizerTogether: StageResult,
    val ramIdleMb: Int,
    val ramTranslatorMb: Int,
    val ramSynthesizerMb: Int,
    val ramTogetherMb: Int,
    val thermalStatus: String,
    val translations: List<String>,
) {
    /** Criterio del hito 2: con ambos a la vez, RTF menor que 0,8 y RAM bajo 1,5 GB. */
    val problems: List<String> = buildList {
        // Escrito así para que un RTF sin datos (NaN) también cuente como problema.
        if (!(translatorTogether.realTimeFactor < MAX_RTF)) add("Canary es lento: probar el plan B")
        if (!(synthesizerTogether.realTimeFactor < MAX_RTF)) add("Pocket TTS es lento: probar otra voz")
        if (ramTogetherMb >= MAX_RAM_MB) add("La RAM pasa de $MAX_RAM_MB MB")
    }

    /** Desde que la persona termina la frase hasta que empieza la voz, con ambos modelos a la vez. */
    val expectedDelaySeconds
        get() = PAUSE_SECONDS + translatorTogether.meanLatency + synthesizerTogether.meanLatency

    fun toMarkdown(): String = buildString {
        appendLine("### $device")
        appendLine()
        appendLine(if (problems.isEmpty()) "**Cumple el criterio del hito 2.**" else "**No cumple:** ${problems.joinToString("; ")}.")
        appendLine()
        appendLine("| Prueba | Carga | RTF | Espera media | Peor espera | RAM máxima |")
        appendLine("|---|---|---|---|---|---|")
        row(translatorAlone, "$ramTranslatorMb MB")
        row(synthesizerAlone, "$ramSynthesizerMb MB")
        row(translatorTogether, "$ramTogetherMb MB")
        row(synthesizerTogether, "(la misma)")
        appendLine()
        appendLine("- Retraso esperado de la voz: ${number(expectedDelaySeconds)} s tras cada frase (meta: 2 s)")
        appendLine("- Hilos por modelo: $threads. RAM de la app sin modelos: $ramIdleMb MB")
        append("- Temperatura al terminar: $thermalStatus")
    }

    private fun StringBuilder.row(stage: StageResult, ram: String) {
        appendLine(
            "| ${stage.name} | ${number(stage.loadSeconds)} s | ${number(stage.realTimeFactor)} | " +
                "${number(stage.meanLatency)} s | ${number(stage.worstLatency)} s | $ram |",
        )
    }

    private fun number(value: Double) = "%.2f".format(Locale.ROOT, value).replace('.', ',')

    companion object {
        const val MAX_RTF = 0.8
        const val MAX_RAM_MB = 1536

        /** Silencio que espera el VAD antes de dar por cerrada una frase. */
        private const val PAUSE_SECONDS = 0.35
    }
}
