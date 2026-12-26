package app.traductorenvivo.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownsamplerTest {
    private fun stereoTone(hz: Double, frames: Int, right: Double = 1.0) = ShortArray(frames * 2) { i ->
        val value = 0.5 * 32767 * sin(2 * PI * hz * (i / 2) / Downsampler.INPUT_RATE)
        (if (i % 2 == 0) value else value * right).toInt().toShort()
    }

    private fun convert(input: ShortArray, blockShorts: Int = input.size): FloatArray {
        val downsampler = Downsampler()
        val block = FloatArray(blockShorts / 6 + 1)
        val result = ArrayList<Float>()
        for (start in input.indices step blockShorts) {
            val part = input.copyOfRange(start, minOf(input.size, start + blockShorts))
            val count = downsampler.process(part, part.size, block)
            for (i in 0 until count) result += block[i]
        }
        return result.toFloatArray()
    }

    private fun levelDb(input: ShortArray): Float {
        val output = convert(input)
        val settled = output.copyOfRange(200, output.size)
        return Level.of(settled, settled.size).dbfs
    }

    @Test fun `un segundo de entrada da un segundo de salida`() {
        assertEquals(16_000, convert(stereoTone(440.0, 48_000)).size)
    }

    @Test fun `conserva la banda de la voz`() {
        // Seno de amplitud 0,5: -9,03 dBFS.
        for (hz in listOf(100.0, 1_000.0, 3_400.0, 6_000.0)) {
            assertEquals("$hz Hz", -9.03f, levelDb(stereoTone(hz, 48_000)), 0.2f)
        }
    }

    @Test fun `elimina lo que se plegaria como ruido`() {
        for (hz in listOf(9_000.0, 12_000.0, 15_000.0, 20_000.0)) {
            assertTrue("$hz Hz", levelDb(stereoTone(hz, 48_000)) < -65f)
        }
    }

    @Test fun `mezcla los dos canales`() {
        assertEquals(-9.03f - 6.02f, levelDb(stereoTone(1_000.0, 48_000, right = 0.0)), 0.2f)
    }

    @Test fun `el tamano de bloque no cambia el resultado`() {
        val input = stereoTone(1_000.0, 9_600)
        assertArrayEquals(convert(input), convert(input, blockShorts = 2 * 700), 0f)
    }

    @Test fun `no satura con la senal maxima`() {
        val output = convert(ShortArray(9_600) { Short.MIN_VALUE })
        assertTrue(output.all { abs(it) < 1.1f })
        assertEquals(-1f, output.last(), 0.001f)
    }
}
