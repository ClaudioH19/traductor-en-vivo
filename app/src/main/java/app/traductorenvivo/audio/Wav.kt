package app.traductorenvivo.audio

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Audio PCM de 16 bits mono, con lectura y escritura en formato WAV. */
class Wav(val sampleRate: Int, val samples: ShortArray) {

    fun writeTo(output: OutputStream) {
        val dataBytes = samples.size * 2
        val buffer = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(HEADER_BYTES - 8 + dataBytes)
        buffer.put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16)
        buffer.putShort(1).putShort(1) // PCM, mono
        buffer.putInt(sampleRate).putInt(sampleRate * 2)
        buffer.putShort(2).putShort(16) // bytes por muestra, bits
        buffer.put("data".toByteArray()).putInt(dataBytes)
        for (sample in samples) buffer.putShort(sample)
        output.write(buffer.array())
    }

    companion object {
        private const val HEADER_BYTES = 44

        fun parse(bytes: ByteArray): Wav {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size >= 12 && tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "WAVE") {
                "No es un archivo WAV"
            }
            var sampleRate = 0
            var position = 12
            while (position + 8 <= bytes.size) {
                val size = buffer.getInt(position + 4)
                val body = position + 8
                require(size >= 0) { "WAV dañado" }
                when (tag(bytes, position)) {
                    "fmt " -> {
                        val isPcm16Mono = buffer.getShort(body).toInt() == 1 &&
                            buffer.getShort(body + 2).toInt() == 1 &&
                            buffer.getShort(body + 14).toInt() == 16
                        require(isPcm16Mono) { "Solo se admite WAV PCM de 16 bits mono" }
                        sampleRate = buffer.getInt(body + 4)
                    }
                    "data" -> {
                        require(sampleRate > 0) { "WAV sin formato" }
                        val count = minOf(size, bytes.size - body) / 2
                        return Wav(sampleRate, ShortArray(count) { buffer.getShort(body + 2 * it) })
                    }
                }
                position = body + size + (size and 1) // los bloques se alinean a 2 bytes
            }
            throw IllegalArgumentException("WAV sin datos")
        }

        private fun tag(bytes: ByteArray, offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
    }
}
