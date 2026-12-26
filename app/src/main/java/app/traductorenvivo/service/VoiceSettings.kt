package app.traductorenvivo.service

import android.content.Context
import app.traductorenvivo.engine.PocketSynthesizer.Voice

/** Lo que elige el usuario sobre la voz. Se aplica al iniciar la captura. */
class VoiceSettings(context: Context) {
    private val saved = context.getSharedPreferences("voz", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = saved.getBoolean("activa", true)
        set(value) = saved.edit().putBoolean("activa", value).apply()

    var voice: Voice
        get() = Voice.entries.firstOrNull { it.name == saved.getString("nombre", null) } ?: Voice.ANDREA
        set(value) = saved.edit().putString("nombre", value.name).apply()
}
