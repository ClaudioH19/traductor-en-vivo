package app.traductorenvivo.models

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Descarga y verifica modelos. Un archivo solo recibe su nombre definitivo cuando su SHA-256
 * coincide; lo incompleto queda como `.part` y se retoma en el siguiente intento.
 */
class ModelStore(private val root: File, private val files: List<ModelFile> = ModelCatalog.files) {
    val totalBytes = files.sumOf { it.size }

    val isReady get() = files.all { file(it.path).length() == it.size }

    fun file(path: String) = File(root, path)

    /** Falla con [IOException]. [onProgress] recibe los bytes completados de [totalBytes]. */
    suspend fun download(onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val missing = files.sumOf { it.size - minOf(it.size, maxOf(file(it.path).length(), partial(it).length())) }
        root.mkdirs()
        if (root.usableSpace < missing + SPACE_MARGIN) {
            throw IOException("Falta espacio: se necesitan ${(missing + SPACE_MARGIN) / 1_000_000} MB libres")
        }
        var completed = 0L
        for (model in files) {
            if (file(model.path).length() != model.size) {
                downloadFile(model) { ensureActive(); onProgress(completed + it) }
            }
            completed += model.size
            onProgress(completed)
        }
    }

    private fun downloadFile(model: ModelFile, onProgress: (Long) -> Unit) {
        val part = partial(model)
        part.parentFile?.mkdirs()
        if (part.length() > model.size) part.delete()
        if (part.length() < model.size) fetch(model, part, onProgress)
        if (part.length() != model.size) {
            throw IOException("La descarga de ${model.path} se cortó. Reintenta para continuarla")
        }
        if (sha256(part) != model.sha256) {
            part.delete()
            throw IOException("${model.path} llegó dañado y se borró. Reintenta la descarga")
        }
        if (!part.renameTo(file(model.path))) throw IOException("No se pudo guardar ${model.path}")
    }

    private fun fetch(model: ModelFile, part: File, onProgress: (Long) -> Unit) {
        val connection = URL(model.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("El servidor respondió $status al pedir ${model.path}")
            }
            // Con 200 el servidor ignoró el rango y manda el archivo desde el principio.
            val resuming = status == HttpURLConnection.HTTP_PARTIAL
            var received = if (resuming) part.length() else 0L
            connection.inputStream.use { input ->
                FileOutputStream(part, resuming).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        received += read
                        if (received > model.size) throw IOException("${model.path} es más grande de lo esperado")
                        output.write(buffer, 0, read)
                        onProgress(received)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun partial(model: ModelFile) = File(root, "${model.path}.part")

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun of(context: Context) = ModelStore(File(context.noBackupFilesDir, "models"))

        private const val TIMEOUT_MS = 30_000
        private const val BUFFER_BYTES = 128 * 1024
        private const val SPACE_MARGIN = 100_000_000L
    }
}
