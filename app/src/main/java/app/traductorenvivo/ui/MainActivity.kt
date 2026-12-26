package app.traductorenvivo.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.traductorenvivo.R
import app.traductorenvivo.audio.OriginalDucker
import app.traductorenvivo.bench.BenchmarkSession
import app.traductorenvivo.engine.PocketSynthesizer.Voice
import app.traductorenvivo.models.ModelStore
import app.traductorenvivo.service.CaptureService
import app.traductorenvivo.service.CaptureStatus
import app.traductorenvivo.service.CaptureStore
import app.traductorenvivo.service.DuckTest
import app.traductorenvivo.service.LiveState
import app.traductorenvivo.service.VoiceSettings

/** Pantalla principal: permisos, inicio y detención, subtítulos y resultados. */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var notice: String? = null
    private var modelsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        button(R.id.toggle).setOnClickListener {
            if (CaptureStore.status.running) send(CaptureService.ACTION_STOP) else requestPermissionsAndStart()
        }
        button(R.id.test_voice).setOnClickListener { send(CaptureService.ACTION_VOICE) }
        button(R.id.run_test).setOnClickListener { send(CaptureService.ACTION_TEST) }
        button(R.id.open_recording).setOnClickListener { openRecording() }
        button(R.id.share_report).setOnClickListener { shareReport() }
        button(R.id.open_benchmark).setOnClickListener { openModels() }
        button(R.id.open_downloads).setOnClickListener { openModels() }
        button(R.id.allow_overlay).setOnClickListener { requestOverlay() }
        val voiceSettings = VoiceSettings(this)
        voiceSwitch().isChecked = voiceSettings.enabled
        voiceSwitch().setOnCheckedChangeListener { _, checked -> voiceSettings.enabled = checked }
        voiceButton(voiceSettings.voice).isChecked = true
        for (voice in Voice.entries) voiceButton(voice).setOnClickListener { voiceSettings.voice = voice }
    }

    override fun onStart() {
        super.onStart()
        CaptureStore.screenVisible = true
        if (!CaptureStore.status.running) OriginalDucker.recover(this)
        modelsReady = ModelStore.of(this).isReady
        button(R.id.open_downloads).showIf(!modelsReady)
        button(R.id.allow_overlay).showIf(modelsReady && !Settings.canDrawOverlays(this))
        refresh()
    }

    override fun onStop() {
        handler.removeCallbacksAndMessages(null)
        CaptureStore.screenVisible = false
        super.onStop()
    }

    private fun refresh() {
        render()
        handler.postDelayed(::refresh, 100)
    }

    private fun render() {
        val status = CaptureStore.status
        button(R.id.toggle).setText(if (status.running) R.string.stop else R.string.start)

        val message = if (status.blocked) getString(R.string.blocked) else notice
        text(R.id.message).show(message)

        text(R.id.captions).setIfChanged(captionsText(status))
        voiceSwitch().isEnabled = !status.running
        for (voice in Voice.entries) voiceButton(voice).isEnabled = !status.running

        val bar = findViewById<ProgressBar>(R.id.level_bar)
        bar.progress = if (status.running) (status.levelDb + bar.max).toInt().coerceIn(0, bar.max) else 0
        text(R.id.level_text).setIfChanged(
            if (status.running) getString(R.string.level_value, status.levelDb)
            else getString(R.string.level_none),
        )

        button(R.id.test_voice).isEnabled = status.running && status.testSeconds == null
        button(R.id.run_test).isEnabled = status.running && status.testSeconds == null
        button(R.id.run_test).setIfChanged(
            status.testSeconds?.let { "$it / ${DuckTest.TOTAL_SECONDS} s" } ?: getString(R.string.run_test),
        )

        findViewById<View>(R.id.result_section).showIf(status.report != null)
        text(R.id.result).setIfChanged(status.report.orEmpty())
        button(R.id.open_recording).showIf(status.recording != null)
        text(R.id.events).setIfChanged(status.events.joinToString("\n"))
    }

    private fun captionsText(status: CaptureStatus): String = when {
        status.captions.isNotEmpty() -> status.captions.takeLast(VISIBLE_CAPTIONS).joinToString("\n\n")
        status.live == LiveState.LOADING -> getString(R.string.loading_translator)
        status.live == LiveState.ON -> getString(R.string.waiting_speech)
        modelsReady -> getString(R.string.captions_stopped)
        else -> getString(R.string.captions_need_models)
    }

    private fun openModels() = startActivity(Intent(this, BenchmarkActivity::class.java))

    private fun requestOverlay() {
        Toast.makeText(this, R.string.allow_overlay_hint, Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null)))
    }

    private fun requestPermissionsAndStart() {
        if (BenchmarkSession.get(this).state.value.task != null) {
            notice = getString(R.string.wait_benchmark)
            return
        }
        notice = null
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val missing = wanted.filterNot(::isGranted)
        if (missing.isEmpty()) requestConsent()
        else requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        if (!isGranted(Manifest.permission.RECORD_AUDIO)) {
            notice = getString(R.string.need_audio)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notice = getString(R.string.need_notifications)
        }
        requestConsent()
    }

    private fun requestConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Desde Android 14 el diálogo ofrece compartir una sola app; se pide la pantalla completa
        // para que la captura no dependa de cuál se elija.
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(intent, REQUEST_CONSENT)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CONSENT) return
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(CaptureService.startCommand(this, resultCode, data))
        } else {
            notice = getString(R.string.consent_denied)
        }
    }

    private fun send(action: String) {
        startService(CaptureService.command(this, action))
    }

    private fun openRecording() {
        val uri = CaptureStore.status.recording ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "audio/x-wav")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_player, Toast.LENGTH_LONG).show()
        }
    }

    private fun shareReport() {
        val status = CaptureStore.status
        var report = status.report ?: return
        if (status.captions.isNotEmpty()) report += "\n\nSubtítulos:\n${status.captions.joinToString("\n")}"
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
        startActivity(Intent.createChooser(intent, getString(R.string.share_report)))
    }

    private fun isGranted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun voiceSwitch(): Switch = findViewById(R.id.voice_enabled)
    private fun voiceButton(voice: Voice): RadioButton =
        findViewById(if (voice == Voice.ANDREA) R.id.use_andrea else R.id.use_enrique)

    private fun button(id: Int): Button = findViewById(id)
    private fun text(id: Int): TextView = findViewById(id)

    private fun TextView.show(value: String?) {
        showIf(value != null)
        setIfChanged(value.orEmpty())
    }

    private fun View.showIf(condition: Boolean) {
        visibility = if (condition) View.VISIBLE else View.GONE
    }

    /** Evita rehacer el diseño y perder la selección de texto diez veces por segundo. */
    private fun TextView.setIfChanged(value: String) {
        if (text.toString() != value) text = value
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1
        const val REQUEST_CONSENT = 2
        const val VISIBLE_CAPTIONS = 3
    }
}
