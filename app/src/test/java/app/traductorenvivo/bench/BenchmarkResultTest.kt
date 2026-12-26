package app.traductorenvivo.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkResultTest {
    private fun stage(rtf: Double, latencies: List<Double> = listOf(0.5, 1.5)) =
        StageResult("Etapa", 2.0, audioSeconds = 100.0, computeSeconds = 100 * rtf, latencies = latencies)

    private fun result(translator: StageResult = stage(0.4), synthesizer: StageResult = stage(0.5), ramMb: Int = 1200) =
        BenchmarkResult(
            "Teléfono", 2, stage(0.1), stage(0.1), translator, synthesizer, 100, 600, 700, ramMb, "normal", emptyList(),
        )

    @Test fun `cumple el criterio`() {
        val result = result()
        assertEquals(emptyList<String>(), result.problems)
        assertEquals(2.25, result.expectedDelaySeconds, 1e-9)
        assertTrue(result.toMarkdown().contains("| Etapa | 2,00 s | 0,40 | 1,00 s | 1,50 s | 1200 MB |"))
    }

    @Test fun `senala cada incumplimiento`() {
        assertEquals(1, result(translator = stage(0.8)).problems.size)
        assertEquals(1, result(synthesizer = stage(0.9)).problems.size)
        assertEquals(1, result(ramMb = 1536).problems.size)
    }

    @Test fun `sin datos no cumple`() {
        val empty = StageResult("Vacía", 1.0, 0.0, 0.0, emptyList())
        assertEquals(2, result(translator = empty, synthesizer = empty).problems.size)
    }

    @Test fun `lee la memoria del proceso`() {
        assertEquals(1141, MemoryWatch.parseRssMb("Name:\tx\nVmHWM:\t 9999999 kB\nVmRSS:\t 1168384 kB\nThreads:\t4\n"))
    }
}
