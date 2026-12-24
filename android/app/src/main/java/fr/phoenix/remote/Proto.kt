package fr.phoenix.remote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

/**
 * Codec protobuf filaire minimal, écrit pour Phoenix Remote.
 *
 * Le protocole Android TV Remote v2 n'utilise qu'une poignée de
 * messages : une bibliothèque protobuf complète serait disproportionnée
 * et ajouterait une dépendance à maintenir. Ici : varints, champs
 * entiers (wire type 0) et champs longueur-délimitée (wire type 2),
 * ce qui couvre tout le protocole d'appairage (polo) et de contrôle.
 *
 * Cadrage réseau : [varint longueur][message protobuf].
 */
object Proto {

    class Writer {
        private val out = ByteArrayOutputStream()

        fun varint(value: Long): Writer {
            var v = value
            while (true) {
                val b = (v and 0x7F).toInt()
                v = v ushr 7
                if (v == 0L) {
                    out.write(b)
                    return this
                }
                out.write(b or 0x80)
            }
        }

        /** Champ entier (enum, int32, uint32, bool). */
        fun intField(field: Int, value: Long): Writer {
            varint((field shl 3).toLong())
            return varint(value)
        }

        /** Champ longueur-délimitée (string, bytes, sous-message). */
        fun bytesField(field: Int, bytes: ByteArray): Writer {
            varint(((field shl 3) or 2).toLong())
            varint(bytes.size.toLong())
            out.write(bytes)
            return this
        }

        fun stringField(field: Int, value: String): Writer =
            bytesField(field, value.toByteArray(Charsets.UTF_8))

        fun messageField(field: Int, block: Writer.() -> Unit): Writer {
            val inner = Writer().apply(block).toByteArray()
            return bytesField(field, inner)
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    class Reader(private val bytes: ByteArray) {
        private var pos = 0

        /** Lit le prochain en-tête de champ, ou null en fin de message. */
        fun nextField(): Pair<Int, Int>? {
            if (pos >= bytes.size) return null
            val tag = readVarint()
            return (tag ushr 3).toInt() to (tag and 0x7).toInt()
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw EOFException("varint tronqué")
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IllegalArgumentException("varint trop long")
            }
        }

        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            if (len < 0 || pos + len > bytes.size) throw EOFException("champ tronqué")
            val slice = bytes.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        fun readString(): String = String(readBytes(), Charsets.UTF_8)

        /** Saute la valeur d'un champ inconnu selon son wire type. */
        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> readBytes()
                5 -> pos += 4
                else -> throw IllegalArgumentException("wire type inconnu $wireType")
            }
            if (pos > bytes.size) throw EOFException("champ tronqué")
        }
    }

    /** Encadre un message pour le réseau : varint longueur + payload. */
    fun frame(payload: ByteArray): ByteArray {
        val w = Writer()
        w.varint(payload.size.toLong())
        return w.toByteArray() + payload
    }

    /**
     * Lit un message encadré depuis le flux. Retourne null si le flux
     * est fermé proprement avant tout octet.
     */
    fun readFrame(input: InputStream): ByteArray? {
        var length = 0L
        var shift = 0
        var readAny = false
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (!readAny) return null
                throw EOFException("flux fermé au milieu d'un en-tête")
            }
            readAny = true
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 35) throw IllegalArgumentException("longueur de message invalide")
        }
        if (length < 0 || length > 1_048_576) {
            throw IllegalArgumentException("longueur de message invalide: $length")
        }
        val payload = ByteArray(length.toInt())
        var offset = 0
        while (offset < payload.size) {
            val n = input.read(payload, offset, payload.size - offset)
            if (n < 0) throw EOFException("flux fermé au milieu d'un message")
            offset += n
        }
        return payload
    }
}
