package app.traductorenvivo.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceWatchTest {
    private val watch = SilenceWatch(limitSamples = 5_000)
    private val silence = Level(0.0, 0f)
    private val sound = Level(0.01, 0.2f)

    @Test fun `avisa si algo suena y solo llega silencio`() {
        repeat(4) { assertFalse(watch.isBlocked(silence, 1_000, playerActive = true)) }
        assertTrue(watch.isBlocked(silence, 1_000, playerActive = true))
        assertFalse(watch.isBlocked(sound, 1_000, playerActive = true))
    }

    @Test fun `no avisa si no hay nada sonando`() {
        repeat(20) { assertFalse(watch.isBlocked(silence, 1_000, playerActive = false)) }
    }
}
