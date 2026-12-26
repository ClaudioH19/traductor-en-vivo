package app.traductorenvivo

import android.util.Log
import app.traductorenvivo.audio.DuckComparison.Result
import app.traductorenvivo.audio.DuckComparison.Verdict
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.service.CaptureService
import app.traductorenvivo.service.CaptureStore
import app.traductorenvivo.service.Report
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Captura real entre dos apps en un Android completo. El módulo :reproductor hace de YouTube.
 *
 * Detecta errores en permisos, captura y foco, pero no reemplaza la prueba con YouTube en un teléfono.
 */
class CaptureOnDeviceTest {
    private val phone = Phone()

    @Before fun start() = phone.startCaptureLikeAUser()

    @After fun stop() = phone.stopEverything()

    @Test fun atenuaElOriginalSinAtenuarLaCaptura() {
        phone.play("normal")
        runTest()
        // Sin esta comprobación, un resultado "no se atenuó" no diría nada.
        phone.waitUntil("Android atenúe el original", 60) { DUCKED.containsMatchIn(phone.shell("dumpsys audio")) }
        waitForRecording()
        assertVerdict(Verdict.CAPTURE_UNAFFECTED)
    }

    @Test fun detectaLaPausaYNoGrabaSuPropiaVoz() {
        phone.play("pausa")
        runTest()
        waitForRecording()
        assertVerdict(Verdict.ORIGINAL_PAUSED)
        // Con el original en pausa solo suena la voz propia: la grabación debe quedar en silencio.
        val spans = silentSpansSeconds()
        assertEquals("Silencios de la grabación: $spans", 3, spans.count { it >= 1.5 })
    }

    @Test fun avisaSiLaAppBloqueaLaCaptura() {
        phone.shell("am start -W -n ${Phone.PLAYER}/.PlayerActivity --es modo bloqueo")
        phone.waitUntil("avise del bloqueo", 60) { CaptureStore.status.blocked }
        assertTrue(CaptureStore.status.running)
    }

    @Test fun retomaLaCapturaSiAndroidReiniciaElAudio() {
        phone.play("normal")
        val before = audioServer()
        phone.shell("su 0 killall audioserver")
        phone.waitUntil("Android reinicie el audio", 60) { audioServer().let { it.isNotEmpty() && it != before } }
        // A veces Android repara la grabación por su cuenta. Lo que importa es que vuelva a llegar
        // audio en vivo: primero el silencio y después el reproductor recién abierto.
        phone.shell("am force-stop ${Phone.PLAYER}")
        phone.waitUntil("llegue el silencio", 60) { CaptureStore.status.levelDb < -60f }
        assertTrue("${CaptureStore.status}", CaptureStore.status.running)
        phone.play("normal")
        assertTrue("${CaptureStore.status}", CaptureStore.status.running)
        Log.i("Subtitulos", "Tras reiniciar el audio: ${CaptureStore.status.events}")
    }

    private fun audioServer() = phone.shell("pidof audioserver").trim()

    private fun runTest() {
        phone.context.startService(CaptureService.command(phone.context, CaptureService.ACTION_TEST))
    }

    private fun waitForRecording() = phone.waitUntil("se guarde la grabación", 150) { CaptureStore.status.recording != null }

    private fun assertVerdict(expected: Verdict) {
        val report = CaptureStore.status.report.orEmpty()
        val summary = Report.summary(Result(0f, 0f, 0f, 0.0, expected))
        assertTrue("Se esperaba «$summary» y el resultado fue:\n$report", report.startsWith(summary))
    }

    /** Duración de cada tramo seguido de silencio digital, en ventanas de 100 ms. */
    private fun silentSpansSeconds(): List<Double> {
        val bytes = phone.context.contentResolver.openInputStream(CaptureStore.status.recording!!)!!.use { it.readBytes() }
        val wav = Wav.parse(bytes)
        val window = wav.sampleRate / 10
        val spans = ArrayList<Double>()
        var length = 0
        for (start in 0..wav.samples.size - window step window) {
            if ((start until start + window).all { abs(wav.samples[it].toInt()) <= 3 }) {
                length++
            } else if (length > 0) {
                spans += length / 10.0
                length = 0
            }
        }
        if (length > 0) spans += length / 10.0
        return spans
    }

    private companion object {
        /** Lista de reproductores atenuados en `dumpsys audio`. */
        val DUCKED = Regex("""uid:\s*\d+ piids:\s*\d+""")
    }
}
