package app.traductorenvivo.service

import android.app.Activity
import android.content.Intent
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.IInterface
import android.webkit.MimeTypeMap
import java.lang.reflect.Proxy
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioRecord

/**
 * Recorre iniciar → prueba de 30 s → detener con un tono en vez de YouTube, más rápido que el
 * tiempo real. Comprueba el flujo del servicio, no la captura ni la atenuación reales.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 34, 36], shadows = [CaptureFlowTest.RecordWithoutPolicy::class])
class CaptureFlowTest {

    /** El simulador no sabe registrar la política de captura; se omite solo ese paso. */
    @Implements(AudioRecord.Builder::class)
    class RecordWithoutPolicy {
        @RealObject
        lateinit var builder: AudioRecord.Builder

        @Implementation
        @Suppress("unused", "UNUSED_PARAMETER")
        fun setAudioPlaybackCaptureConfig(config: AudioPlaybackCaptureConfiguration) = builder
    }

    @Before fun reset() = CaptureStore.update { CaptureStatus() }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(CaptureStore.status.toString(), condition())
    }

    @Test fun `inicia, completa la prueba y se detiene`() {
        ShadowAudioRecord.setSourceProvider { ToneSource() }
        // Los teléfonos reales traen esta equivalencia; el simulador parte con la tabla vacía.
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("wav", "audio/x-wav")
        val context = RuntimeEnvironment.getApplication()
        val start = CaptureService.startCommand(context, Activity.RESULT_OK, fakeConsent())
        val controller = Robolectric.buildService(CaptureService::class.java, start).create().startCommand(0, 1)
        val service = controller.get()
        assertTrue(CaptureStore.status.events.toString(), CaptureStore.status.running)
        assertNotNull(shadowOf(service).lastForegroundNotification)

        service.onStartCommand(CaptureService.command(context, CaptureService.ACTION_TEST), 0, 2)
        waitUntil { CaptureStore.status.report != null }
        // También evita que el guardado siga corriendo cuando empieza el caso siguiente.
        waitUntil { CaptureStore.status.events.any { "WAV" in it } }
        assertNotNull(CaptureStore.status.events.toString(), CaptureStore.status.recording)
        assertTrue(CaptureStore.status.running)
        assertEquals(-15.3f, CaptureStore.status.levelDb, 0.3f)

        service.onStartCommand(CaptureService.command(context, CaptureService.ACTION_STOP), 0, 3)
        assertFalse(CaptureStore.status.running)
        assertTrue(shadowOf(service).isStoppedBySelf)
        controller.destroy()
    }

    @Test fun `retoma la captura cuando Android reinicia el audio`() {
        var opened = 0
        ShadowAudioRecord.setSourceProvider { if (++opened == 1) DeadSource() else ToneSource() }
        val context = RuntimeEnvironment.getApplication()
        val start = CaptureService.startCommand(context, Activity.RESULT_OK, fakeConsent())
        val controller = Robolectric.buildService(CaptureService::class.java, start).create().startCommand(0, 1)
        waitUntil { CaptureStore.status.events.any { "se retomó" in it } }
        waitUntil { CaptureStore.status.levelDb > -20f }
        assertTrue(CaptureStore.status.running)
        controller.destroy()
        assertFalse(CaptureStore.status.running)
    }

    /** Lo que entrega una grabación abierta cuando muere el servicio de audio. */
    private class DeadSource : ShadowAudioRecord.AudioRecordSource {
        override fun readInShortArray(data: ShortArray, offset: Int, size: Int, isBlocking: Boolean) =
            AudioRecord.ERROR_DEAD_OBJECT
    }

    /** Tono de 764 Hz con amplitud 8000: -15,3 dBFS. */
    private class ToneSource : ShadowAudioRecord.AudioRecordSource {
        private var index = 0L

        override fun readInShortArray(data: ShortArray, offset: Int, size: Int, isBlocking: Boolean): Int {
            for (i in 0 until size) data[offset + i] = (8_000 * sin(index++ / 2 * 0.1)).toInt().toShort()
            Thread.sleep(2)
            return size
        }
    }

    private fun fakeConsent(): Intent {
        val type = Class.forName("android.media.projection.IMediaProjection")
        val binder = Binder()
        val projection = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            when (method.returnType) {
                Boolean::class.java -> true
                Int::class.java -> 0
                IBinder::class.java -> binder
                else -> null
            }
        }
        binder.attachInterface(projection as IInterface, type.name)
        return Intent().putExtras(
            Bundle().apply { putBinder("android.media.projection.extra.EXTRA_MEDIA_PROJECTION", binder) },
        )
    }
}
