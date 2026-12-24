package fr.phoenix.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigInteger

class ProtoTest {

    @Test
    fun `varint aller-retour`() {
        for (value in listOf(0L, 1L, 127L, 128L, 300L, 16_384L, 615L, 1_000_000L)) {
            val bytes = Proto.Writer().varint(value).toByteArray()
            assertEquals(value, Proto.Reader(bytes).readVarint())
        }
    }

    @Test
    fun `cadrage aller-retour, deux messages`() {
        val a = Proto.frame(byteArrayOf(1, 2, 3))
        val b = Proto.frame(ByteArray(300) { it.toByte() })
        val input = ByteArrayInputStream(a + b)
        assertArrayEquals(byteArrayOf(1, 2, 3), Proto.readFrame(input))
        assertEquals(300, Proto.readFrame(input)!!.size)
        assertNull(Proto.readFrame(input))
    }

    @Test
    fun `champs inconnus sautes proprement`() {
        val payload = Proto.Writer()
            .intField(1, 42)
            .stringField(7, "inconnu")
            .intField(2, 7)
            .toByteArray()
        val reader = Proto.Reader(payload)
        var seen = mutableListOf<Pair<Int, Long>>()
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            if (wire == 0) seen += field to reader.readVarint() else reader.skip(wire)
        }
        assertEquals(listOf(1 to 42L, 2 to 7L), seen)
    }
}

class PairingSecretTest {

    // Vecteur connu calculé indépendamment (Python hashlib) :
    // module client 010203, exposant 65537, module box 0405,
    // exposant 65537, nonce AABB -> code affiché E7AABB.
    @Test
    fun `secret vecteur connu`() {
        val secret = PairingProtocol.computeSecret(
            clientModulus = BigInteger("010203", 16),
            clientExponent = BigInteger.valueOf(65537),
            serverModulus = BigInteger("0405", 16),
            serverExponent = BigInteger.valueOf(65537),
            rawCode = "E7AABB",
        )
        assertNotNull(secret)
        assertEquals(
            "E7A270AED9A1A0DC3EFBDFF3FB43D38A76E41C919E7782AF7B6C9674990EBED0",
            secret!!.joinToString("") { "%02X".format(it) },
        )
    }

    @Test
    fun `faute de frappe detectee par le controle du code`() {
        // Même nonce, premier octet faux : rejeté avant tout envoi.
        assertNull(
            PairingProtocol.computeSecret(
                BigInteger("010203", 16), BigInteger.valueOf(65537),
                BigInteger("0405", 16), BigInteger.valueOf(65537),
                "00AABB",
            ),
        )
        // Nonce différent : rejeté aussi (contrôle incohérent).
        assertNull(
            PairingProtocol.computeSecret(
                BigInteger("010203", 16), BigInteger.valueOf(65537),
                BigInteger("0405", 16), BigInteger.valueOf(65537),
                "E7AABC",
            ),
        )
    }

    @Test
    fun `code normalise minuscules et espaces`() {
        assertEquals("E7AABB", PairingProtocol.normalizeCode(" e7-aa bb "))
        assertTrue(PairingProtocol.isValidCodeFormat("E7AABB"))
        assertFalse(PairingProtocol.isValidCodeFormat("E7AAB"))
        assertFalse(PairingProtocol.isValidCodeFormat("E7AABG"))
    }

    @Test
    fun `module 2048 bits, controle du premier octet`() {
        // Modules fictifs de 256 octets ; code FF4F2A calculé hors ligne.
        val clientMod = BigInteger(byteArrayOf(0xC1.toByte()) + ByteArray(255) { (it + 1).toByte() })
        val serverMod = BigInteger(byteArrayOf(0x9A.toByte()) + ByteArray(255) { (255 - it).toByte() })
        val secret = PairingProtocol.computeSecret(
            clientMod, BigInteger.valueOf(65537),
            serverMod, BigInteger.valueOf(65537),
            "FF4F2A",
        )
        assertNotNull(secret)
        assertEquals(32, secret!!.size)
        assertEquals(0xFF.toByte(), secret[0])
    }

    @Test
    fun `octets non signes sans octet de signe`() {
        assertArrayEquals(
            byteArrayOf(0x80.toByte(), 0x01),
            PairingProtocol.unsignedBytes(BigInteger("8001", 16)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0x01),
            PairingProtocol.unsignedBytes(BigInteger.valueOf(65537)),
        )
    }
}

class PairingMessagesTest {

