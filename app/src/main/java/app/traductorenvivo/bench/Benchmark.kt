package app.traductorenvivo.bench

import android.content.Context
import android.os.Build
import android.os.PowerManager
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.engine.CanaryTranslator
import app.traductorenvivo.engine.PocketSynthesizer
import app.traductorenvivo.engine.SpeechSynthesizer
import app.traductorenvivo.engine.SpeechTranslator
import app.traductorenvivo.models.ModelCatalog
import app.traductorenvivo.models.ModelStore
import app.traductorenvivo.pipeline.PhraseSplitter
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mide Canary y Pocket TTS por separado y después a la vez, sobre un discurso de 5 minutos.
 * [maxPhrases] permite una versión corta para las pruebas automáticas.
 */
class Benchmark(
    private val context: Context,
    private val store: ModelStore,
    private val maxPhrases: Int = Int.MAX_VALUE,
) {
    suspend fun run(onStep: (String) -> Unit): BenchmarkResult = withContext(Dispatchers.Default) {
        onStep("1 de 4: cortando el discurso en frases")
        val phrases = splitSpeech()
        val ramIdle = MemoryWatch.currentMb()

        onStep("2 de 4: traduciendo con Canary")
        val translations = ArrayList<String>()
        val (translatorAlone, ramTranslator) = watchingMemory {
            val load = Stopwatch()
            loadTranslator().use { translator ->
                val meter = Meter("Canary solo", load.seconds())
                for (phrase in phrases) translations += meter.translate(translator, phrase)
                meter.result()
            }
        }
        val texts = translations.filter { it.isNotBlank() }
        check(texts.isNotEmpty()) { "Canary no tradujo ninguna frase" }

        onStep("3 de 4: hablando con Pocket TTS")
        val (synthesizerAlone, ramSynthesizer) = watchingMemory {
            val load = Stopwatch()
            loadSynthesizer().use { synthesizer ->
                val meter = Meter("Pocket TTS solo", load.seconds())
                for (text in texts.take(PHRASES_ALONE)) meter.speak(synthesizer, text)
                meter.result()
            }
        }

        onStep("4 de 4: los dos modelos a la vez")
        val (together, ramTogether) = watchingMemory { measureTogether(phrases, texts) }

        BenchmarkResult(
            device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${LocalDate.now()})",
            threads = THREADS,
            translatorAlone = translatorAlone,
            synthesizerAlone = synthesizerAlone,
            translatorTogether = together.first,
            synthesizerTogether = together.second,
            ramIdleMb = ramIdle,
            ramTranslatorMb = ramTranslator,
            ramSynthesizerMb = ramSynthesizer,
            ramTogetherMb = ramTogether,
            thermalStatus = thermalStatus(),
            translations = translations,
        )
    }

    /** Ambos trabajan sin pausa: es peor que el uso real, donde las frases llegan de a una. */
    private suspend fun measureTogether(phrases: List<FloatArray>, texts: List<String>): Pair<StageResult, StageResult> {
        val translatorLoad = Stopwatch()
        return loadTranslator().use { translator ->
            val translatorMeter = Meter("Canary, ambos a la vez", translatorLoad.seconds())
            val synthesizerLoad = Stopwatch()
            loadSynthesizer().use { synthesizer ->
                val synthesizerMeter = Meter("Pocket TTS, ambos a la vez", synthesizerLoad.seconds())
                coroutineScope {
                    val translating = launch { for (phrase in phrases) translatorMeter.translate(translator, phrase) }
                    var next = 0
                    while (translating.isActive) synthesizerMeter.speak(synthesizer, texts[next++ % texts.size])
                }
                translatorMeter.result() to synthesizerMeter.result()
            }
        }
    }

    private fun splitSpeech(): List<FloatArray> {
        val speech = Wav.parse(store.file(ModelCatalog.SPEECH_PATH).readBytes())
        val phrases = ArrayList<FloatArray>()
        PhraseSplitter(store.file(ModelCatalog.VAD_PATH)).use { splitter ->
            val block = FloatArray(BLOCK)
            for (start in speech.samples.indices step BLOCK) {
                val count = minOf(BLOCK, speech.samples.size - start)
                for (i in 0 until count) block[i] = speech.samples[start + i] / 32768f
                splitter.accept(block, count) { phrases += it.samples }
                if (phrases.size >= maxPhrases) return phrases.take(maxPhrases)
            }
            splitter.flush { phrases += it.samples }
        }
        return phrases
    }

    private fun loadTranslator(): SpeechTranslator =
        CanaryTranslator(store.file(ModelCatalog.CANARY_DIRECTORY), THREADS)

    /** Incluye preparar la voz, que ocurre una sola vez con la primera frase. */
    private suspend fun loadSynthesizer(): SpeechSynthesizer =
        PocketSynthesizer(store.file(ModelCatalog.POCKET_DIRECTORY), PocketSynthesizer.Voice.ANDREA, THREADS)
            .also { it.synthesize("Hola.").collect {} }

    private suspend fun <T> watchingMemory(block: suspend () -> T): Pair<T, Int> =
        MemoryWatch().use { memory ->
            val result = block()
            result to memory.peakMb
        }

    private fun thermalStatus(): String =
        when (context.getSystemService(PowerManager::class.java).currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "algo tibio"
            PowerManager.THERMAL_STATUS_MODERATE -> "caliente"
            else -> "muy caliente, Android está bajando el rendimiento"
        }

    private class Stopwatch {
        private val start = System.nanoTime()
        fun seconds() = (System.nanoTime() - start) / 1e9
    }

    private class Meter(private val name: String, private val loadSeconds: Double) {
        private var audio = 0.0
        private var compute = 0.0
        private val latencies = ArrayList<Double>()

        suspend fun translate(translator: SpeechTranslator, phrase: FloatArray): String {
            val watch = Stopwatch()
            val text = translator.translate(phrase)
            val elapsed = watch.seconds()
            compute += elapsed
            audio += phrase.size / 16_000.0
            latencies += elapsed
            return text
        }

        suspend fun speak(synthesizer: SpeechSynthesizer, text: String) = coroutineScope {
            val watch = Stopwatch()
            var first: Double? = null
            var samples = 0L
            synthesizer.synthesize(text).collect {
                ensureActive()
                if (first == null) first = watch.seconds()
                samples += it.size
            }
            compute += watch.seconds()
            audio += samples.toDouble() / synthesizer.sampleRate
            first?.let { latencies += it }
        }

        fun result() = StageResult(name, loadSeconds, audio, compute, latencies)
    }

    private companion object {
        const val THREADS = 2
        const val PHRASES_ALONE = 15
        const val BLOCK = 16_000
    }
}
