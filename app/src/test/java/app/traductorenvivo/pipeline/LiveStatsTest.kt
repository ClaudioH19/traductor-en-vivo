package app.traductorenvivo.pipeline

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatsTest {
    private fun session(minutes: Int, delayMs: (Int) -> Long) = LiveStats(startMs = 5_000).also { stats ->
        for (minute in 0 until minutes) stats.caption(5_000 + minute * 60_000L, delayMs(minute), ramMb = 700 + minute)
    }

    private fun assertContains(text: String, part: String) = assertTrue("Falta «$part» en:\n$text", part in text)

    @Test fun `sin subtitulos no hay informe`() = assertNull(LiveStats(0).report(60_000, "x"))

    @Test fun `diez minutos estables cumplen`() {
        val report = session(10) { 1_500 + it % 2 * 300L }.report(5_000 + 600_000, "Teléfono")!!
        assertContains(report, "Cumple el criterio del hito 3.")
        assertContains(report, "- Duración: 10,0 min, 10 frases")
        assertContains(report, "1,5 · 1,8 · 1,5")
        assertContains(report, "- RAM máxima: 709 MB")
    }

    @Test fun `avisa si es corta, si el retraso crece o si se salto audio`() {
        val stats = session(9) { 1_000L + it * 500 }
        stats.skipped(2.5)
        val report = stats.report(5_000 + 540_000, "Teléfono")!!
        assertContains(report, "Todavía no cumple: la prueba debe durar 10 minutos; el retraso creció de 1,5 a 4,5 s; se saltaron 2,5 s de audio.")
    }
}
