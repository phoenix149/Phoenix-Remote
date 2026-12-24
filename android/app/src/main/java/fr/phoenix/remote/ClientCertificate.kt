package fr.phoenix.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Construction originale d'un certificat client X.509 v3 auto-signé pour
 * la même paire de clés que l'identité AndroidKeyStore du profil.
 *
 * Pourquoi ce certificat existe : le certificat généré par défaut par
 * AndroidKeyStore ne permet pas de choisir les extensions. Or les
 * implémentations Android TV Remote connues présentent un certificat
 * auto-signé avec basicConstraints CA:TRUE et un SAN, et certains
 * services télécommande anciens refusent le handshake sans ces
 * extensions. Ici on ne change ni la clé privée, ni la clé publique, ni
 * l'alias du profil : on signe seulement, avec la clé existante
 * (SHA256withRSA, autorisé par le KeyStore), un certificat public
 * présentant les extensions attendues. Aucun secret n'est créé ni lu.
 */
object ClientCertificate {

    const val SAN_DNS = "phoenix-remote.local"

    fun build(
        commonName: String,
        publicKey: RSAPublicKey,
        privateKey: PrivateKey,
        notBefore: Date,
        notAfter: Date,
        serial: BigInteger = randomSerial(),
    ): X509Certificate {
        require(commonName.isNotBlank()) { "commonName vide" }
        require(notAfter.after(notBefore)) { "validité incohérente" }
        require(serial.signum() > 0) { "numéro de série non positif" }

        val signatureAlgorithm = sequence(
            oid(OID_SHA256_WITH_RSA),
            nullValue(),
        )
        val name = distinguishedName(commonName)
        val tbs = sequence(
            explicit(0, integer(BigInteger.valueOf(2))), // version v3
            integer(serial),
            signatureAlgorithm,
            name, // issuer = subject (auto-signé)
            sequence(time(notBefore), time(notAfter)),
            name,
            publicKey.encoded, // SubjectPublicKeyInfo déjà en DER
            explicit(3, sequence(*extensions(publicKey))),
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(tbs)
            sign()
        }
        val der = sequence(tbs, signatureAlgorithm, bitString(signature))
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun extensions(publicKey: RSAPublicKey): Array<ByteArray> {
        val keyId = MessageDigest.getInstance("SHA-1")
            .digest(rsaPublicKeyBytes(publicKey))
        return arrayOf(
            // basicConstraints critique, CA:TRUE (sans pathLen, comme les
            // certificats auto-signés des clients Android TV Remote connus).
            extension(
                OID_BASIC_CONSTRAINTS,
                critical = true,
                value = sequence(boolean(true)),
            ),
            // keyUsage critique : digitalSignature, keyEncipherment,
            // keyCertSign, cRLSign.
            extension(
                OID_KEY_USAGE,
                critical = true,
                value = bitString(byteArrayOf(0xA6.toByte()), unusedBits = 1),
            ),
            // extendedKeyUsage : serverAuth + clientAuth.
            extension(
                OID_EXT_KEY_USAGE,
                critical = false,
                value = sequence(oid(OID_SERVER_AUTH), oid(OID_CLIENT_AUTH)),
            ),
            // subjectAltName : un nom DNS local stable.
            extension(
                OID_SUBJECT_ALT_NAME,
                critical = false,
                value = sequence(ia5StringImplicit(2, SAN_DNS)),
            ),
            extension(
                OID_SUBJECT_KEY_ID,
                critical = false,
                value = octetString(keyId),
            ),
            extension(
                OID_AUTHORITY_KEY_ID,
                critical = false,
                value = sequence(implicitPrimitive(0, keyId)),
            ),
        )
    }

    /** Octets de la clé publique RSA (séquence modulus/exponent) du SPKI. */
    private fun rsaPublicKeyBytes(publicKey: RSAPublicKey): ByteArray =
        sequence(integer(publicKey.modulus), integer(publicKey.publicExponent))

    private fun randomSerial(): BigInteger {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        bytes[0] = (bytes[0].toInt() and 0x7F).toByte()
        if (bytes.all { it == 0.toByte() }) bytes[15] = 1
        return BigInteger(1, bytes)
    }

    // ------------------------------------------------------------ DER

    private fun distinguishedName(commonName: String): ByteArray = sequence(
        setOf(
            sequence(
                oid(OID_COMMON_NAME),
                utf8String(commonName),
            ),
        ),
    )

    private fun extension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        if (critical) {
            sequence(oid(oid), boolean(true), octetString(value))
        } else {
            sequence(oid(oid), octetString(value))
        }

    private fun time(date: Date): ByteArray {
        val calendar = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            time = date
        }
        val year = calendar.get(java.util.Calendar.YEAR)
        return if (year in 1950..2049) {
            val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            tlv(0x17, format.format(date).toByteArray(Charsets.US_ASCII)) // UTCTime
        } else {
            val format = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            tlv(0x18, format.format(date).toByteArray(Charsets.US_ASCII)) // GeneralizedTime
        }
    }

    private fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        require(parts.size >= 2)
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (part in parts.drop(2)) {
            if (part == 0L) {
                out.write(0)
            } else {
                val stack = mutableListOf<Int>()
                var value = part
                while (value > 0) {
                    stack += (value and 0x7F).toInt()
                    value = value ushr 7
                }
                stack.asReversed().forEachIndexed { index, byte ->
                    out.write(if (index == stack.lastIndex) byte else byte or 0x80)
                }
            }
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())

    private fun boolean(value: Boolean): ByteArray =
        tlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0))

    private fun nullValue(): ByteArray = tlv(0x05, ByteArray(0))

    private fun utf8String(value: String): ByteArray =
        tlv(0x0C, value.toByteArray(Charsets.UTF_8))

    private fun octetString(value: ByteArray): ByteArray = tlv(0x04, value)

    private fun bitString(value: ByteArray, unusedBits: Int = 0): ByteArray =
        tlv(0x03, byteArrayOf(unusedBits.toByte()) + value)

    private fun sequence(vararg items: ByteArray): ByteArray =
        tlv(0x30, items.fold(ByteArray(0)) { acc, item -> acc + item })

    private fun setOf(vararg items: ByteArray): ByteArray =
        tlv(0x31, items.fold(ByteArray(0)) { acc, item -> acc + item })

    private fun explicit(tag: Int, value: ByteArray): ByteArray =
        tlv(0xA0 or tag, value)

    private fun implicitPrimitive(tag: Int, value: ByteArray): ByteArray =
        tlv(0x80 or tag, value)

    private fun ia5StringImplicit(tag: Int, value: String): ByteArray =
        tlv(0x80 or tag, value.toByteArray(Charsets.US_ASCII))

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        writeLength(out, value.size)
        out.write(value)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 128) {
            out.write(length)
            return
        }
        val bytes = mutableListOf<Int>()
        var remaining = length
        while (remaining > 0) {
            bytes += remaining and 0xFF
            remaining = remaining ushr 8
        }
        out.write(0x80 or bytes.size)
        bytes.asReversed().forEach { out.write(it) }
    }

    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"
    private const val OID_KEY_USAGE = "2.5.29.15"
    private const val OID_EXT_KEY_USAGE = "2.5.29.37"
    private const val OID_SUBJECT_ALT_NAME = "2.5.29.17"
    private const val OID_SUBJECT_KEY_ID = "2.5.29.14"
    private const val OID_AUTHORITY_KEY_ID = "2.5.29.35"
    private const val OID_SERVER_AUTH = "1.3.6.1.5.5.7.3.1"
    private const val OID_CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"
}
