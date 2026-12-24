package fr.phoenix.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Calendar
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.net.ssl.KeyManager
import javax.net.ssl.X509KeyManager
import javax.security.auth.x500.X500Principal

/**
 * Identité TLS du profil, en deux générations :
 *
 * - v1 (0.1.0/0.1.1) : paire RSA 2048 dans l'AndroidKeyStore, autorisée
 *   seulement à signer/vérifier en SHA-256/384/512. Le test réel du
 *   2026-12-24 a montré que Conscrypt échoue alors pendant le handshake
 *   avec la Mi Box ancienne (erreur RSA interne 04000044, côté téléphone,
 *   après présentation du certificat client) : l'opération RSA demandée
 *   par la pile TLS dépasse les autorisations de cette clé.
 * - v2 (0.1.2) : paire RSA 2048 logicielle, générée localement, dont la
 *   clé privée PKCS#8 n'existe au repos que chiffrée en AES-256-GCM par
 *   une clé d'enveloppe AndroidKeyStore non extractible, dans le dossier
 *   privé sans sauvegarde. Une clé logicielle sait faire toutes les
 *   opérations RSA du handshake ancien (signature PKCS#1/PSS, SHA-1,
 *   déchiffrement statique éventuel), comme les clients Android TV
 *   Remote connus, sans jamais écrire de secret en clair.
 *
 * Migration : seul un profil PAS encore appairé passe en v2 (voir
 * IdentityMigration). L'identité v1 est conservée en secours jusqu'au
 * premier appairage réussi, puis effacée. Un profil déjà appairé garde
 * son identité d'origine : jamais de remplacement silencieux.
 */
