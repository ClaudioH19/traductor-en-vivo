package app.traductorenvivo.service

import android.os.Build
import app.traductorenvivo.audio.DuckComparison.Result
import app.traductorenvivo.audio.DuckComparison.Verdict
import java.util.Locale
import kotlin.math.roundToInt

/** Convierte la medición en un texto que se entiende sin conocer el código. */
object Report {
    fun summary(result: Result): String = when (result.verdict) {
        Verdict.NO_VOICE -> "La voz de prueba no llegó a sonar. Repite la prueba."
        Verdict.NO_SIGNAL -> "Casi no llegó audio. Repite la prueba con un video sonando."
        Verdict.ORIGINAL_PAUSED -> "El original se pausó mientras sonaba la voz."
        Verdict.CAPTURE_UNAFFECTED -> "El original no se pausó y la captura no se atenuó."
        Verdict.CAPTURE_ATTENUATED -> "El original no se pausó, pero la captura llegó atenuada."
        Verdict.INCONCLUSIVE ->
            "El original no se pausó, pero la diferencia de nivel no es concluyente. " +
                "Repite con un video de sonido constante."
    }

    fun full(result: Result): String = buildString {
        appendLine(summary(result))
        appendLine()
        appendLine("Nivel sin voz: %.1f dBFS".format(Locale.ROOT, result.normalDb))
        appendLine("Nivel con voz: %.1f dBFS".format(Locale.ROOT, result.duckedDb))
        appendLine("Diferencia: %+.1f dB".format(Locale.ROOT, result.differenceDb))
        appendLine("Original activo durante la voz: ${(result.activeWhileDucked * 100).roundToInt()} %")
        appendLine()
        append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
    }
}
