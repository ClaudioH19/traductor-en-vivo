package app.traductorenvivo

import android.content.ClipData
import android.content.Intent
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** El recorrido completo: otra app reproduce un discurso en inglés y aparecen subtítulos en español. */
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

    @Test fun muestraSubtitulosSobreOtraApp() {
        phone.startCaptureLikeAUser()
        phone.waitUntil("cargue el traductor", 120) { CaptureStore.status.live == LiveState.ON }
        phone.context.startActivity(
            Intent().setClassName(Phone.PLAYER, "${Phone.PLAYER}.PlayerActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newRawUri("discurso", speech) },
        )
        phone.waitUntil("se traduzca «students»", 180) { CaptureStore.status.captions.any { "estudiantes" in it } }
        val overlay = phone.device.wait(
            Until.findObject(By.res(phone.context.packageName, "caption_overlay")), 20_000,
        )
        phone.shell("screencap -p /data/local/tmp/subtitulos.png")
        assertNotNull("No se ve el subtítulo flotante", overlay)

        phone.context.startService(CaptureService.command(phone.context, CaptureService.ACTION_STOP))
        phone.waitUntil("aparezca el informe", 20) { CaptureStore.status.report != null }
        Log.i("Subtitulos", "Android ${Build.VERSION.RELEASE}\n${CaptureStore.status.report}")
        CaptureStore.status.captions.forEach { Log.i("Subtitulos", it) }
        assertTrue(CaptureStore.status.report.orEmpty(), "Subtítulos en vivo" in CaptureStore.status.report.orEmpty())
    }
}
