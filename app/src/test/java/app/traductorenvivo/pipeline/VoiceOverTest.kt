package app.traductorenvivo.pipeline

import app.traductorenvivo.audio.VoiceSink
import app.traductorenvivo.engine.SpeechSynthesizer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOverTest {
    private val spoken = CopyOnWriteArrayList<Pair<Long, Float>>()
    private val skipped = AtomicInteger()
    private val failures = CopyOnWriteArrayList<Throwable>()
    private val closed = AtomicInteger()

    private val listener = object : VoiceOver.Listener {
        override fun onVoiceReady() = Unit
        override fun onSpoken(delayMs: Long, speed: Float, queued: Boolean) { spoken += delayMs to speed }
        override fun onVoiceSkipped() { skipped.incrementAndGet() }
        override fun onVoiceFailure(error: Throwable) { failures += error }
    }

    /** Un bloque por letra; el valor de las muestras identifica la letra. */
    private inner class LetterSynthesizer : SpeechSynthesizer {
        override val sampleRate = 100
        override fun synthesize(text: String): Flow<FloatArray> = flow {
            for (letter in text) emit(FloatArray(10) { letter.code.toFloat() })
        }
        override fun close() { closed.incrementAndGet() }
    }

    private inner class RecordingSink(private val writeMs: Long = 0) : VoiceSink {
        val heard = StringBuffer()
        val speeds = CopyOnWriteArrayList<Float>()
        val finishes = AtomicInteger()
        @Volatile var accepts = true
        override val pendingMs = 0L
        override fun write(samples: FloatArray, sampleRate: Int, speed: Float): Boolean {
            Thread.sleep(writeMs)
            if (accepts) {
                heard.append(if (samples[0] == 0f) '|' else samples[0].toInt().toChar())
                speeds += speed
            }
            return accepts
        }
        override fun finish() { finishes.incrementAndGet() }
    }

    private var voice: VoiceOver? = null

    private fun start(sink: VoiceSink, nowMs: Long = 0) =
        VoiceOver({ LetterSynthesizer() }, sink, listener) { nowMs }.also { voice = it; it.start() }

    @After fun close() { voice?.close() }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue("spoken=$spoken skipped=$skipped failures=$failures closed=$closed", condition())
    }

    @Test fun `dice las frases en orden y devuelve el volumen al terminar`() {
        val sink = RecordingSink()
        val voice = start(sink, nowMs = 5_000)
        voice.say("hola", 4_000)
        voice.say("ya", 3_500)
        waitUntil { sink.heard.toString() == "hola|ya|" }
        assertEquals(listOf(1_000L, 1_500L), spoken.map { it.first })
        assertEquals(0, sink.finishes.get())
        waitUntil { sink.finishes.get() == 1 }
        assertEquals(1f, sink.speeds.last(), 0f) // lo que ya sonó no cuenta como espera
        voice.close()
        waitUntil { closed.get() == 1 && sink.finishes.get() == 2 }
        assertEquals(0, skipped.get())
    }

    @Test fun `si se atrasa acelera de a poco hasta el tope`() {
        assertEquals(1f, VoiceOver.speedFor(delayMs = 1_500, waitingMs = 0), 0f)
        assertEquals(1.125f, VoiceOver.speedFor(delayMs = 2_750, waitingMs = 0), 1e-4f)
        assertEquals(1.125f, VoiceOver.speedFor(delayMs = 0, waitingMs = 1_500), 1e-4f)
        assertEquals(VoiceOver.MAX_SPEED, VoiceOver.speedFor(delayMs = 60_000, waitingMs = 60_000), 0f)
        val sink = RecordingSink()
        start(sink, nowMs = 10_000).say("abcdefg", 0)
        waitUntil { sink.speeds.size == 8 }
        val steps = sink.speeds.zipWithNext { a, b -> b - a }
        assertTrue("${sink.speeds}", steps.all { it in -1e-4f..0.0501f } && sink.speeds.last() == VoiceOver.MAX_SPEED)
    }

    @Test fun `si no alcanza descarta las mas antiguas que esperan`() {
        val sink = RecordingSink(writeMs = 5)
        val voice = start(sink)
        // Cada frase se estima en 2,5 s y solo esperan 6 s de texto.
        for (letter in 'a'..'j') voice.say("$letter".repeat(40), 0)
        waitUntil { sink.heard.endsWith("j|") }
        val said = sink.heard.toString().toSet() - '|'
        assertTrue("$said", said.containsAll(setOf('i', 'j')) && said.size + skipped.get() == 10 && skipped.get() >= 5)
    }

    @Test fun `si no se puede hablar omite esa frase y sigue con la proxima`() {
        val sink = RecordingSink().apply { accepts = false }
        val voice = start(sink)
        voice.say("abc", 0)
        waitUntil { skipped.get() == 1 }
        Thread.sleep(50)
        sink.accepts = true
        voice.say("de", 0)
        waitUntil { sink.heard.toString() == "de|" }
        assertEquals(1, skipped.get())
    }

    @Test fun `en silencio no dice nada`() {
        val sink = RecordingSink()
        val voice = start(sink)
        voice.muted = true
        voice.say("abc", 0)
        Thread.sleep(50)
        voice.muted = false
        voice.say("de", 0)
        waitUntil { sink.heard.toString() == "de|" }
    }

    @Test fun `una falla se informa y no deja el volumen abajo`() {
        val sink = RecordingSink()
        val failing = object : SpeechSynthesizer {
            override val sampleRate = 100
            override fun synthesize(text: String): Flow<FloatArray> = flow {
                emit(FloatArray(10) { 'a'.code.toFloat() })
                waitUntil { sink.heard.isNotEmpty() }
                error("se rompió hablando")
            }
            override fun close() { closed.incrementAndGet() }
        }
        val voice = VoiceOver({ failing }, sink, listener) { 0 }.also { this.voice = it }
        voice.start()
        voice.say("abc", 0)
        waitUntil { failures.size == 1 && sink.finishes.get() == 1 && closed.get() == 1 }
    }
}
