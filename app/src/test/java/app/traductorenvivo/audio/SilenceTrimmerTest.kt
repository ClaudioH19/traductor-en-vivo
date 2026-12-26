package app.traductorenvivo.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceTrimmerTest {
    private val rate = 1_000
    private fun voice(ms: Int) = FloatArray(ms) { if (it % 2 == 0) 0.2f else -0.2f }
    private fun silence(ms: Int) = FloatArray(ms) { 0.001f }

    @Test fun `acorta las pausas largas y respeta las breves`() {
        val trimmed = SilenceTrimmer(rate).trim(voice(100) + silence(200) + voice(100) + silence(900) + voice(100))
        assertArrayEquals(voice(100) + silence(200) + voice(100) + silence(250) + voice(100), trimmed, 0f)
    }

    @Test fun `una pausa repartida en varios bloques cuenta como una sola`() {
        val trimmer = SilenceTrimmer(rate)
        val sizes = listOf(voice(100), silence(200), silence(200), silence(200), voice(100)).map { trimmer.trim(it).size }
        assertEquals(listOf(100, 200, 50, 0, 100), sizes)
    }

    @Test fun `al empezar casi no deja silencio`() {
        assertEquals(150, SilenceTrimmer(rate).trim(silence(400) + voice(100)).size)
    }
}
