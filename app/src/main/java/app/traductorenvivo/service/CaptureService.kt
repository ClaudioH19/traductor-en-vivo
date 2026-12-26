package app.traductorenvivo.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.traductorenvivo.BuildConfig
import app.traductorenvivo.R
import app.traductorenvivo.audio.Downsampler
import app.traductorenvivo.audio.Level
import app.traductorenvivo.audio.PlaybackCapture
import app.traductorenvivo.audio.SilenceWatch
import app.traductorenvivo.audio.VoicePlayer
import app.traductorenvivo.audio.Wav
import app.traductorenvivo.bench.MemoryWatch
import app.traductorenvivo.engine.CanaryTranslator
import app.traductorenvivo.models.ModelCatalog
import app.traductorenvivo.models.ModelStore
import app.traductorenvivo.pipeline.LiveStats
import app.traductorenvivo.pipeline.LiveTranslator
import app.traductorenvivo.pipeline.PhraseSplitter
import app.traductorenvivo.ui.MainActivity
import java.time.LocalDate
import java.util.concurrent.Executors

/** Dueño de la captura y de la traducción. Sigue funcionando con la app en segundo plano. */
class CaptureService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val storage = Executors.newSingleThreadExecutor { Thread(it, "archivos") }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var session: Session? = null
    private var shownText: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_VOICE -> session?.playVoice()
            ACTION_TEST -> session?.startTest()
            ACTION_STOP -> if (session != null) shutdown("Captura detenida")
        }
        if (session == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        closeSession()
        try {
            // Android 14 exige este orden: consentimiento, primer plano y recién ahí la proyección.
            notifications.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW,
                ),
            )
            shownText = null
            startForeground(
                NOTIFICATION_ID,
                buildNotification(getString(R.string.open_youtube)),
                foregroundType(),
            )
            val projection = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(
                    intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED),
                    checkNotNull(intent.consentData()) { "falta el consentimiento" },
                )
            val newSession = Session(checkNotNull(projection) { "Android no entregó la proyección" })
            session = newSession
            CaptureStore.update {
                CaptureStatus(running = true, live = newSession.initialLiveState, events = it.events)
            }
            newSession.open()
            CaptureStore.log("Captura iniciada")
        } catch (e: RuntimeException) {
            // SecurityException, IllegalStateException y UnsupportedOperationException, según la causa.
            shutdown("No se pudo iniciar la captura: ${e.message}")
        }
    }

    /**
     * Desde Android 11, sin el tipo «micrófono» no se puede volver a abrir la captura con otra app en
     * pantalla. El micrófono no se usa nunca.
     */
    private fun foregroundType(): Int {
        val projection = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) projection
        else projection or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    }

    private fun shutdown(reason: String) {
        CaptureStore.log(reason)
        closeSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun closeSession() {
        session?.close()
        session = null
        mainHandler.removeCallbacksAndMessages(null)
        CaptureStore.update {
            it.copy(
                running = false, levelDb = Level.FLOOR_DB, blocked = false, testSeconds = null, live = LiveState.OFF,
            )
        }
    }

    override fun onDestroy() {
        closeSession()
        storage.shutdown() // termina de guardar lo que esté pendiente
        super.onDestroy()
    }

    /** Todo lo que vive entre «Iniciar» y «Detener». */
    private inner class Session(private val projection: MediaProjection) {
        private val audioManager = getSystemService(AudioManager::class.java)
        private val clip = resources.openRawResource(R.raw.voz_prueba).use { Wav.parse(it.readBytes()) }
        private val voice = VoicePlayer(audioManager, CaptureStore::log)
        private val capture = PlaybackCapture(::onAudio, ::onResumed) { error -> mainHandler.post { shutdown(error) } }
        private val silenceWatch = SilenceWatch(limitSamples = 5 * Downsampler.OUTPUT_RATE)

        private val overlay = CaptionOverlay(this@CaptureService)
        private val stats = LiveStats(SystemClock.elapsedRealtime())
        private val live = createTranslator()
        val initialLiveState = if (live == null) LiveState.OFF else LiveState.LOADING

        @Volatile
        private var playerActive = false

        @Volatile
        private var test: DuckTest? = null

        private val projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() = shutdown("Android cortó la captura (por ejemplo, al bloquear la pantalla)")
        }

        private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                playerActive = configs.hasOriginal()
            }
        }

        fun open() {
            projection.registerCallback(projectionCallback, mainHandler)
            audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
            playerActive = audioManager.activePlaybackConfigurations.hasOriginal()
            live?.start() ?: CaptureStore.log("Sin modelos: captura sin subtítulos")
            capture.start(projection)
            mainHandler.postDelayed(::refreshNotification, NOTIFICATION_PERIOD_MS)
        }

        private fun createTranslator(): LiveTranslator? {
            val models = ModelStore.of(this@CaptureService)
            if (!models.isReady) return null
            return LiveTranslator(
                openSplitter = { PhraseSplitter(models.file(ModelCatalog.VAD_PATH)) },
                openTranslator = { CanaryTranslator(models.file(ModelCatalog.CANARY_DIRECTORY), TRANSLATOR_THREADS) },
                listener = translatorListener,
                clockMs = SystemClock::elapsedRealtime,
            )
        }

        private val translatorListener
            get() = object : LiveTranslator.Listener {
                override fun onReady() {
                    CaptureStore.update { if (it.running) it.copy(live = LiveState.ON) else it }
                    CaptureStore.log("Traductor listo")
                }

                override fun onCaption(text: String, delayMs: Long) {
                    stats.caption(SystemClock.elapsedRealtime(), delayMs, MemoryWatch.currentMb())
                    CaptureStore.addCaption(text)
                    mainHandler.post { if (session === this@Session && !CaptureStore.screenVisible) overlay.show(text) }
                }

                override fun onSkipped(seconds: Double) = stats.skipped(seconds)

                override fun onFailure(error: Throwable) {
                    Log.e("CaptureService", "Falló la traducción", error)
                    mainHandler.post { if (session === this@Session) shutdown("Falló la traducción: ${error.message}") }
                }
            }

        private fun onResumed() {
            stats.reopened()
            CaptureStore.log("Android reinició el audio y la captura se retomó")
        }

        /** La voz propia usa USAGE_ASSISTANT, así que no se confunde con el original. */
        private fun List<AudioPlaybackConfiguration>.hasOriginal() =
            any { it.audioAttributes.usage in PlaybackCapture.CAPTURED_USAGES }

        fun playVoice() {
            if (test != null) {
                CaptureStore.log("Espera a que termine la prueba")
            } else {
                startVoice()
            }
        }

        private fun startVoice() {
            CaptureStore.log(if (voice.play(clip)) "Voz de prueba" else "La voz ya está sonando")
        }

        fun startTest() {
            if (test != null) return
            CaptureStore.update { it.copy(testSeconds = 0, report = null, recording = null) }
            CaptureStore.log("Prueba de 30 s iniciada")
            // El WAV solo existe en la compilación debug.
            test = DuckTest(keepAudio = BuildConfig.DEBUG, playVoice = ::startVoice)
            refreshText()
        }

        /** Hilo de captura: sin E/S ni esperas. */
        private fun onAudio(samples: FloatArray, count: Int) {
            live?.accept(samples, count)
            val level = Level.of(samples, count)
            val active = playerActive
            val blocked = silenceWatch.isBlocked(level, count, active)
            val current = test
            val finished = current?.onBlock(samples, count, level, voice.isDucking, active) ?: false
            CaptureStore.update {
                it.copy(
                    levelDb = level.dbfs,
                    blocked = blocked,
                    testSeconds = if (finished) null else current?.seconds,
                )
            }
            if (current != null && finished) {
                test = null
                storage.execute { finishTest(current) }
            }
        }

        private fun finishTest(finished: DuckTest) {
            val result = finished.result()
            CaptureStore.update { it.copy(report = Report.full(result)) }
            CaptureStore.log("Prueba terminada. ${Report.summary(result)}")
            val wav = finished.wav() ?: return
            try {
                val uri = RecordingSaver(contentResolver).save(wav)
                CaptureStore.update { it.copy(recording = uri) }
                CaptureStore.log("WAV guardado en Descargas/TraductorEnVivo")
            } catch (e: Exception) {
                // MediaStore también lanza RuntimeException según el fabricante; no debe cerrar la app.
                Log.w("CaptureService", "No se pudo guardar el WAV", e)
                CaptureStore.log("No se pudo guardar el WAV: ${e.message}")
            }
        }

        private fun refreshNotification() {
            refreshText()
            mainHandler.postDelayed(::refreshNotification, NOTIFICATION_PERIOD_MS)
        }

        private fun refreshText() {
            val status = CaptureStore.status
            val text = when {
                status.testSeconds != null -> "Prueba en curso. No cambies de app."
                status.blocked -> getString(R.string.blocked)
                status.report != null -> "Prueba lista. Toca aquí para ver el resultado."
                status.live == LiveState.LOADING -> getString(R.string.loading_translator)
                status.captions.isNotEmpty() -> status.captions.last()
                status.live == LiveState.ON && playerActive -> getString(R.string.waiting_speech)
                playerActive -> "Capturando audio"
                else -> getString(R.string.open_youtube)
            }
            if (text == shownText) return
            shownText = text
            notifications.notify(NOTIFICATION_ID, buildNotification(text))
        }

        fun close() {
            audioManager.unregisterAudioPlaybackCallback(playbackCallback)
            projection.unregisterCallback(projectionCallback)
            if (test != null) CaptureStore.log("Prueba cancelada")
            test = null
            capture.stop()
            live?.close()
            overlay.hide()
            voice.close()
            projection.stop()
            val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${LocalDate.now()})"
            val liveReport = stats.report(SystemClock.elapsedRealtime(), device) ?: return
            CaptureStore.update { it.copy(report = listOfNotNull(it.report, liveReport).joinToString("\n\n")) }
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(action(R.string.run_test, ACTION_TEST))
            .addAction(action(R.string.test_voice, ACTION_VOICE))
            .addAction(action(R.string.stop, ACTION_STOP))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .build()
    }

    private fun action(title: Int, action: String): Notification.Action {
        val intent = PendingIntent.getService(
            this, 0, command(this, action), PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_notification)
        return Notification.Action.Builder(icon, getString(title), intent).build()
    }

    private fun Intent.consentData(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_RESULT_DATA)
        }

    companion object {
        const val ACTION_START = "app.traductorenvivo.START"
        const val ACTION_STOP = "app.traductorenvivo.STOP"
        const val ACTION_VOICE = "app.traductorenvivo.VOICE"
        const val ACTION_TEST = "app.traductorenvivo.TEST"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"
        private const val CHANNEL_ID = "captura"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_PERIOD_MS = 1_000L
        private const val TRANSLATOR_THREADS = 2

        fun command(context: Context, action: String): Intent =
            Intent(context, CaptureService::class.java).setAction(action)

        fun startCommand(context: Context, resultCode: Int, data: Intent): Intent =
            command(context, ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
    }
}
