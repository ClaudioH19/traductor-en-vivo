package app.traductorenvivo.service

import app.traductorenvivo.audio.DuckComparison.Verdict
import app.traductorenvivo.audio.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Simula la prueba completa con un original constante y una voz de 4,3 s. */
class DuckTestTest {
    private fun run(
        gainWhileDucked: Float = 1f,
        activeWhileDucked: Boolean = true,
        amplitude: Float = 0.1f,
        focusGranted: Boolean = true,
        keepAudio: Boolean = true,
    ): Pair<DuckTest, List<Int>> {
        val starts = ArrayList<Int>()
        var block = 0
        var voiceUntil = -1
        val test = DuckTest(keepAudio) {
            starts += block
            if (focusGranted) voiceUntil = block + 43
        }
        while (true) {
            val ducking = block <= voiceUntil
            val active = !ducking || activeWhileDucked
            val value = if (!active) 0f else if (ducking) amplitude * gainWhileDucked else amplitude
            val samples = FloatArray(1_600) { value }
            block++
            if (test.onBlock(samples, 1_600, Level.of(samples, 1_600), ducking, active)) break
        }
        assertEquals(300, block)
        return test to starts
    }

    @Test fun `la voz suena a los 5, 15 y 25 segundos`() {
        assertEquals(listOf(50, 150, 250), run().second)
    }

    @Test fun `la captura no cambia`() {
        val result = run().first.result()
        assertEquals(Verdict.CAPTURE_UNAFFECTED, result.verdict)
        assertEquals(-20f, result.normalDb, 0.01f)
    }

    @Test fun `la captura llega atenuada`() {
        val result = run(gainWhileDucked = 0.2f).first.result()
        assertEquals(Verdict.CAPTURE_ATTENUATED, result.verdict)
        assertEquals(-13.98f, result.differenceDb, 0.01f)
    }

    @Test fun `diferencia intermedia no es concluyente`() {
        assertEquals(Verdict.INCONCLUSIVE, run(gainWhileDucked = 0.6f).first.result().verdict)
    }

    @Test fun `detecta que el original se pauso`() {
        assertEquals(Verdict.ORIGINAL_PAUSED, run(activeWhileDucked = false).first.result().verdict)
    }

    @Test fun `sin audio no saca conclusiones`() {
        assertEquals(Verdict.NO_SIGNAL, run(amplitude = 0f).first.result().verdict)
    }

    @Test fun `sin foco no saca conclusiones`() {
        assertEquals(Verdict.NO_VOICE, run(focusGranted = false).first.result().verdict)
    }

    @Test fun `el WAV dura 30 s y solo existe si se pide`() {
        assertEquals(30 * 16_000, run().first.wav()!!.samples.size)
        assertNull(run(keepAudio = false).first.wav())
    }
}
