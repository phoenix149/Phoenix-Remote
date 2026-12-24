package fr.phoenix.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Date

class ClientCertificateTest {

    @Test
    fun `certificat compatible CA et SAN, meme cle, signature valide`() {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048)
        }.generateKeyPair()
        val now = System.currentTimeMillis()
        val cert = ClientCertificate.build(
            commonName = "Phoenix Remote box-principale",
            publicKey = keyPair.public as RSAPublicKey,
            privateKey = keyPair.private,
            notBefore = Date(now - 86_400_000),
            notAfter = Date(now + 365L * 86_400_000),
            serial = BigInteger.valueOf(42),
        )
        assertEquals("SHA256withRSA", cert.sigAlgName)
        assertTrue(cert.subjectX500Principal.name.contains("Phoenix Remote box-principale"))
        assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
        assertTrue("basicConstraints CA:TRUE attendu", cert.basicConstraints >= 0)
        val sans = cert.subjectAlternativeNames
        assertNotNull(sans)
        assertTrue(sans!!.any { it[1] == ClientCertificate.SAN_DNS })
        val certKey = cert.publicKey as RSAPublicKey
        val originalKey = keyPair.public as RSAPublicKey
        assertEquals(originalKey.modulus, certKey.modulus)
        assertEquals(originalKey.publicExponent, certKey.publicExponent)
        // La signature auto-signée doit vérifier avec la clé publique.
        cert.verify(cert.publicKey)
        cert.checkValidity(Date(now))
        val keyUsage = cert.keyUsage
        assertNotNull(keyUsage)
        assertTrue(keyUsage!![0]) // digitalSignature
        assertTrue(keyUsage[2]) // keyEncipherment
        assertTrue(keyUsage[5]) // keyCertSign
    }
}

class TlsCompatTest {

    @Test
    fun `variantes bornees, ordre compatible box ancienne d'abord`() {
        val variants = TlsCompat.PAIRING_VARIANTS
        assertEquals(3, variants.size)
        assertEquals(variants.size, variants.map { it.id }.toSet().size)
        val first = variants.first()
        assertEquals("compat-tls12-ecdhe-rsa", first.id)
        assertEquals(listOf("TLSv1.2"), first.protocols)
        assertEquals(ClientCertificateKind.COMPAT, first.certificateKind)
        assertTrue(first.cipherSuites!!.all { it.startsWith("TLS_ECDHE_RSA_") })
        // Jamais sous TLS 1.2, jamais de suite statique RSA.
        for (variant in variants) {
            assertTrue(variant.protocols.all { it == "TLSv1.2" || it == "TLSv1.3" })
            assertTrue(
                variant.cipherSuites?.none { it.startsWith("TLS_RSA_") } ?: true,
            )
        }
    }

    @Test
    fun `variante memorisee essayee en premier sans doublon`() {
        val ordered = TlsCompat.orderedVariants("compat-tls13-tls12-defaut")
        assertEquals("compat-tls13-tls12-defaut", ordered.first().id)
        assertEquals(TlsCompat.PAIRING_VARIANTS.size, ordered.size)
        assertEquals(ordered.size, ordered.map { it.id }.toSet().size)
        assertEquals(
            TlsCompat.PAIRING_VARIANTS,
            TlsCompat.orderedVariants("variante-inconnue"),
        )
        assertEquals(TlsCompat.PAIRING_VARIANTS, TlsCompat.orderedVariants(null))
    }

    @Test
    fun `protocoles et suites filtres par le support du telephone`() {
        val variant = TlsCompat.PAIRING_VARIANTS.first()
        assertEquals(
            listOf("TLSv1.2"),
            TlsCompat.supportedProtocols(variant, arrayOf("TLSv1.3", "TLSv1.2")),
        )
        assertEquals(
            listOf("TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256"),
            TlsCompat.supportedSuites(
                variant,
                arrayOf(
                    "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
                    "TLS_AES_128_GCM_SHA256",
                ),
            ),
        )
    }

    @Test
    fun `resume erreur exact mais expurge`() {
        val cause = java.io.IOException(
            "read failed for 192.168.1.42, token ABCDEF0123456789ABCDEF0123456789",
        )
        val error = javax.net.ssl.SSLHandshakeException(
            "Handshake failed, fatal alert: handshake_failure",
        ).apply { initCause(cause) }
        val summary = TlsCompat.errorSummary(error)
        assertTrue(summary.contains("SSLHandshakeException"))
        assertTrue(summary.contains("handshake_failure"))
        assertTrue(summary.contains("IOException"))
        assertFalse(summary.contains("192.168.1.42"))
        assertFalse(summary.contains("ABCDEF0123456789ABCDEF0123456789"))
    }
}

class DiscoveryLogicTest {

    @Test
    fun `doublons deux box resolus une seule fois`() {
        val deduper = ServiceDeduper()
        assertTrue(deduper.shouldResolve("BOX-SALON|_androidtvremote2._tcp"))
        assertTrue(deduper.shouldResolve("BOX-CHAMBRE|_androidtvremote2._tcp"))
        assertFalse(deduper.shouldResolve("BOX-SALON|_androidtvremote2._tcp"))
        assertFalse(deduper.shouldResolve("BOX-CHAMBRE|_androidtvremote2._tcp"))
        assertEquals(2, deduper.size())
    }

