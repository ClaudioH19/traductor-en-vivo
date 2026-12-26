package app.traductorenvivo

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.widget.Button
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.traductorenvivo.audio.DuckComparison.Result
import app.traductorenvivo.audio.DuckComparison.Verdict
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.service.CaptureService
import app.traductorenvivo.service.CaptureStatus
import app.traductorenvivo.service.CaptureStore
import app.traductorenvivo.service.Report
import app.traductorenvivo.ui.MainActivity
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Captura real entre dos apps en un Android completo. El módulo :reproductor hace de YouTube.
 *
 * Detecta errores en permisos, captura y foco, pero no reemplaza la prueba con YouTube en un teléfono.
 */
class CaptureOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext

    @Before fun startCaptureLikeAUser() {
        CaptureStore.update { CaptureStatus() }
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        if (Build.VERSION.SDK_INT >= 33) {
            shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.runOnMainSync { activity.findViewById<Button>(R.id.toggle).performClick() }
        val accept = device.wait(Until.findObject(By.res("android:id/button1")), 60_000)
        checkNotNull(accept) { "No apareció el diálogo de captura" }.click()
        waitUntil("la captura inicie", 60) { CaptureStore.status.running }
    }

    @After fun stopEverything() {
        CaptureStore.status.recording?.let { context.contentResolver.delete(it, null, null) }
        shell("am force-stop $PLAYER")
        context.startService(CaptureService.command(context, CaptureService.ACTION_STOP))
        waitUntil("la captura se detenga", 20) { !CaptureStore.status.running }
    }

    @Test fun atenuaElOriginalSinAtenuarLaCaptura() {
        play("normal")
        runTest()
        // Sin esta comprobación, un resultado "no se atenuó" no diría nada.
        waitUntil("Android atenúe el original", 60) { DUCKED.containsMatchIn(shell("dumpsys audio")) }
        waitForRecording()
        assertVerdict(Verdict.CAPTURE_UNAFFECTED)
    }

    @Test fun detectaLaPausaYNoGrabaSuPropiaVoz() {
        play("pausa")
        runTest()
        waitForRecording()
        assertVerdict(Verdict.ORIGINAL_PAUSED)
        // Con el original en pausa solo suena la voz propia: la grabación debe quedar en silencio.
        val spans = silentSpansSeconds()
        assertEquals("Silencios de la grabación: $spans", 3, spans.count { it >= 1.5 })
    }

    @Test fun avisaSiLaAppBloqueaLaCaptura() {
        shell("am start -W -n $PLAYER/.PlayerActivity --es modo bloqueo")
        waitUntil("avise del bloqueo", 60) { CaptureStore.status.blocked }
        assertTrue(CaptureStore.status.running)
    }

    private fun play(mode: String) {
        shell("am start -W -n $PLAYER/.PlayerActivity --es modo $mode")
        waitUntil("llegue el audio del reproductor", 60) { CaptureStore.status.levelDb > -30f }
        assertFalse(CaptureStore.status.blocked)
    }

    private fun runTest() {
        context.startService(CaptureService.command(context, CaptureService.ACTION_TEST))
    }

    private fun waitForRecording() = waitUntil("se guarde la grabación", 150) { CaptureStore.status.recording != null }

    private fun assertVerdict(expected: Verdict) {
        val report = CaptureStore.status.report.orEmpty()
        val summary = Report.summary(Result(0f, 0f, 0f, 0.0, expected))
        assertTrue("Se esperaba «$summary» y el resultado fue:\n$report", report.startsWith(summary))
    }

    /** Duración de cada tramo seguido de silencio digital, en ventanas de 100 ms. */
    private fun silentSpansSeconds(): List<Double> {
        val bytes = context.contentResolver.openInputStream(CaptureStore.status.recording!!)!!.use { it.readBytes() }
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

    private fun shell(command: String): String = device.executeShellCommand(command)

    private fun waitUntil(what: String, seconds: Int, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) {
                "Pasaron $seconds s esperando que $what. Estado: ${CaptureStore.status}"
            }
            SystemClock.sleep(200)
        }
    }

    private companion object {
        const val PLAYER = "app.traductorenvivo.reproductor"

        /** Lista de reproductores atenuados en `dumpsys audio`. */
        val DUCKED = Regex("""uid:\s*\d+ piids:\s*\d+""")
    }
}