    @Test
    fun `demande appairage champs polo`() {
        val payload = PairingProtocol.pairingRequest("Phoenix Remote")
        val reader = Proto.Reader(payload)
        var version = -1L
        var status = -1L
        var service: String? = null
        var client: String? = null
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            when (field) {
                1 -> version = reader.readVarint()
                2 -> status = reader.readVarint()
                10 -> {
                    val inner = Proto.Reader(reader.readBytes())
                    while (true) {
                        val (f, w) = inner.nextField() ?: break
                        when (f) {
                            1 -> service = inner.readString()
                            2 -> client = inner.readString()
                            else -> inner.skip(w)
                        }
                    }
                }
                else -> reader.skip(wire)
            }
        }
        assertEquals(2L, version)
        assertEquals(200L, status)
        assertEquals("atvremote", service)
        assertEquals("Phoenix Remote", client)
    }

    @Test
    fun `decodage reponses box`() {
        val ack = Proto.Writer().intField(1, 2).intField(2, 200)
            .messageField(11) { stringField(1, "Mi Box") }.toByteArray()
        val decoded = PairingProtocol.decode(ack)
        assertTrue(decoded is PairingProtocol.Incoming.RequestAck)
        assertEquals("Mi Box", (decoded as PairingProtocol.Incoming.RequestAck).serverName)

        val secretAck = Proto.Writer().intField(1, 2).intField(2, 200)
            .messageField(41) { bytesField(1, ByteArray(32)) }.toByteArray()
        assertTrue(PairingProtocol.decode(secretAck) is PairingProtocol.Incoming.SecretAck)

        val bad = Proto.Writer().intField(1, 2).intField(2, 402).toByteArray()
        val err = PairingProtocol.decode(bad)
        assertTrue(err is PairingProtocol.Incoming.Error)
        assertEquals(402, (err as PairingProtocol.Incoming.Error).status)
    }
}

class RemoteMessagesTest {

    @Test
    fun `touche injectee champ 10 direction SHORT`() {
        val payload = RemoteProtocol.keyInject(RemoteKey.HOME.keyCode)
        val reader = Proto.Reader(payload)
        val (field, _) = reader.nextField()!!
        assertEquals(10, field)
        val inner = Proto.Reader(reader.readBytes())
        var keyCode = -1L
        var direction = -1L
        while (true) {
            val (f, w) = inner.nextField() ?: break
            when (f) {
                1 -> keyCode = inner.readVarint()
                2 -> direction = inner.readVarint()
                else -> inner.skip(w)
            }
        }
        assertEquals(3L, keyCode) // KEYCODE_HOME
        assertEquals(3L, direction) // SHORT
    }

    @Test
    fun `codes touches Android standards`() {
        assertEquals(19, RemoteKey.UP.keyCode)
        assertEquals(20, RemoteKey.DOWN.keyCode)
        assertEquals(21, RemoteKey.LEFT.keyCode)
        assertEquals(22, RemoteKey.RIGHT.keyCode)
        assertEquals(23, RemoteKey.OK.keyCode)
        assertEquals(4, RemoteKey.BACK.keyCode)
        assertEquals(3, RemoteKey.HOME.keyCode)
        assertEquals(82, RemoteKey.MENU.keyCode)
        assertEquals(85, RemoteKey.PLAY_PAUSE.keyCode)
        assertEquals(24, RemoteKey.VOLUME_UP.keyCode)
        assertEquals(25, RemoteKey.VOLUME_DOWN.keyCode)
    }

    @Test
    fun `configure demande 615 et ping aller-retour`() {
        val configure = RemoteProtocol.configure("Téléphone Android", "Fabricant", "fr.phoenix.remote", "0.1.1")
        val reader = Proto.Reader(configure)
        val (field, _) = reader.nextField()!!
        assertEquals(1, field)
        val inner = Proto.Reader(reader.readBytes())
        var code1 = -1L
        while (true) {
            val (f, w) = inner.nextField() ?: break
            if (f == 1) code1 = inner.readVarint() else inner.skip(w)
        }
        assertEquals(615L, code1)

        // Ping entrant champ 8 -> réponse champ 9, même valeur.
        val ping = Proto.Writer().messageField(8) { intField(1, 12345) }.toByteArray()
        val decoded = RemoteProtocol.decode(ping)
        assertTrue(decoded is RemoteProtocol.Incoming.PingRequest)
        assertEquals(12345L, (decoded as RemoteProtocol.Incoming.PingRequest).value)

        val pongReader = Proto.Reader(RemoteProtocol.pingResponse(12345))
        val (pongField, _) = pongReader.nextField()!!
        assertEquals(9, pongField)
    }