    @Test
    fun `service perdu avant resolution peut revenir`() {
        val deduper = ServiceDeduper()
        assertTrue(deduper.shouldResolve("BOX-CHAMBRE|_androidtvremote2._tcp"))
        deduper.lost("BOX-CHAMBRE|_androidtvremote2._tcp", wasResolved = false)
        assertTrue(deduper.shouldResolve("BOX-CHAMBRE|_androidtvremote2._tcp"))
        deduper.lost("BOX-CHAMBRE|_androidtvremote2._tcp", wasResolved = true)
        assertFalse(deduper.shouldResolve("BOX-CHAMBRE|_androidtvremote2._tcp"))
    }
}

class ProfileTlsVariantTest {

    @Test
    fun `variante TLS memorisee dans le profil sans secret`() {
        val profile = BoxProfile(
            host = "192.168.1.42",
            paired = true,
            serverFingerprint = "ABCD",
            serverName = "Mi Box",
            tlsVariant = "compat-tls12-ecdhe-rsa",
        )
        assertEquals(profile, BoxProfile.deserialize(profile.serialize()))
    }
}


class IdentityMigrationTest {

    @Test
    fun `profil non appaire v1 migre en v2`() {
        assertEquals(
            IdentityMigration.Decision.MIGRATE_TO_SOFTWARE_V2,
            IdentityMigration.decide(paired = false, profileIdentityVersion = 1),
        )
    }

    @Test
    fun `profil appaire v1 ne migre jamais silencieusement`() {
        assertEquals(
            IdentityMigration.Decision.KEEP_LEGACY_PAIRED,
            IdentityMigration.decide(paired = true, profileIdentityVersion = 1),
        )
    }

    @Test
    fun `profil v2 reste en v2 appaire ou non`() {
        assertEquals(
            IdentityMigration.Decision.USE_SOFTWARE_V2,
            IdentityMigration.decide(paired = true, profileIdentityVersion = 2),
        )
        assertEquals(
            IdentityMigration.Decision.USE_SOFTWARE_V2,
            IdentityMigration.decide(paired = false, profileIdentityVersion = 2),
        )
    }

    @Test
    fun `generation identite persistee dans le profil sans secret`() {
        val profile = BoxProfile(paired = false, identityVersion = 2)
        assertEquals(profile, BoxProfile.deserialize(profile.serialize()))
        // Ancien profil 0.1.1 sans le champ : v1 par défaut.
        assertEquals(1, BoxProfile.deserialize(mapOf("id" to "ancien-profil")).identityVersion)
        assertFalse(profile.serialize().keys.any {
            it.contains("key", ignoreCase = true) || it.contains("secret", ignoreCase = true)
        })
    }
}

class IdentityEnvelopeTest {

    private fun wrappingKey(): javax.crypto.SecretKey =
        javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `enveloppe chiffree aller retour sans secret en clair`() {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048)
        }.generateKeyPair()
        val pkcs8 = keyPair.private.encoded
        val certDer = byteArrayOf(1, 2, 3, 4, 5)
        val key = wrappingKey()
        val aad = IdentityEnvelope.aad("phoenix-remote-box-principale")
        val envelope = IdentityEnvelope.encrypt(pkcs8, certDer, key, aad)
        // Aucun morceau significatif du PKCS#8 en clair dans l'enveloppe.
        val probe = pkcs8.copyOfRange(16, 48)
        assertFalse(containsSubarray(envelope, probe))
        val (decodedPkcs8, decodedCert) = IdentityEnvelope.decrypt(envelope, key, aad)
        assertTrue(pkcs8.contentEquals(decodedPkcs8))
        assertTrue(certDer.contentEquals(decodedCert))
    }

    @Test
    fun `enveloppe refusee si aad autre profil ou alteration`() {
        val key = wrappingKey()
        val aad = IdentityEnvelope.aad("profil-a")
        val envelope = IdentityEnvelope.encrypt(
            byteArrayOf(9, 9, 9), byteArrayOf(7), key, aad,
        )
        try {
            IdentityEnvelope.decrypt(envelope, key, IdentityEnvelope.aad("profil-b"))
            org.junit.Assert.fail("AAD d'un autre profil acceptée")
        } catch (_: Exception) {
            // attendu : authentification GCM refusée
        }
        val altered = envelope.copyOf()
        altered[altered.lastIndex] = (altered[altered.lastIndex].toInt() xor 1).toByte()
        try {
            IdentityEnvelope.decrypt(altered, key, aad)
            org.junit.Assert.fail("enveloppe altérée acceptée")
        } catch (_: Exception) {
            // attendu
        }
    }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}

class ShortUserErrorTest {

    @Test
    fun `erreur RSA Conscrypt resumee court pour ecran`() {
        val detail = "SSLHandshakeException: Read error: Failure in SSL library " +
            "error:04000044:RSA routines:OPENSSL_internal:internal error " +
            "(external/conscrypt/native_crypto.cc:689)"
        val short = TlsCompat.shortUserError("Appairage", detail)
        assertTrue(short.length < 160)
        assertFalse(short.contains("04000044"))
        assertFalse(short.contains("conscrypt", ignoreCase = true))
        assertTrue(short.contains("Journal"))
    }
}
