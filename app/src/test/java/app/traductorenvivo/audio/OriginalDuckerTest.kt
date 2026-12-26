package app.traductorenvivo.audio

import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 36])
class OriginalDuckerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val audio = context.getSystemService(AudioManager::class.java)
    private var now = 0L
    private val events = ArrayList<String>()
    private val ducker = OriginalDucker(context, events::add) { now }
    private var volume
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)

    @Before fun setVolume() { volume = 10 }

    @Test fun `parte atenuando con el foco y no toca el volumen`() {
        assertTrue(ducker.lower())
        assertNotNull(shadowOf(audio).lastAudioFocusRequest)
        now = 5_000
        ducker.onOriginalStopped() // terminó el video: no fue por el foco
        assertFalse(ducker.usesVolume)
        ducker.restore()
        assertNotNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
        ducker.onOriginalStopped()
        assertFalse(ducker.usesVolume)
        assertEquals(10, volume)
    }

    @Test fun `si el video se pausa cambia a bajar el volumen y lo repone`() {
        ducker.lower()
        now = 300
        ducker.onOriginalStopped()
        assertNotNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
        assertEquals(AudioAttributes.USAGE_ALARM, ducker.voiceAttributes.usage)
        assertEquals(1, events.size)
        assertEquals(5, volume)
        ducker.restore()
        assertEquals(10, volume)
        ducker.lower()
        assertEquals(5, volume)
        ducker.close()
        assertEquals(10, volume)
        assertFalse(ducker.lower())
    }

    @Test fun `respeta el volumen que elija el usuario`() {
        ducker.lower()
        ducker.onOriginalStopped()
        volume = 8
        ducker.restore()
        assertEquals(8, volume)
    }

    @Test fun `si la app murio hablando se repone al volver`() {
        ducker.lower()
        ducker.onOriginalStopped()
        assertEquals(5, volume)
        OriginalDucker.recover(context)
        assertEquals(10, volume)
        volume = 5
        OriginalDucker.recover(context)
        assertEquals(5, volume)
    }

    @Test fun `no habla durante una llamada`() {
        audio.mode = AudioManager.MODE_IN_CALL
        assertFalse(ducker.lower())
        assertNull(shadowOf(audio).lastAudioFocusRequest)
    }
}
