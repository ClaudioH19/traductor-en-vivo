package app.traductorenvivo.pipeline

import app.traductorenvivo.audio.SilenceTrimmer
import app.traductorenvivo.audio.VoiceSink
import app.traductorenvivo.engine.SpeechSynthesizer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

/**
 * Subtítulos → voz en off. Genera y reproduce por separado, para que una frase se prepare mientras
 * suena la anterior.
 *
 * Control de retraso: si la voz se atrasa, sube la velocidad de a poco hasta 1,25×. Si no alcanza,
 * descarta las frases más antiguas que esperan.
 */
class VoiceOver(
    private val openSynthesizer: suspend () -> SpeechSynthesizer,
    private val sink: VoiceSink,
    private val listener: Listener,
    private val clockMs: () -> Long,
) : AutoCloseable {

    /** Las llamadas llegan desde hilos de trabajo. */
    interface Listener {
        fun onVoiceReady()

        /**
         * Empezó a sonar una frase. [delayMs] va desde que terminó la original. [queued] indica si tuvo
         * que esperar a que terminara la voz anterior.
         */
        fun onSpoken(delayMs: Long, speed: Float, queued: Boolean)

        /** Una frase no se dijo, o quedó cortada. */
        fun onVoiceSkipped()

        /** La voz se detuvo y no va a seguir. */
        fun onVoiceFailure(error: Throwable)
    }

    private class Line(val text: String, val endedAtMs: Long) {
        val estimatedMs = text.length * MS_PER_CHARACTER
    }
    private class Chunk(val line: Line, val samples: FloatArray, val sampleRate: Int, val first: Boolean)

    private val scope = CoroutineScope(
        Job() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> listener.onVoiceFailure(error) },
    )
    private val lines = PhraseQueue<Line>(MAX_WAITING_MS) { it.estimatedMs }
    private val audio = Channel<Chunk>(MAX_CHUNKS)

    /** Voz pendiente de sonar, sin contar la frase en curso. */
    private val waitingMs = AtomicInteger()

    /** Calla y descarta lo pendiente mientras sea verdadero. */
    @Volatile
    var muted = false

    fun start() {
        scope.launch { synthesize() }
        scope.launch(Dispatchers.IO) { play() } // escribir audio bloquea el hilo
    }

    /** Nunca espera. */
    fun say(text: String, endedAtMs: Long) {
        if (muted) return
        val line = Line(text, endedAtMs)
        waitingMs.addAndGet(line.estimatedMs)
        val dropped = lines.put(line)
        waitingMs.addAndGet(-dropped)
        if (dropped > 0) listener.onVoiceSkipped()
    }

    private suspend fun synthesize() = openSynthesizer().use { synthesizer ->
        listener.onVoiceReady()
        while (true) {
            val line = lines.take()
            val trimmer = SilenceTrimmer(synthesizer.sampleRate)
            var first = true
            suspend fun send(samples: FloatArray) {
                val trimmed = trimmer.trim(samples)
                if (trimmed.isEmpty()) return
                audio.send(Chunk(line, trimmed, synthesizer.sampleRate, first))
                first = false
            }
            synthesizer.synthesize(line.text).collect(::send)
            if (first) {
                waitingMs.addAndGet(-line.estimatedMs) // no produjo audio
            } else {
                // Completa la pausa entre frases. También empuja el final fuera del búfer de Android.
                send(FloatArray(synthesizer.sampleRate * SilenceTrimmer.MAX_MS / 1_000))
            }
        }
    }

    private suspend fun play() {
        var speed = 1f
        var lineDelayMs = 0L
        var rejected: Line? = null
        try {
            while (true) {
                val chunk = audio.tryReceive().getOrNull() ?: receiveSoon() ?: run {
                    sink.finish()
                    speed = 1f
                    audio.receive()
                }
                if (chunk.first) waitingMs.addAndGet(-chunk.line.estimatedMs)
                if (muted) {
                    sink.finish()
                    rejected = chunk.line
                }
                if (chunk.line === rejected) continue
                val pendingMs = sink.pendingMs
                if (chunk.first) lineDelayMs = clockMs() + pendingMs - chunk.line.endedAtMs
                speed += (speedFor(lineDelayMs, waitingMs.get()) - speed).coerceIn(-SPEED_STEP, SPEED_STEP)
                if (sink.write(chunk.samples, chunk.sampleRate, speed)) {
                    if (chunk.first) listener.onSpoken(lineDelayMs, speed, queued = pendingMs > 0)
                } else {
                    rejected = chunk.line
                    listener.onVoiceSkipped()
                }
            }
        } finally {
            sink.finish()
        }
    }

    /** Null si terminó de sonar todo y no llegó nada nuevo: es hora de devolver el volumen al original. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun receiveSoon(): Chunk? = select {
        audio.onReceive { it }
        onTimeout(sink.pendingMs + HOLD_MS) { null }
    }

    override fun close() = scope.cancel()

    companion object {
        const val MAX_SPEED = 1.25f
        private const val SPEED_STEP = 0.05f
        private const val RELAXED_DELAY_MS = 1_500f
        private const val URGENT_DELAY_MS = 4_000f

        /** Con esta voz en espera se habla a la velocidad máxima. */
        private const val URGENT_WAITING_MS = 3_000f

        /** Medido con Pocket TTS. */
        private const val MS_PER_CHARACTER = 63
        private const val MAX_WAITING_MS = 6_000

        /** Cerca de 5 s de voz ya generada. */
        private const val MAX_CHUNKS = 16

        /** Evita que el original suba y baje entre frases seguidas. */
        private const val HOLD_MS = 600L

        /** Acelera por lo que ya se atrasó la frase o por lo que espera detrás de ella. */
        internal fun speedFor(delayMs: Long, waitingMs: Int): Float {
            val urgency = maxOf(
                (delayMs - RELAXED_DELAY_MS) / (URGENT_DELAY_MS - RELAXED_DELAY_MS),
                waitingMs / URGENT_WAITING_MS,
            )
            return 1f + (MAX_SPEED - 1f) * urgency.coerceIn(0f, 1f)
        }
    }
}
