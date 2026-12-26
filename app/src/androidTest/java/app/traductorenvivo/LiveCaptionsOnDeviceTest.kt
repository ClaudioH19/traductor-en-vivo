package app.traductorenvivo

import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.models.ModelCatalog
import app.traductorenvivo.models.ModelStore
import app.traductorenvivo.service.CaptureService
import app.traductorenvivo.service.CaptureStore
import app.traductorenvivo.service.LiveState
import app.traductorenvivo.service.RecordingSaver
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** El recorrido completo: otra app reproduce un discurso en inglés y se oye y se lee en español. */
class LiveCaptionsOnDeviceTest {
    private val phone = Phone()
    private var speech: Uri? = null

    @Before fun prepare() {
        assumeTrue("Basta con una versión de Android: son casi 400 MB", Phone.wantsModels)
        val models = ModelStore.of(phone.context)
        runBlocking { models.download {} }
        val wav = Wav.parse(models.file(ModelCatalog.SPEECH_PATH).readBytes())
        speech = RecordingSaver(phone.context.contentResolver).save(wav)
        phone.shell("appops set ${phone.context.packageName} SYSTEM_ALERT_WINDOW allow")
    }

    @After fun cleanUp() {
        phone.stopEverything()
        speech?.let { phone.context.contentResolver.delete(it, null, null) }
    }

    @Test fun hablaYMuestraSubtitulosSobreOtraApp() {
        listen("normal")
        phone.waitUntil("se traduzca «students»", 180) { CaptureStore.status.captions.any { "estudiantes" in it } }
        val overlay = phone.device.wait(
            Until.findObject(By.res(phone.context.packageName, "caption_overlay")), 20_000,
        )
        phone.shell("screencap -p /data/local/tmp/subtitulos.png")
        assertNotNull("No se ve el subtítulo flotante", overlay)
        phone.waitUntil("la voz atenúe el original", 60) { phone.isOriginalDucked() }
        val report = stopAndReport()
        assertTrue(report, "Voz en off" in report && "- Voz: empieza en" in report && "- Batería" in report)
        assertFalse(report, "se pausó" in CaptureStore.status.events.joinToString())
    }

    @Test fun siElVideoSePausaLoHaceSeguirYBajaElVolumen() {
        val audio = phone.context.getSystemService(AudioManager::class.java)
        fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val before = volume()
        listen("pausa")
        phone.waitUntil("detecte la pausa", 180) { CaptureStore.status.events.any { "se pausó" in it } }
        val captions = CaptureStore.status.captions.size
        // Si el video quedara en pausa no llegarían subtítulos nuevos.
        phone.waitUntil("sigan los subtítulos", 120) { CaptureStore.status.captions.size >= captions + 3 }
        phone.waitUntil("hable con el volumen abajo", 60) { volume() < before }
        stopAndReport()
        phone.waitUntil("reponga el volumen", 20) { volume() == before }
    }

    private fun listen(mode: String) {
        phone.startCaptureLikeAUser()
        phone.waitUntil("carguen los modelos", 180) {
            CaptureStore.status.live == LiveState.ON && CaptureStore.status.events.any { "Voz lista" in it }
        }
        phone.playFile(speech!!, mode)
    }

    private fun stopAndReport(): String {
        phone.context.startService(CaptureService.command(phone.context, CaptureService.ACTION_STOP))
        phone.waitUntil("aparezca el informe", 20) { CaptureStore.status.report != null }
        val report = CaptureStore.status.report.orEmpty()
        Log.i("Subtitulos", "Android ${Build.VERSION.RELEASE}\n$report")
        CaptureStore.status.captions.forEach { Log.i("Subtitulos", it) }
        CaptureStore.status.events.forEach { Log.i("Subtitulos", it) }
        return report
    }
}
