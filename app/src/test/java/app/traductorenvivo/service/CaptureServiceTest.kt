package app.traductorenvivo.service

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import app.traductorenvivo.R
import app.traductorenvivo.ui.BenchmarkActivity
import app.traductorenvivo.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ciclo de vida en un Android simulado. No valida la captura real: eso exige un teléfono. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 34, 36])
class CaptureServiceTest {
    @Before fun reset() = CaptureStore.update { CaptureStatus() }

    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun `un boton viejo de la notificacion no revive el servicio`() {
        for (action in listOf(CaptureService.ACTION_VOICE, CaptureService.ACTION_TEST, CaptureService.ACTION_STOP)) {
            val service = Robolectric.buildService(
                CaptureService::class.java, CaptureService.command(context, action),
            ).create().startCommand(0, 1)
            assertTrue(action, shadowOf(service.get()).isStoppedBySelf)
            service.destroy()
        }
    }

    @Test fun `sin consentimiento valido se cierra y explica por que`() {
        val intent = CaptureService.command(context, CaptureService.ACTION_START)
        val service = Robolectric.buildService(CaptureService::class.java, intent).create().startCommand(0, 1)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertFalse(CaptureStore.status.running)
        assertTrue(CaptureStore.status.events.first().contains("No se pudo iniciar la captura"))
        service.destroy()
    }

    @Test fun `la pantalla abre detenida y sin resultado`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("Iniciar captura", activity.findViewById<Button>(R.id.toggle).text.toString())
        assertFalse(activity.findViewById<View>(R.id.run_test).isEnabled)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.result_section).visibility)
    }

    @Test fun `la pantalla de medicion parte ofreciendo la descarga`() {
        val activity = Robolectric.buildActivity(BenchmarkActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Descargar modelos (384 MB)", activity.findViewById<Button>(R.id.main_action).text.toString())
        assertEquals(View.GONE, activity.findViewById<View>(R.id.voice_section).visibility)
    }

    @Test fun `el consentimiento viaja completo al servicio`() {
        val data = Intent("consentimiento")
        val command = CaptureService.startCommand(context, Activity.RESULT_OK, data)
        assertEquals(CaptureService.ACTION_START, command.action)
        assertEquals(2, command.extras!!.size())
    }
}