class Identity(
    context: Context,
    private val alias: String,
    private val commonName: String = "Phoenix Remote",
    val version: Int = 1,
) {
    private val appContext = context.applicationContext

    private val keyStore: KeyStore =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private data class SoftwareIdentity(val privateKey: PrivateKey, val certificate: X509Certificate)

    @Volatile
    private var softwareCache: SoftwareIdentity? = null

    fun exists(): Boolean = if (version >= 2) {
        softwareFile().exists()
    } else {
        keyStore.containsAlias(alias)
    }

    fun legacyExists(): Boolean = keyStore.containsAlias(alias)

    /**
     * Crée l'identité si elle n'existe pas encore. Idempotent, n'écrase
     * jamais. [allowCreate] doit être faux pour un profil déjà appairé :
     * une identité appairée disparue est une erreur honnête, pas une
     * régénération silencieuse qui casserait l'appairage permanent.
     */
    fun ensureCreated(allowCreate: Boolean = true) {
        if (exists()) {
            if (version >= 2) loadSoftware()
            return
        }
        check(allowCreate) {
            "identité du profil introuvable : appairage à refaire depuis le Journal"
        }
        if (version >= 2) createSoftware() else createLegacy()
    }

    private fun createLegacy() {
        val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setKeySize(2048)
            .setCertificateSubject(X500Principal("CN=$commonName"))
            .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
            .setCertificateNotBefore(start.time)
            .setCertificateNotAfter(end.time)
            .setDigests(
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512,
            )
            .setSignaturePaddings(
                KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                KeyProperties.SIGNATURE_PADDING_RSA_PSS,
            )
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            .apply { initialize(spec) }
            .generateKeyPair()
    }

    // ------------------------------------------------- Identité v2 logicielle

    private fun softwareFile(): File =
        File(File(appContext.noBackupFilesDir, "identity-v2"), "$alias.bin")

    private fun wrappingKeyAlias(): String = "$alias-wrap-v2"

    private fun wrappingKey(createIfMissing: Boolean): SecretKey {
        val existing = keyStore.getKey(wrappingKeyAlias(), null) as? SecretKey
        if (existing != null) return existing
        check(createIfMissing) { "clé d'enveloppe de l'identité introuvable" }
        val spec = KeyGenParameterSpec.Builder(
            wrappingKeyAlias(),
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            // IV aléatoire exigé par AndroidKeyStore pour GCM.
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }

    private fun createSoftware() {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()
        val now = Date()
        val certificate = ClientCertificate.build(
            commonName = commonName,
            publicKey = keyPair.public as RSAPublicKey,
            privateKey = keyPair.private,
            notBefore = Date(now.time - DAY_MS),
            notAfter = Calendar.getInstance().apply {
                time = now
                add(Calendar.YEAR, 10)
            }.time,
        )
        val pkcs8 = keyPair.private.encoded
            ?: throw IllegalStateException("clé privée logicielle non encodable")
        try {
            val envelope = IdentityEnvelope.encrypt(
                privateKeyPkcs8 = pkcs8,
                certificateDer = certificate.encoded,
                wrappingKey = wrappingKey(createIfMissing = true),
                aad = IdentityEnvelope.aad(alias),
            )
            val file = softwareFile()
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(envelope)
            if (!tmp.renameTo(file)) {
                file.writeBytes(envelope)
                tmp.delete()
            }
        } finally {
            pkcs8.fill(0)
        }
        softwareCache = SoftwareIdentity(keyPair.private, certificate)
    }

    private fun loadSoftware(): SoftwareIdentity {
        softwareCache?.let { return it }
        val file = softwareFile()
        check(file.exists()) { "identité logicielle du profil introuvable" }
        val (pkcs8, certificateDer) = IdentityEnvelope.decrypt(
            envelope = file.readBytes(),
            wrappingKey = wrappingKey(createIfMissing = false),
            aad = IdentityEnvelope.aad(alias),
        )
        try {
            val privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certificateDer)) as X509Certificate
            val certKey = certificate.publicKey as? RSAPublicKey
                ?: throw IllegalStateException("certificat d'identité sans clé RSA")
            val crtKey = privateKey as? RSAPrivateCrtKey
            if (crtKey != null && crtKey.modulus != certKey.modulus) {
                throw IllegalStateException("clé et certificat d'identité incohérents")
            }
            val loaded = SoftwareIdentity(privateKey, certificate)
            softwareCache = loaded
            return loaded
        } finally {
            pkcs8.fill(0)
        }
    }

    /**
     * Si l'enveloppe v2 existe mais ne se déchiffre plus, la met de côté
     * (jamais d'effacement silencieux) pour permettre une recréation.
     * À n'appeler que pour un profil non appairé. Retourne true si une
     * enveloppe illisible a été mise en quarantaine.
     */
    fun quarantineUnreadableSoftware(): Boolean {
        if (!softwareFile().exists()) return false
        return try {
            loadSoftware()
            false
        } catch (_: Exception) {
            softwareCache = null
            val file = softwareFile()
            val quarantine = File(
                file.parentFile,
                file.name + ".illisible-" + System.currentTimeMillis(),
            )
            file.renameTo(quarantine)
        }
    }

    /** Efface l'identité v1 de secours après un appairage v2 réussi. */
    fun deleteLegacy() {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        try {
            compatCertFile(1).delete()
        } catch (_: Exception) {
        }
    }

    /** Oubli explicite demandé par l'utilisateur : toutes les générations partent. */
    fun delete() {
        deleteLegacy()
        softwareCache = null
        try {
            softwareFile().delete()
        } catch (_: Exception) {
        }
        try {
            compatCertFile(2).delete()
        } catch (_: Exception) {
        }
        if (keyStore.containsAlias(wrappingKeyAlias())) {
            keyStore.deleteEntry(wrappingKeyAlias())
        }
    }

    /** Certificat présenté à la box : v2 = certificat compatible CA+SAN. */
    fun certificate(): X509Certificate = if (version >= 2) {
        loadSoftware().certificate
    } else {
        keyStore.getCertificate(alias) as X509Certificate
    }

    private fun privateKey(): PrivateKey = if (version >= 2) {
        loadSoftware().privateKey
    } else {
        keyStore.getKey(alias, null) as PrivateKey
    }

    fun publicKey(): RSAPublicKey = certificate().publicKey as RSAPublicKey

    private fun compatCertFile(forVersion: Int): File =
        File(File(appContext.filesDir, "identity-certs"), "$alias-v$forVersion-compat.der")

    /**
     * Certificat compatible CA+SAN. En v2, c'est le certificat même de
     * l'identité logicielle. En v1, certificat public signé par la clé
     * AndroidKeyStore existante, persisté pour être présenté à l'identique.
     */
    fun compatCertificate(): X509Certificate {
        if (version >= 2) return loadSoftware().certificate
        val file = compatCertFile(1)
        loadCompatCertificate(file)?.let { return it }
        val now = Date()
        val cert = ClientCertificate.build(
            commonName = commonName,
            publicKey = publicKey(),
            privateKey = privateKey(),
            notBefore = Date(now.time - DAY_MS),
            notAfter = Calendar.getInstance().apply {
                time = now
                add(Calendar.YEAR, 10)
            }.time,
        )
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(cert.encoded)
            if (!tmp.renameTo(file)) {
                file.writeBytes(cert.encoded)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Persistance impossible : utilisable pour cette session.
        }
        return cert
    }

    private fun loadCompatCertificate(file: File): X509Certificate? {
        return try {
            if (!file.exists()) return null
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(file.readBytes())) as X509Certificate
            val certKey = cert.publicKey as? RSAPublicKey ?: return null
            val profileKey = publicKey()
            val now = Date()
            val usable = certKey.modulus == profileKey.modulus &&
                certKey.publicExponent == profileKey.publicExponent &&
                cert.basicConstraints >= 0 &&
                !cert.subjectAlternativeNames.isNullOrEmpty() &&
                cert.notBefore.before(Date(now.time + DAY_MS)) &&
                cert.notAfter.after(now)
            if (usable) cert else null
        } catch (_: Exception) {
            null
        }
    }

    fun certificateFor(kind: ClientCertificateKind): X509Certificate = when (kind) {
        ClientCertificateKind.COMPAT -> compatCertificate()
        ClientCertificateKind.KEYSTORE -> certificate()
    }

    /**
     * KeyManager TLS présentant ce certificat client, et lui seul.
     * Ne répond que si la box demande une clé RSA.
     * [onChoose] reçoit les types demandés pour le journal expurgé.
     */
    fun keyManager(
        certificate: X509Certificate,
        onChoose: ((keyTypes: List<String>, issuersCount: Int, presented: Boolean) -> Unit)? = null,
    ): KeyManager = object : X509KeyManager {
        override fun getClientAliases(
            keyType: String?,
            issuers: Array<out java.security.Principal>?,
        ): Array<String>? =
            if (keyType == null || isRsaKeyType(keyType)) arrayOf(alias) else null

        override fun chooseClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out java.security.Principal>?,
            socket: java.net.Socket?,
        ): String? {
            val requested = keyType?.toList() ?: emptyList()
            val presented = requested.isEmpty() || requested.any { isRsaKeyType(it) }
            try {
                onChoose?.invoke(requested, issuers?.size ?: 0, presented)
            } catch (_: Exception) {
            }
            return if (presented) alias else null
        }

        override fun getServerAliases(
            keyType: String?,
            issuers: Array<out java.security.Principal>?,
        ): Array<String>? = null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out java.security.Principal>?,
            socket: java.net.Socket?,
        ): String? = null

        override fun getCertificateChain(a: String?): Array<X509Certificate>? =
            if (a == alias) arrayOf(certificate) else null

        override fun getPrivateKey(a: String?): PrivateKey? =
            if (a == alias) privateKey() else null
    }

    private fun isRsaKeyType(keyType: String): Boolean {
        val normalized = keyType.uppercase()
        return normalized == "RSA" || normalized.startsWith("RSA_") ||
            normalized.startsWith("RSASSA")
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        /** Empreinte SHA-256 publique d'un certificat (pas un secret). */
        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256")
                .digest(cert.encoded)
                .joinToString("") { "%02X".format(it) }

        /** Résumé public d'un certificat pour le journal, aucun secret. */
        fun publicSummary(cert: X509Certificate, includeSubject: Boolean = true): String {
            val rsaBits = (cert.publicKey as? RSAPublicKey)?.modulus?.bitLength()
            val sanCount = try {
                cert.subjectAlternativeNames?.size ?: 0
            } catch (_: Exception) {
                0
            }
            val years = "${yearOf(cert.notBefore)}→${yearOf(cert.notAfter)}"
            return (if (includeSubject) "sujet=${cert.subjectX500Principal.name}, " else "") +
                "signature=${cert.sigAlgName}, " +
                "CA=${if (cert.basicConstraints >= 0) "oui" else "non"}, " +
                "SAN=$sanCount, validité=$years" +
                (rsaBits?.let { ", RSA $it bits" } ?: "")
        }

        private fun yearOf(date: Date): Int =
            Calendar.getInstance().apply { time = date }.get(Calendar.YEAR)
    }
}
