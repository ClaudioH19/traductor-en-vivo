package app.traductorenvivo.audio

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTest {
    private val samples = shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE)
    private fun bytes() = ByteArrayOutputStream().also { Wav(16_000, samples).writeTo(it) }.toByteArray()

    @Test fun `lo que se escribe se vuelve a leer igual`() {
        val parsed = Wav.parse(bytes())
        assertEquals(16_000, parsed.sampleRate)
        assertArrayEquals(samples, parsed.samples)
    }

    @Test fun `la cabecera sigue el formato estandar`() {
        val expected = "52494646 2e000000 57415645 666d7420 10000000 0100 0100 " +
            "803e0000 007d0000 0200 1000 64617461 0a000000"
        val header = bytes().take(44).joinToString("") { "%02x".format(it) }
        assertEquals(expected.replace(" ", ""), header)
    }

    @Test fun `rechaza lo que no es WAV`() {
        assertThrows(IllegalArgumentException::class.java) { Wav.parse(ByteArray(100)) }
    }

    @Test fun `la voz de prueba cabe en un tramo de 5 s`() {
        val clip = Wav.parse(File("src/main/res/raw/voz_prueba.wav").readBytes())
        val seconds = clip.samples.size.toDouble() / clip.sampleRate
        assertTrue("dura $seconds s", seconds in 3.0..4.7)
    }
}
