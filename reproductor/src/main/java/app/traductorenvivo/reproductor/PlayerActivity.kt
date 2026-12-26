package app.traductorenvivo.reproductor

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Bundle
import kotlin.math.PI
import kotlin.math.sin

/**
 * Reproduce un tono de 1 kHz como lo haría una app de video. El extra "modo" elige qué hace
 * cuando otra app pide atenuar: "normal" (lo atenúa Android), "pausa" o "bloqueo" (prohíbe la captura).
 * Si recibe un archivo de audio en el ClipData, lo reproduce en vez del tono.
 */
class PlayerActivity : Activity() {
    private var track: AudioTrack? = null
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("modo") ?: "normal"
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .setAllowedCapturePolicy(
                if (mode == "bloqueo") AudioAttributes.ALLOW_CAPTURE_BY_NONE
                else AudioAttributes.ALLOW_CAPTURE_BY_ALL,
            )
            .build()
        val file = intent.clipData?.getItemAt(0)?.uri
        val play: () -> Unit
        val pause: () -> Unit
        if (file != null) {
            val player = MediaPlayer().also { this.player = it }
            player.setAudioAttributes(attributes)
            player.setDataSource(this, file)
            player.prepare()
            play = player::start
            pause = player::pause
        } else {
            val track = loopingTone(attributes).also { this.track = it }
            play = track::play
            pause = track::pause
        }

        val pauses = mode == "pausa"
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(pauses)
            .setOnAudioFocusChangeListener { change ->
                if (pauses) if (change < 0) pause() else play()
            }
            .build()
        getSystemService(AudioManager::class.java).requestAudioFocus(request)
        play()
    }

    private fun loopingTone(attributes: AudioAttributes): AudioTrack {
        val samples = ShortArray(RATE * 2) { (6_000 * sin(2 * PI * 1_000 * (it / 2) / RATE)).toInt().toShort() }
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .apply {
                write(samples, 0, samples.size)
                setLoopPoints(0, RATE, -1)
            }
    }

    override fun onDestroy() {
        track?.release()
        player?.release()
        super.onDestroy()
    }

    private companion object {
        const val RATE = 48_000
    }
}
