package app.traductorenvivo.pipeline

import app.traductorenvivo.service.Health
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatsTest {
    private fun session(minutes: Int, voice: Boolean = false, delayMs: (Int) -> Long) =
        LiveStats(startMs = 5_000, withVoice = voice).also { stats ->
            for (minute in 0 until minutes) stats.caption(at(minute), delayMs(minute), ramMb = 700 + minute)
        }

    private fun at(minute: Int) = 5_000 + minute * 60_000L

    private fun assertContains(text: String, part: String) = assertTrue("Falta «$part» en:\n$text", part in text)

    @Test fun `sin subtitulos no hay informe`() = assertNull(LiveStats(0, false).report(60_000, "x"))

    @Test fun `diez minutos estables cumplen el hito 3`() {
        val report = session(10) { 1_500 + it % 2 * 300L }.report(at(10), "Teléfono")!!
        assertContains(report, "Cumple el criterio del hito 3.")
        assertContains(report, "- Duración: 10,0 min, 10 frases")
        assertContains(report, "1,5 · 1,8 · 1,5")
        assertContains(report, "- RAM máxima: 709 MB")
        assertFalse("Voz" in report || "Batería" in report)
    }

    @Test fun `avisa si es corta, si el retraso crece o si se salto audio`() {
        val stats = session(9) { 1_000L + it * 500 }
        stats.skipped(2.5)
        assertContains(
            stats.report(at(9), "Teléfono")!!,
            "Todavía no cumple: la prueba debe durar 10 minutos; el retraso de los subtítulos creció de 1,5 a 4,5 s; " +
                "se saltaron 2,5 s de audio.",
        )
    }

    @Test fun `con voz exige 30 minutos y 2 segundos`() {
        val stats = session(30, voice = true) { 900 }
        for (minute in 0 until 30) stats.spoken(at(minute), 1_500L + minute % 2 * 600, speed = 1.1f, queued = minute % 2 == 1)
        stats.health(Health(80, charging = false, celsius = 30.0, thermalStatus = 0))
        stats.health(Health(72, charging = false, celsius = 38.5, thermalStatus = 1))
        val good = stats.report(at(30), "Teléfono")!!
        assertContains(good, "Cumple el criterio del hito 4.")
        assertContains(good, "- Voz: empieza en 1,8 s de promedio; el peor, 2,1 s; 50 % en 2 s o menos")
        assertContains(good, "- Frases que no esperaron a la anterior: 15, en 1,5 s")
        assertContains(good, "- Frases sin voz: 0; velocidad máxima: 1,10×")
        assertContains(good, "- Batería: de 80 a 72 % sin cargador")
        assertContains(good, "- Temperatura: de 30,0 a 38,5 °C como máximo; estado: algo tibio")

        stats.voiceSkipped()
        for (minute in 0 until 30) stats.spoken(at(minute), 5_000, speed = 1.25f, queued = true)
        val bad = stats.report(at(30), "Teléfono")!!
        assertContains(bad, "la voz tarda 3,4 s en empezar y la meta es 2 s; el retraso de la voz creció de 1,8 a 5,0 s; frases sin voz: 1")
        assertContains(session(30, voice = true) { 900 }.report(at(30), "x")!!, "la voz no llegó a sonar")
    }
}
