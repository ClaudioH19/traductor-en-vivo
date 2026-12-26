package app.traductorenvivo.pipeline

import app.traductorenvivo.engine.SpeechTranslator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTranslatorTest {
    private val closed = AtomicInteger()
    private val captions = CopyOnWriteArrayList<Pair<String, Long>>()
    private val skipped = CopyOnWriteArrayList<Double>()
    private val failures = CopyOnWriteArrayList<Throwable>()

    private val listener = object : LiveTranslator.Listener {
        override fun onReady() = Unit
        override fun onCaption(text: String, delayMs: Long) { captions += text to delayMs }
        override fun onSkipped(seconds: Double) { skipped += seconds }
        override fun onFailure(error: Throwable) { failures += error }
    }

    /** Cada bloque es una frase, con medio segundo de silencio detrás. */
    private inner class BlockSplitter : SpeechSplitter {
        override fun accept(samples: FloatArray, count: Int, onPhrase: (Phrase) -> Unit) =
            onPhrase(Phrase(samples.copyOf(count), trailingSamples = 8_000))
        override fun flush(onPhrase: (Phrase) -> Unit) = Unit
        override fun close() { closed.incrementAndGet() }
    }

    private inner class FakeTranslator(val work: suspend (FloatArray) -> String) : SpeechTranslator {
        override suspend fun translate(samples: FloatArray) = work(samples)
        override fun close() { closed.incrementAndGet() }
    }

    private fun live(clock: () -> Long = { 0L }, work: suspend (FloatArray) -> String) =
        LiveTranslator(::BlockSplitter, { FakeTranslator(work) }, listener, clock).apply { start() }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue("captions=$captions skipped=$skipped failures=$failures closed=$closed", condition())
    }

    @Test fun `traduce en orden, omite lo vacio y mide desde el fin de la frase`() {
        var now = 10_000L
        val live = live({ now }) { if (it[0] == 2f) "" else "frase ${it[0].toInt()}" }
        val reused = FloatArray(1_600)
        for (i in 1..3) live.accept(reused.also { it.fill(i.toFloat()) }, 1_600)
        waitUntil { captions.size == 2 }
        assertEquals(listOf("frase 1", "frase 3"), captions.map { it.first })
        assertEquals(500L, captions.first().second)
        live.close()
        waitUntil { closed.get() == 2 }
        assertEquals(0, failures.size)
    }

    @Test fun `si la traduccion es lenta se salta lo mas antiguo`() {
        val live = live { delay(50); "${it[0].toInt()}" }
        // 40 frases de 1 s de golpe: solo caben 15 en espera.
        for (i in 1..40) live.accept(FloatArray(16_000) { i.toFloat() }, 16_000)
        waitUntil { captions.lastOrNull()?.first == "40" }
        val shown = captions.map { it.first.toInt() }
        assertEquals(shown.sorted(), shown)
        assertEquals(40, shown.size + skipped.sum().toInt())
        assertTrue("$shown", shown.takeLast(15) == (26..40).toList() && shown.size in 15..17)
        live.close()
    }

    @Test fun `una falla detiene todo y libera los modelos`() {
        val live = live { error("se rompió") }
        live.accept(FloatArray(1_600), 1_600)
        waitUntil { failures.size == 1 && closed.get() == 2 }
        live.accept(FloatArray(1_600), 1_600)
        assertEquals("se rompió", failures.single().message)
        live.close()
    }

    @Test fun `la cola conserva la ultima aunque pase del limite`() = runBlocking {
        val queue = PhraseQueue<Int>(maxSamples = 10) { it }
        assertEquals(0, queue.put(4))
        assertEquals(0, queue.put(6))
        assertEquals(4, queue.put(1))
        assertEquals(6, queue.take())
        assertEquals(1, queue.put(50))
        assertEquals(50, queue.take())
    }
}