    @Test
    fun `configure box decodee`() {
        val payload = Proto.Writer().messageField(1) {
            intField(1, 639)
            messageField(2) {
                stringField(1, "MiTV")
                stringField(2, "Fabricant")
            }
        }.toByteArray()
        val decoded = RemoteProtocol.decode(payload)
        assertTrue(decoded is RemoteProtocol.Incoming.Configure)
        decoded as RemoteProtocol.Incoming.Configure
        assertEquals(639, decoded.features)
        assertEquals("MiTV", decoded.model)
    }
}

class ProfileTest {

    @Test
    fun `profil aller-retour sans aucun secret`() {
        val profile = BoxProfile(
            host = "192.168.1.42",
            paired = true,
            serverFingerprint = "ABCD",
            serverName = "Mi Box",
        )
        val map = profile.serialize()
        // Aucun champ ne doit ressembler à un secret.
        for (key in map.keys) {
            assertFalse(key.lowercase().contains("secret"))
            assertFalse(key.lowercase().contains("key"))
            assertFalse(key.lowercase().contains("password"))
            assertFalse(key.lowercase().contains("code"))
        }
        assertEquals(profile, BoxProfile.deserialize(map))
    }

    @Test
    fun `alias identite par profil`() {
        assertEquals("phoenix-remote-box-principale", BoxProfile().keyAlias)
    }

    @Test
    fun `ancien profil appaire conserve son identifiant et son alias`() {
        // Un profil déjà appairé et sérialisé garde son id d'origine :
        // le nettoyage public des valeurs par défaut ne doit jamais
        // changer l'alias d'identité d'une installation existante.
        val legacy = BoxProfile.deserialize(
            mapOf(
                "id" to "ancien-profil",
                "displayName" to "Ancienne box",
                "paired" to "true",
                "identityVersion" to "2",
            ),
        )
        assertEquals("ancien-profil", legacy.id)
        assertEquals("phoenix-remote-ancien-profil", legacy.keyAlias)
        assertTrue(legacy.paired)
    }
}

class ControlReliabilityTest {

    private fun outerField(payload: ByteArray): Int =
        Proto.Reader(payload).nextField()!!.first

    @Test
    fun `encodage exact touche Bas SHORT`() {
        // Cadrage + champ 10 + key_code 20 + direction 3, octet pour octet.
        assertArrayEquals(
            byteArrayOf(0x06, 0x52, 0x04, 0x08, 0x14, 0x10, 0x03),
            Proto.frame(RemoteProtocol.keyInject(RemoteKey.DOWN.keyCode)),
        )
        for (key in RemoteKey.entries) {
            assertEquals(10, outerField(RemoteProtocol.keyInject(key.keyCode)))
        }
    }

