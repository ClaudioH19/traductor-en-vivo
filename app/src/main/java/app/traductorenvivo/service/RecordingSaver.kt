package app.traductorenvivo.service

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.traductorenvivo.audio.Wav
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Guarda la grabación de depuración en Descargas/TraductorEnVivo. */
class RecordingSaver(private val resolver: ContentResolver) {

    @Throws(IOException::class)
    fun save(wav: Wav): Uri {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "captura-$stamp.wav")
            put(MediaStore.Downloads.MIME_TYPE, "audio/x-wav")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TraductorEnVivo")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Android no creó el archivo")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("No se pudo abrir el archivo")
            output.use(wav::writeTo)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
