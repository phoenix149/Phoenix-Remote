package fr.phoenix.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Décision de migration d'identité, pure et testable.
 *
 * Règle de sécurité : une identité déjà appairée n'est JAMAIS remplacée
 * silencieusement. Seul un profil pas encore appairé peut migrer de
 * l'identité AndroidKeyStore 0.1.0/0.1.1 (v1) vers l'identité logicielle
 * chiffrée (v2), parce qu'aucune box ne lui a encore accordé sa confiance.
 */
object IdentityMigration {
    enum class Decision {
        /** Profil déjà en v2 : utiliser l'identité logicielle chiffrée. */
        USE_SOFTWARE_V2,

        /** Profil non appairé en v1 : créer/réutiliser la v2, garder la v1 en secours. */
        MIGRATE_TO_SOFTWARE_V2,

        /** Profil appairé en v1 : migration refusée, identité d'origine conservée. */
        KEEP_LEGACY_PAIRED,
    }

    fun decide(paired: Boolean, profileIdentityVersion: Int): Decision = when {
        profileIdentityVersion >= 2 -> Decision.USE_SOFTWARE_V2
        paired -> Decision.KEEP_LEGACY_PAIRED
        else -> Decision.MIGRATE_TO_SOFTWARE_V2
    }
}

/**
 * Enveloppe chiffrée de l'identité logicielle v2.
 *
 * La clé privée RSA logicielle (PKCS#8) et son certificat public sont
 * sérialisés puis chiffrés en AES-256-GCM. La clé AES vit dans
 * l'AndroidKeyStore et n'en sort pas ; le fichier persisté ne contient
 * que l'IV et le texte chiffré authentifié. L'AAD lie l'enveloppe au
 * profil : une enveloppe copiée vers un autre profil ne se déchiffre pas.
 *
 * Format : magic "PRID" | version(1) | longueur IV | IV | texte chiffré.
 * Charge utile : longueur PKCS#8 | PKCS#8 | longueur certificat | DER.
 */
object IdentityEnvelope {
    private val MAGIC = byteArrayOf('P'.code.toByte(), 'R'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte())
    private const val VERSION = 1
    private const val GCM_TAG_BITS = 128
    private const val MAX_FIELD_BYTES = 64 * 1024

    fun aad(alias: String): ByteArray =
        "fr.phoenix.remote|identity-v2|$alias".toByteArray(Charsets.UTF_8)

    fun encrypt(
        privateKeyPkcs8: ByteArray,
        certificateDer: ByteArray,
        wrappingKey: SecretKey,
        aad: ByteArray,
    ): ByteArray {
        val payload = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { out ->
                out.writeInt(privateKeyPkcs8.size)
                out.write(privateKeyPkcs8)
                out.writeInt(certificateDer.size)
                out.write(certificateDer)
            }
            buffer.toByteArray()
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            // IV généré par le fournisseur (AndroidKeyStore exige
            // l'IV aléatoire : randomizedEncryptionRequired).
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            cipher.updateAAD(aad)
            val iv = cipher.iv ?: throw IllegalStateException("IV GCM absent")
            val ciphertext = cipher.doFinal(payload)
            return ByteArrayOutputStream().use { buffer ->
                DataOutputStream(buffer).use { out ->
                    out.write(MAGIC)
                    out.writeByte(VERSION)
                    out.writeByte(iv.size)
                    out.write(iv)
                    out.write(ciphertext)
                }
                buffer.toByteArray()
            }
        } finally {
            payload.fill(0)
        }
    }

    /** Retourne (PKCS#8, certificat DER). Lève si l'enveloppe est invalide ou altérée. */
    fun decrypt(envelope: ByteArray, wrappingKey: SecretKey, aad: ByteArray): Pair<ByteArray, ByteArray> {
        val input = DataInputStream(ByteArrayInputStream(envelope))
        val magic = ByteArray(MAGIC.size)
        input.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "enveloppe d'identité illisible" }
        val version = input.readByte().toInt()
        require(version == VERSION) { "version d'enveloppe d'identité inconnue" }
        val ivLength = input.readByte().toInt()
        require(ivLength in 12..16) { "IV d'identité invalide" }
        val iv = ByteArray(ivLength)
        input.readFully(iv)
        val ciphertext = input.readBytes()
        require(ciphertext.isNotEmpty()) { "enveloppe d'identité vide" }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val payload = cipher.doFinal(ciphertext)
        try {
            val payloadInput = DataInputStream(ByteArrayInputStream(payload))
            val pkcs8 = readField(payloadInput)
            val certificateDer = readField(payloadInput)
            require(payloadInput.available() == 0) { "charge utile d'identité surnuméraire" }
            return pkcs8 to certificateDer
        } finally {
            payload.fill(0)
        }
    }

    private fun readField(input: DataInputStream): ByteArray {
        val length = input.readInt()
        require(length in 1..MAX_FIELD_BYTES) { "champ d'identité invalide" }
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return bytes
    }
}
