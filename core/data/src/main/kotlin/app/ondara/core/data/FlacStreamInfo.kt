package app.ondara.core.data

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

data class FlacStreamInfo(val bits: Int, val frequency: Int, val channels: Int, val md5: String) {
    companion object {
        /** Lee únicamente la cabecera nativa y los 34 bytes de STREAMINFO. O(1) en tiempo y memoria. */
        fun read(input: InputStream): FlacStreamInfo? {
            val data = DataInputStream(input)
            return try {
                if (data.readInt() != 0x664c6143 || data.readInt() and Int.MAX_VALUE != 34) return null
                val block = ByteArray(34).also(data::readFully)
                fun octet(i: Int) = block[i].toInt() and 255
                val rate = (octet(10) shl 12) or (octet(11) shl 4) or (octet(12) shr 4)
                val channels = ((octet(12) shr 1) and 7) + 1
                val bits = (((octet(12) and 1) shl 4) or (octet(13) shr 4)) + 1
                if (rate == 0 || bits < 4) null else FlacStreamInfo(bits, rate, channels,
                    block.copyOfRange(18, 34).joinToString("") { "%02x".format(it) })
            } catch (_: EOFException) {
                null
            }
        }
    }
}
