package app.traductorenvivo.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import app.traductorenvivo.R
import app.traductorenvivo.bench.BenchmarkSession
import app.traductorenvivo.bench.BenchmarkState
import app.traductorenvivo.engine.PocketSynthesizer.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Descarga los modelos y mide cómo rinden en este teléfono. */
class BenchmarkActivity : Activity() {
    private lateinit var session: BenchmarkSession
    private var scope: CoroutineScope? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_benchmark)
        session = BenchmarkSession.get(this)
        button(R.id.main_action).setOnClickListener {
            val state = session.state.value
            when {
                state.task != null -> session.cancel()
                state.modelsReady -> session.measure()
                else -> session.download()
            }
        }
        button(R.id.voice_andrea).setOnClickListener { session.playVoice(Voice.ANDREA) }
        button(R.id.voice_enrique).setOnClickListener { session.playVoice(Voice.ENRIQUE) }
        button(R.id.share_report).setOnClickListener { share() }
    }

    override fun onStart() {
        super.onStart()
        scope = MainScope().also { it.launch { session.state.collect(::render) } }
    }

    override fun onStop() {
        scope?.cancel()
        super.onStop()
    }

    private fun render(state: BenchmarkState) {
        val busy = state.task != null
        // Con la pantalla apagada Android frena el procesador y la medición no serviría.
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        button(R.id.main_action).text = when {
            busy -> getString(R.string.cancel)
            state.modelsReady -> getString(R.string.measure)
            else -> getString(R.string.download_models, session.downloadMegabytes)
        }
        findViewById<View>(R.id.progress_section).visibleIf(busy)
        text(R.id.task).text = state.percent?.let { "${state.task}: $it %" } ?: state.task
        findViewById<ProgressBar>(R.id.progress).apply {
            isIndeterminate = state.percent == null
            progress = state.percent ?: 0
        }
        text(R.id.error).apply { visibleIf(state.error != null) }.text = state.error

        findViewById<View>(R.id.voice_section).visibleIf(state.modelsReady)
        button(R.id.voice_andrea).isEnabled = !busy
        button(R.id.voice_enrique).isEnabled = !busy

        findViewById<View>(R.id.result_section).visibleIf(state.report != null)
        text(R.id.report).text = state.report
        text(R.id.translations).text = state.translations.joinToString("\n")
    }

    private fun share() {
        val state = session.state.value
        val content = "${state.report}\n\nTraducción:\n${state.translations.joinToString("\n")}"
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, content)
        startActivity(Intent.createChooser(intent, getString(R.string.share_report)))
    }

    private fun View.visibleIf(condition: Boolean) {
        visibility = if (condition) View.VISIBLE else View.GONE
    }

    private fun button(id: Int): Button = findViewById(id)
    private fun text(id: Int): TextView = findViewById(id)
}
