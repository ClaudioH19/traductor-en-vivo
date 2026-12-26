package app.traductorenvivo.bench

import java.io.File
import kotlin.concurrent.thread

/** Registra la RAM máxima del proceso (RSS) mientras está abierto. */
class MemoryWatch : AutoCloseable {
    @Volatile
    private var running = true

    @Volatile
    var peakMb = currentMb()
        private set

    private val sampler = thread(name = "memoria") {
        while (running) {
            peakMb = maxOf(peakMb, currentMb())
            Thread.sleep(50)
        }
    }

    override fun close() {
        running = false
        sampler.join()
    }

    companion object {
        fun currentMb(): Int = parseRssMb(File("/proc/self/status").readText())

        internal fun parseRssMb(status: String): Int {
            val line = status.lineSequence().first { it.startsWith("VmRSS:") }
            return line.filter(Char::isDigit).toInt() / 1024
        }
    }
}
