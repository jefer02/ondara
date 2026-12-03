package app.ondara.core.data

import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.Id3Decoder
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lee comentarios Vorbis (FLAC, Opus y Vorbis) y campos TXXX de ID3. O(t) bytes de cabecera. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object ReplayGainTags {
    private const val MAX_BYTES = 1 shl 20

    fun read(input: InputStream): Map<String, Float> {
        val data = DataInputStream(input.buffered())
        val magic = data.readInt()
        val tags = when {
            magic == 0x664c6143 -> flac(data)
            magic == 0x4f676753 -> ogg(data)
            magic ushr 8 == 0x494433 -> id3(data, magic)
            else -> emptyList()
        }
        return buildMap {
            for ((name, value) in tags) {
                val key = name.uppercase()
                if (key == "REPLAYGAIN_TRACK_GAIN" || key == "REPLAYGAIN_ALBUM_GAIN") {
                    value.trim().substringBefore(' ').toFloatOrNull()?.takeIf(Float::isFinite)?.let { put(key, it) }
                }
            }
        }
    }

    private fun flac(data: DataInputStream): List<Pair<String, String>> {
        var consumed = 0
        while (consumed < MAX_BYTES) {
            val header = data.readInt()
            val length = header and 0xffffff
            consumed += length + 4
            if (consumed > MAX_BYTES) break
            if (header ushr 24 and 127 == 4) return comments(ByteArray(length).also(data::readFully), 0)
            if (header < 0 || data.skipBytes(length) != length) break
        }
        return emptyList()
    }

    /** Recompone paquetes lógicos aunque la tabla de segmentos los divida entre páginas O(t). */
    private fun ogg(data: DataInputStream): List<Pair<String, String>> {
        val packet = ByteArrayOutputStream()
        var consumed = 4
        while (consumed < MAX_BYTES) {
            if (data.skipBytes(22) != 22) break
            val segments = ByteArray(data.readUnsignedByte()).also(data::readFully)
            consumed += 27 + segments.size
            for (segment in segments) {
                val size = segment.toInt() and 255
                consumed += size
                if (consumed > MAX_BYTES) return emptyList()
                packet.write(ByteArray(size).also(data::readFully))
                if (size < 255) {
                    val bytes = packet.toByteArray()
                    val signature = bytes.take(8).toByteArray().toString(Charsets.US_ASCII)
                    if (signature == "OpusTags") return comments(bytes, 8)
                    if (signature.startsWith("\u0003vorbis")) return comments(bytes, 7)
                    if (signature != "OpusHead" && !signature.startsWith("\u0001vorbis")) return emptyList()
                    packet.reset()
                }
            }
            if (data.readInt() != 0x4f676753) break
        }
        return emptyList()
    }

    private fun comments(bytes: ByteArray, offset: Int): List<Pair<String, String>> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(offset)
        fun field(): String? {
            if (buffer.remaining() < 4) return null
            val length = buffer.int
            return if (length in 0..buffer.remaining()) ByteArray(length).also(buffer::get).toString(Charsets.UTF_8) else null
        }
        field() ?: return emptyList()
        if (buffer.remaining() < 4) return emptyList()
        val count = buffer.int
        return buildList {
            repeat(count.coerceIn(0, buffer.remaining() / 4)) {
                val item = field() ?: return@buildList
                add(item.substringBefore('=') to item.substringAfter('=', ""))
            }
        }
    }

    private fun id3(data: DataInputStream, magic: Int): List<Pair<String, String>> {
        val header = ByteBuffer.allocate(10).putInt(magic).array()
        data.readFully(header, 4, 6)
        var size = 0
        for (i in 6..9) {
            if (header[i] < 0) return emptyList()
            size = (size shl 7) or header[i].toInt()
        }
        if (size > MAX_BYTES) return emptyList()
        val bytes = header.copyOf(10 + size)
        data.readFully(bytes, 10, size)
        val tags = Id3Decoder(Id3Decoder.NO_ARTWORK_PREDICATE).decode(bytes, bytes.size) ?: return emptyList()
        return (0 until tags.length()).mapNotNull { i ->
            val text = tags[i] as? TextInformationFrame
            text?.description?.let { it to text.values.firstOrNull().orEmpty() }
        }
    }
}
