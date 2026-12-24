package fr.phoenix.remote

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Protocole d'appairage « polo » d'Android TV Remote v2 (port 6467).
 *
 * Schéma public : polo.proto du projet AOSP google-tv-pairing-protocol.
 * Comportement de référence : bibliothèque androidtvremote2
 * (Apache-2.0), utilisée par Home Assistant. Implémentation originale
 * Phoenix Remote, aucun code copié.
 *
 * Déroulement :
 *  1. client -> PairingRequest(service_name="atvremote", client_name)
 *  2. box    -> PairingRequestAck
 *  3. client -> Options(input HEXADECIMAL/6, preferred_role INPUT)
 *  4. box    -> Options(output HEXADECIMAL/6, ...)
 *  5. client -> Configuration(encoding HEXADECIMAL/6, client_role INPUT)
 *  6. box    -> ConfigurationAck, et affiche un code de 6 caractères hex
 *  7. client -> Secret(SHA-256 lié aux deux clés RSA et au code)
 *  8. box    -> SecretAck : le certificat client est désormais approuvé
 */
object PairingProtocol {
    const val PORT = 6467
    const val PROTOCOL_VERSION = 2
    const val SERVICE_NAME = "atvremote"

    const val STATUS_OK = 200
    const val STATUS_ERROR = 400
    const val STATUS_BAD_CONFIGURATION = 401
    const val STATUS_BAD_SECRET = 402

    private const val ENCODING_HEXADECIMAL = 3
    private const val ROLE_INPUT = 1
    private const val CODE_LENGTH = 6

    sealed interface Incoming {
        data class RequestAck(val serverName: String?) : Incoming
        data object Options : Incoming
        data object ConfigurationAck : Incoming
        data object SecretAck : Incoming
        data class Error(val status: Int) : Incoming
        data class Unknown(val fields: List<Int>, val status: Int) : Incoming
    }

    private fun outer(block: Proto.Writer.() -> Unit): ByteArray =
        Proto.Writer()
            .intField(1, PROTOCOL_VERSION.toLong())
            .intField(2, STATUS_OK.toLong())
            .apply(block)
            .toByteArray()

    fun pairingRequest(clientName: String): ByteArray = outer {
        messageField(10) {
            stringField(1, SERVICE_NAME)
            stringField(2, clientName)
        }
    }

    fun options(): ByteArray = outer {
        messageField(20) {
            messageField(1) { // input_encodings
                intField(1, ENCODING_HEXADECIMAL.toLong())
                intField(2, CODE_LENGTH.toLong())
            }
            intField(3, ROLE_INPUT.toLong()) // preferred_role
        }
    }

    fun configuration(): ByteArray = outer {
        messageField(30) {
            messageField(1) { // encoding
                intField(1, ENCODING_HEXADECIMAL.toLong())
                intField(2, CODE_LENGTH.toLong())
            }
            intField(2, ROLE_INPUT.toLong()) // client_role
        }
    }

    fun secret(secret: ByteArray): ByteArray = outer {
        messageField(40) {
            bytesField(1, secret)
        }
    }

    fun decode(payload: ByteArray): Incoming {
        val reader = Proto.Reader(payload)
        var status = STATUS_OK
        var result: Incoming? = null
        val fields = mutableListOf<Int>()
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            fields += field
            when (field) {
                1 -> reader.skip(wire) // protocol_version
                2 -> status = reader.readVarint().toInt()
                11 -> { // pairing_request_ack
                    val inner = Proto.Reader(reader.readBytes())
                    var name: String? = null
                    while (true) {
                        val (f, w) = inner.nextField() ?: break
                        if (f == 1 && w == 2) name = inner.readString() else inner.skip(w)
                    }
                    result = Incoming.RequestAck(name)
                }
                20 -> { reader.readBytes(); result = Incoming.Options }
                31 -> { reader.readBytes(); result = Incoming.ConfigurationAck }
                41 -> { reader.readBytes(); result = Incoming.SecretAck }
                else -> reader.skip(wire)
            }
        }
        if (status != STATUS_OK) return Incoming.Error(status)
        return result ?: Incoming.Unknown(fields, status)
    }

    /** Normalise un code tapé : majuscules, sans espaces ni tirets. */
    fun normalizeCode(raw: String): String =
        raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }

    fun isValidCodeFormat(code: String): Boolean =
        code.length == CODE_LENGTH && code.all { it in '0'..'9' || it in 'A'..'F' }

    /**
     * Secret d'appairage : SHA-256(module client ‖ exposant client ‖
     * module box ‖ exposant box ‖ 2 derniers octets du code).
     * Le premier octet du code affiché est un contrôle : il doit égaler
     * le premier octet du hash, ce qui détecte une faute de frappe
     * avant même d'envoyer quoi que ce soit à la box.
     *
     * Retourne le secret de 32 octets, ou null si le code ne correspond
     * pas à ces deux clés (faute de frappe ou code d'une autre session).
     */
    fun computeSecret(
        clientModulus: BigInteger,
        clientExponent: BigInteger,
        serverModulus: BigInteger,
        serverExponent: BigInteger,
        rawCode: String,
    ): ByteArray? {
        val code = normalizeCode(rawCode)
        if (!isValidCodeFormat(code)) return null
        val codeBytes = ByteArray(3) { i ->
            code.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(unsignedBytes(clientModulus))
        digest.update(unsignedBytes(clientExponent))
        digest.update(unsignedBytes(serverModulus))
        digest.update(unsignedBytes(serverExponent))
        digest.update(codeBytes, 1, 2)
        val secret = digest.digest()
        return if (secret[0] == codeBytes[0]) secret else null
    }

    /** Big-endian sans octet de signe. */
    fun unsignedBytes(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size > 1 && bytes[0].toInt() == 0) {
            bytes.copyOfRange(1, bytes.size)
        } else {
            bytes
        }
    }
}
