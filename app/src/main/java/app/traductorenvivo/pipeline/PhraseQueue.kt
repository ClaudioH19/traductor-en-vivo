package app.traductorenvivo.pipeline

import kotlinx.coroutines.channels.Channel

/** Frases en espera de traducción. Si se acumula demasiado audio, descarta las más antiguas. */
class PhraseQueue<T>(private val maxSamples: Int, private val sizeOf: (T) -> Int) {
    private val waiting = ArrayDeque<T>()
    private val added = Channel<Unit>(Channel.CONFLATED)
    private var samples = 0

    /** Nunca espera. Devuelve cuántas muestras tuvo que descartar. */
    fun put(phrase: T): Int {
        var dropped = 0
        synchronized(waiting) {
            waiting.addLast(phrase)
            samples += sizeOf(phrase)
            // La recién llegada se queda siempre, aunque ella sola pase del límite.
            while (samples > maxSamples && waiting.size > 1) {
                val size = sizeOf(waiting.removeFirst())
                samples -= size
                dropped += size
            }
        }
        added.trySend(Unit)
        return dropped
    }

    /** Pensado para un solo consumidor. */
    suspend fun take(): T {
        while (true) {
            synchronized(waiting) { waiting.removeFirstOrNull()?.also { samples -= sizeOf(it) } }?.let { return it }
            added.receive()
        }
    }
}
