package app.traductorenvivo

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.widget.Button
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.traductorenvivo.service.CaptureService
import app.traductorenvivo.service.CaptureStatus
import app.traductorenvivo.service.CaptureStore
import app.traductorenvivo.ui.MainActivity

/** Lo que comparten las pruebas en un Android completo. */
class Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val context = instrumentation.targetContext

    fun startCaptureLikeAUser() {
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

    fun stopEverything() {
        CaptureStore.status.recording?.let { context.contentResolver.delete(it, null, null) }
        shell("am force-stop $PLAYER")
        if (!CaptureStore.status.running) return
        context.startService(CaptureService.command(context, CaptureService.ACTION_STOP))
        waitUntil("la captura se detenga", 20) { !CaptureStore.status.running }
    }

    fun play(mode: String) {
        shell("am start -W -n $PLAYER/.PlayerActivity --es modo $mode")
        waitUntil("llegue el audio del reproductor", 60) { CaptureStore.status.levelDb > -30f }
        check(!CaptureStore.status.blocked) { "Avisó de un bloqueo que no existe" }
    }

    /** `dumpsys audio` muestra la lista de reproductores que Android está atenuando. */
    fun isOriginalDucked() = DUCKED.containsMatchIn(shell("dumpsys audio"))

    /** El reproductor emite [audio] como si fuera un video. */
    fun playFile(audio: Uri, mode: String) = context.startActivity(
        Intent().setClassName(PLAYER, "$PLAYER.PlayerActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra("modo", mode)
            .apply { clipData = ClipData.newRawUri("audio", audio) },
    )

    fun shell(command: String): String = device.executeShellCommand(command)

    fun waitUntil(what: String, seconds: Int, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) {
                "Pasaron $seconds s esperando que $what. Estado: ${CaptureStore.status}"
            }
            SystemClock.sleep(200)
        }
    }

    companion object {
        private val DUCKED = Regex("""uid:\s*\d+ piids:\s*\d+""")
        const val PLAYER = "app.traductorenvivo.reproductor"

        /** Los modelos pesan casi 400 MB: se prueban en una sola versión, o donde se pida. */
        val wantsModels
            get() = Build.VERSION.SDK_INT == 34 ||
                InstrumentationRegistry.getArguments().getString("modelos") == "si"
    }
}
