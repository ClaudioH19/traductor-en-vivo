package app.traductorenvivo

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import app.traductorenvivo.bench.Benchmark
import app.traductorenvivo.models.ModelStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Descarga los modelos reales y hace una medición corta. Los tiempos del emulador no valen como resultado. */
class ModelsOnDeviceTest {
    @Test fun traduceYHablaConLosModelosReales() {
        assumeTrue("Basta con una versión de Android: son casi 400 MB", Phone.wantsModels)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ModelStore.of(context)
        val result = runBlocking {
            store.download {}
            Benchmark(context, store, maxPhrases = 5).run { Log.i(TAG, it) }
        }
        Log.i(TAG, result.toMarkdown())
        val spanish = result.translations.joinToString(" ")
        Log.i(TAG, spanish)
        assertTrue(spanish, spanish.contains("estudiantes"))
        assertTrue("Pocket TTS no generó voz", result.synthesizerTogether.audioSeconds > 1)
        assertTrue("RAM: ${result.ramTogetherMb} MB", result.ramTogetherMb < 1_536)
    }

    private companion object {
        const val TAG = "Medicion"
    }
}
