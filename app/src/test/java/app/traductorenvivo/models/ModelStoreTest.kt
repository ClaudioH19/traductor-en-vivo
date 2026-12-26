package app.traductorenvivo.models

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelStoreTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val server = MockWebServer()

    private val content = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val model by lazy {
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        ModelFile("voz/modelo.onnx", server.url("/modelo").toString(), content.size.toLong(), hash)
    }
    private val store by lazy { ModelStore(folder.root, listOf(model)) }
    private val part by lazy { File(folder.root, "voz/modelo.onnx.part") }

    private fun body(bytes: ByteArray) = MockResponse().setBody(Buffer().write(bytes))
    private fun download() = runBlocking { store.download {} }

    @Test fun `descarga, verifica y no vuelve a pedir`() {
        server.enqueue(body(content))
        val progress = ArrayList<Long>()
        runBlocking { store.download { progress += it } }
        assertArrayEquals(content, store.file(model.path).readBytes())
        assertTrue(store.isReady)
        assertEquals(content.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)

        download()
        assertEquals(1, server.requestCount)
    }

    @Test fun `retoma desde donde se corto`() {
        server.enqueue(body(content).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertThrows(IOException::class.java) { download() }
        val saved = part.length().toInt()
        assertTrue("guardó $saved bytes", saved in 1 until content.size)
        assertFalse(store.isReady)

        server.enqueue(body(content.copyOfRange(saved, content.size)).setResponseCode(206))
        download()
        assertNull(server.takeRequest().getHeader("Range"))
        assertEquals("bytes=$saved-", server.takeRequest().getHeader("Range"))
        assertArrayEquals(content, store.file(model.path).readBytes())
    }

    @Test fun `empieza de nuevo si el servidor ignora el rango`() {
        part.parentFile!!.mkdirs()
        part.writeBytes(content.copyOf(1_000))
        server.enqueue(body(content))
        download()
        assertArrayEquals(content, store.file(model.path).readBytes())
    }

    @Test fun `borra un archivo alterado y permite reintentar`() {
        server.enqueue(body(content.copyOf().also { it[5]++ }))
        assertThrows(IOException::class.java) { download() }
        assertFalse(part.exists())
        assertFalse(store.isReady)

        server.enqueue(body(content))
        download()
        assertTrue(store.isReady)
    }

    @Test fun `rechaza una respuesta mas grande o con error`() {
        server.enqueue(body(content + content))
        assertThrows(IOException::class.java) { download() }
        server.enqueue(MockResponse().setResponseCode(404))
        assertThrows(IOException::class.java) { download() }
        assertFalse(store.isReady)
    }

    @Test fun `el catalogo es coherente`() {
        val files = ModelCatalog.files
        assertEquals(files.size, files.map { it.path }.toSet().size)
        assertTrue(files.all { it.url.startsWith("https://") && Regex("[0-9a-f]{64}").matches(it.sha256) && it.size > 0 })
    }
}