    @Test
    fun `sequence configure set_active ping touche`() {
        val sequence = listOf(
            RemoteProtocol.configure("Téléphone Android", "Fabricant", "fr.phoenix.remote", "0.1.3"),
            RemoteProtocol.setActive(RemoteProtocol.negotiate(639)),
            RemoteProtocol.pingResponse(4242),
            RemoteProtocol.keyInject(RemoteKey.DOWN.keyCode),
        )
        assertEquals(listOf(1, 2, 9, 10), sequence.map(::outerField))
        assertEquals(615, RemoteProtocol.negotiate(639))
        assertEquals(615, RemoteProtocol.negotiate(0))
        // Flux simulé : les quatre messages encadrés se relisent dans l'ordre.
        val stream = java.io.ByteArrayInputStream(
            sequence.fold(ByteArray(0)) { acc, msg -> acc + Proto.frame(msg) },
        )
        val reread = generateSequence { Proto.readFrame(stream) }.toList()
        assertEquals(sequence.size, reread.size)
        sequence.zip(reread).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test
    fun `ping val1 val2 et reponse meme valeur`() {
        val ping = Proto.Writer().messageField(8) {
            intField(1, 777); intField(2, 3)
        }.toByteArray()
        val decoded = RemoteProtocol.decode(ping) as RemoteProtocol.Incoming.PingRequest
        assertEquals(777L, decoded.value)
        assertEquals(3L, decoded.value2)
        assertEquals(9, outerField(RemoteProtocol.pingResponse(decoded.value)))
    }

    @Test
    fun `message inconnu et remote_error sans fermeture`() {
        val unknown = Proto.Writer().messageField(77) { intField(1, 1) }.toByteArray()
        val decodedUnknown = RemoteProtocol.decode(unknown)
        assertTrue(decodedUnknown is RemoteProtocol.Incoming.Unknown)
        assertEquals(listOf(77), (decodedUnknown as RemoteProtocol.Incoming.Unknown).fields)

        val error = Proto.Writer().messageField(3) {
            intField(1, 1)
            messageField(2) { messageField(10) { intField(1, 20); intField(2, 3) } }
        }.toByteArray()
        val decodedError = RemoteProtocol.decode(error)
        assertTrue(decodedError is RemoteProtocol.Incoming.RemoteError)
        decodedError as RemoteProtocol.Incoming.RemoteError
        assertEquals(true, decodedError.value)
        assertEquals(listOf(10), decodedError.nestedFields)
    }

    @Test
    fun `volume et application premier plan champs proto exacts`() {
        val volume = Proto.Writer().messageField(50) {
            intField(1, 17); intField(2, 9); stringField(3, "BOX-SALON")
            intField(6, 15); intField(7, 12); intField(8, 0)
        }.toByteArray()
        val decodedVolume = RemoteProtocol.decode(volume) as RemoteProtocol.Incoming.VolumeLevel
        assertEquals(12, decodedVolume.level)
        assertEquals(15, decodedVolume.max)
        assertEquals(false, decodedVolume.muted)

        val ime = Proto.Writer().messageField(20) {
            messageField(1) {
                intField(1, 5)
                stringField(12, "fr.phoenixflix.tv")
            }
            messageField(2) { intField(1, 0) }
        }.toByteArray()
        val decodedApp = RemoteProtocol.decode(ime) as RemoteProtocol.Incoming.CurrentApp
        assertEquals("fr.phoenixflix.tv", decodedApp.packageName)
    }

    @Test
    fun `app link PhoenixFlix TV champ 90 sans secret`() {
        assertEquals("fr.phoenixflix.tv", RemoteProtocol.PHOENIXFLIX_TV_PACKAGE)
        assertEquals(
            "market://launch?id=fr.phoenixflix.tv",
            RemoteProtocol.PHOENIXFLIX_TV_APP_LINK,
        )
        val payload = RemoteProtocol.appLinkLaunch(RemoteProtocol.PHOENIXFLIX_TV_APP_LINK)
        val reader = Proto.Reader(payload)
        val (field, _) = reader.nextField()!!
        assertEquals(90, field)
        val inner = Proto.Reader(reader.readBytes())
        val (innerField, _) = inner.nextField()!!
        assertEquals(1, innerField)
        assertEquals(
            "market://launch?id=fr.phoenixflix.tv",
            inner.readString(),
        )
    }

    @Test
    fun `file touches bornees envoi unique expiration abandonnee`() {
        val queue = PendingKeyQueue(capacity = 2, ttlMs = 10_000)
        assertTrue(queue.offer(RemoteKey.DOWN, 1_000))
        assertTrue(queue.offer(RemoteKey.OK, 2_000))
        assertFalse(queue.offer(RemoteKey.HOME, 3_000)) // pleine : abandonnée
        val drained = queue.drain(4_000)
        assertEquals(listOf(RemoteKey.DOWN, RemoteKey.OK), drained.keys)
        assertEquals(0, drained.expired)
        // Envoi unique : un second drain ne rejoue rien.
        assertEquals(emptyList<RemoteKey>(), queue.drain(4_000).keys)

        assertTrue(queue.offer(RemoteKey.BACK, 0))
        val expired = queue.drain(20_000)
        assertEquals(emptyList<RemoteKey>(), expired.keys)
        assertEquals(1, expired.expired)
    }

    @Test
    fun `profil appaire conserve apres aller retour`() {
        val paired = BoxProfile(
            host = "192.168.1.42",
            paired = true,
            serverFingerprint = "ABCD",
            serverName = "BOX-SALON",
            tlsVariant = "compat-tls12-ecdhe-rsa",
            identityVersion = 2,
        )
        assertEquals(paired, BoxProfile.deserialize(paired.serialize()))
        assertEquals(
            IdentityMigration.Decision.USE_SOFTWARE_V2,
            IdentityMigration.decide(paired = true, profileIdentityVersion = 2),
        )
    }
}
