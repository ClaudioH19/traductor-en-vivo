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
 */
class PlaybackCapture(
    private val onBlock: (samples: FloatArray, count: Int) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var record: AudioRecord? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    /** Falla con una excepción si Android no permite crear la captura. */
    @SuppressLint("MissingPermission") // MainActivity pide RECORD_AUDIO antes de iniciar el servicio.
    fun start(projection: MediaProjection) {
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
        record = audioRecord
        running = true
        worker = thread(name = "captura") { readLoop(audioRecord) }
    }

    private fun readLoop(audioRecord: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val input = ShortArray(BLOCK_SHORTS)
        val output = FloatArray(BLOCK_SHORTS / 2 / Downsampler.FACTOR + 1)
        val downsampler = Downsampler()
        while (running) {
            val read = audioRecord.read(input, 0, input.size)
            if (!running) break
            if (read < 0) {
                onError("La captura falló (código $read)")
                break
            }
            val count = downsampler.process(input, read, output)
            if (count > 0) onBlock(output, count)
        }
    }

    /** No llamar desde el hilo de captura. */
    fun stop() {
        running = false
        val audioRecord = record ?: return
        record = null
        runCatching { audioRecord.stop() } // desbloquea read()
        worker?.join(2_000)
        audioRecord.release()
    }

    companion object {
        val CAPTURED_USAGES = listOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN,
        )

        /** 100 ms de audio estéreo. */
        private const val BLOCK_SHORTS = Downsampler.INPUT_RATE / 10 * 2
    }
}
