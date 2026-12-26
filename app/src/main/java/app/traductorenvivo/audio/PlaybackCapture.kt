package app.traductorenvivo.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import kotlin.concurrent.thread

/**
 * Captura lo que reproducen otras apps y lo entrega en bloques mono de 16 kHz.
 *
 * [onBlock] se llama en el hilo de captura y debe volver enseguida. El arreglo se reutiliza:
 * quien quiera conservarlo tiene que copiarlo.
 *
 * Si Android reinicia su servicio de audio, vuelve a abrir la captura y llama a [onResumed].
 */
class PlaybackCapture(
    private val onBlock: (samples: FloatArray, count: Int) -> Unit,
    private val onResumed: () -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile
    private var record: AudioRecord? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    /** Falla con una excepción si Android no permite crear la captura. */
    fun start(projection: MediaProjection) {
        val audioRecord = open(projection)
        record = audioRecord
        running = true
        worker = thread(name = "captura") { readLoop(projection, audioRecord) }
    }

    @SuppressLint("MissingPermission") // MainActivity pide RECORD_AUDIO antes de iniciar el servicio.
    private fun open(projection: MediaProjection): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .apply { CAPTURED_USAGES.forEach(::addMatchingUsage) }
            .excludeUid(Process.myUid()) // la app no debe escucharse a sí misma
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(Downsampler.INPUT_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBytes = AudioRecord.getMinBufferSize(
            Downsampler.INPUT_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val audioRecord = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBytes * 2, BLOCK_SHORTS * 2 * 5)) // medio segundo de margen
            .setAudioPlaybackCaptureConfig(config)
            .build()
        try {
            audioRecord.startRecording()
            check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Android no permitió iniciar la grabación"
            }
        } catch (e: IllegalStateException) {
            audioRecord.release()
            throw e
        }
        return audioRecord
    }

    private fun readLoop(projection: MediaProjection, first: AudioRecord) {
        var audioRecord = first
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val input = ShortArray(BLOCK_SHORTS)
        val output = FloatArray(BLOCK_SHORTS / 2 / Downsampler.FACTOR + 1)
        val downsampler = Downsampler()
        while (running) {
            val read = audioRecord.read(input, 0, input.size)
            if (!running) break
            if (read < 0) {
                audioRecord = reopen(projection, audioRecord) ?: break
                continue
            }
            val count = downsampler.process(input, read, output)
            if (count > 0) onBlock(output, count)
        }
    }

    /** Reintenta durante unos segundos. Devuelve null si no se pudo o si pidieron detener. */
    private fun reopen(projection: MediaProjection, broken: AudioRecord): AudioRecord? {
        broken.release()
        var cause: Exception? = null
        repeat(REOPEN_ATTEMPTS) {
            Thread.sleep(REOPEN_WAIT_MS)
            if (!running) return null
            try {
                return open(projection).also {
                    record = it
                    onResumed()
                }
            } catch (e: RuntimeException) {
                cause = e // el servicio de audio todavía no vuelve
            }
        }
        if (running) onError("La captura se cortó y no se pudo retomar: ${cause?.message}")
        return null
    }

    /** No llamar desde el hilo de captura. */
    fun stop() {
        running = false
        runCatching { record?.stop() } // desbloquea read()
        worker?.join(2_000)
        record?.release()
        record = null
    }

    companion object {
        val CAPTURED_USAGES = listOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN,
        )

        /** 100 ms de audio estéreo. */
        private const val BLOCK_SHORTS = Downsampler.INPUT_RATE / 10 * 2
        private const val REOPEN_ATTEMPTS = 20
        private const val REOPEN_WAIT_MS = 500L
    }
}
