package fr.phoenix.remote

/**
 * Protocole de contrôle Android TV Remote v2 (port 6466), après appairage.
 *
 * Schéma remotemessage.proto (reverse-engineered, documenté par la
 * bibliothèque androidtvremote2, Apache-2.0). Implémentation originale.
 *
 * Déroulement : la box parle en premier (remote_configure avec ses
 * fonctionnalités), le client répond son remote_configure, la box envoie
 * remote_set_active, le client répond remote_set_active avec les
 * fonctionnalités négociées, puis les touches peuvent partir.
 * La box envoie des remote_ping_request périodiques : répondre
 * remote_ping_response avec la même valeur, sinon elle coupe.
 */
object RemoteProtocol {
    const val PORT = 6466

    // Fonctionnalités demandées par le client (bitmask code1).
    // PING=1, KEY=2, IME=4, POWER=32, VOLUME=64, APP_LINK=512 -> 615,
    // même demande que la bibliothèque de référence.
    const val FEATURES_REQUESTED = 615

    const val DIRECTION_START_LONG = 1
    const val DIRECTION_END_LONG = 2
    const val DIRECTION_SHORT = 3

    sealed interface Incoming {
        data class Configure(val features: Int, val model: String?, val vendor: String?) : Incoming
        data class SetActive(val active: Int) : Incoming
        data class PingRequest(val value: Long, val value2: Long = 0) : Incoming
        data class RemoteError(val value: Boolean?, val nestedFields: List<Int>) : Incoming
        data class Start(val started: Boolean) : Incoming
        data class VolumeLevel(val level: Int?, val max: Int?, val muted: Boolean?) : Incoming
        data class CurrentApp(val packageName: String?) : Incoming
        data class Unknown(val fields: List<Int>) : Incoming
    }

    fun configure(model: String, vendor: String, packageName: String, appVersion: String): ByteArray =
        Proto.Writer().messageField(1) {
            intField(1, FEATURES_REQUESTED.toLong())
            messageField(2) { // device_info
                stringField(1, model)
                stringField(2, vendor)
                intField(3, 1)
                stringField(4, "1")
                stringField(5, packageName)
                stringField(6, appVersion)
            }
        }.toByteArray()

    /** Intersection demande client / fonctionnalités annoncées par la box. */
    fun negotiate(boxFeatures: Int): Int =
        if (boxFeatures == 0) FEATURES_REQUESTED else FEATURES_REQUESTED and boxFeatures

    fun setActive(features: Int): ByteArray =
        Proto.Writer().messageField(2) {
            intField(1, features.toLong())
        }.toByteArray()

    fun pingResponse(value: Long): ByteArray =
        Proto.Writer().messageField(9) {
            intField(1, value)
        }.toByteArray()

    // PhoenixFlix TV installé sur la box (package vérifié dans le projet
    // PhoenixFlix TV). Aucun deep link propre n'est déclaré dans son
    // manifeste : le mécanisme documenté du protocole transforme un
    // package nu en market://launch?id=<package>, résolu par la box.
    // Aucune source, aucun secret dans ce lien.
    const val PHOENIXFLIX_TV_PACKAGE = "fr.phoenixflix.tv"
    const val PHOENIXFLIX_TV_APP_LINK = "market://launch?id=$PHOENIXFLIX_TV_PACKAGE"

    /** remote_app_link_launch_request = champ 90 { app_link = 1 }. */
    fun appLinkLaunch(appLink: String): ByteArray =
        Proto.Writer().messageField(90) {
            stringField(1, appLink)
        }.toByteArray()

    fun keyInject(keyCode: Int, direction: Int = DIRECTION_SHORT): ByteArray =
        Proto.Writer().messageField(10) {
            intField(1, keyCode.toLong())
            intField(2, direction.toLong())
        }.toByteArray()

    fun decode(payload: ByteArray): Incoming {
        val reader = Proto.Reader(payload)
        var result: Incoming? = null
        val fields = mutableListOf<Int>()
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            fields += field
            when (field) {
                1 -> result = decodeConfigure(reader.readBytes())
                2 -> {
                    val inner = Proto.Reader(reader.readBytes())
                    var active = 0
                    while (true) {
                        val (f, w) = inner.nextField() ?: break
                        if (f == 1 && w == 0) active = inner.readVarint().toInt() else inner.skip(w)
                    }
                    result = Incoming.SetActive(active)
                }
                3 -> result = decodeRemoteError(reader.readBytes())
                8 -> {
                    val inner = Proto.Reader(reader.readBytes())
                    var value = 0L
                    var value2 = 0L
                    while (true) {
                        val (f, w) = inner.nextField() ?: break
                        when {
                            f == 1 && w == 0 -> value = inner.readVarint()
                            f == 2 && w == 0 -> value2 = inner.readVarint()
                            else -> inner.skip(w)
                        }
                    }
                    result = Incoming.PingRequest(value, value2)
                }
                20 -> result = Incoming.CurrentApp(decodeCurrentApp(reader.readBytes()))
                40 -> {
                    val inner = Proto.Reader(reader.readBytes())
                    var started = false
                    while (true) {
                        val (f, w) = inner.nextField() ?: break
                        if (f == 1 && w == 0) started = inner.readVarint() != 0L else inner.skip(w)
                    }
                    result = Incoming.Start(started)
                }
                50 -> result = decodeVolume(reader.readBytes())
                else -> reader.skip(wire)
            }
        }
        return result ?: Incoming.Unknown(fields)
    }

    private fun decodeConfigure(bytes: ByteArray): Incoming.Configure {
        val reader = Proto.Reader(bytes)
        var features = 0
        var model: String? = null
        var vendor: String? = null
        while (true) {
            val (f, w) = reader.nextField() ?: break
            when {
                f == 1 && w == 0 -> features = reader.readVarint().toInt()
                f == 2 && w == 2 -> {
                    val info = Proto.Reader(reader.readBytes())
                    while (true) {
                        val (df, dw) = info.nextField() ?: break
                        when {
                            df == 1 && dw == 2 -> model = info.readString()
                            df == 2 && dw == 2 -> vendor = info.readString()
                            else -> info.skip(dw)
                        }
                    }
                }
                else -> reader.skip(w)
            }
        }
        return Incoming.Configure(features, model, vendor)
    }

    private fun decodeCurrentApp(bytes: ByteArray): String? {
        // remotemessage.proto : remote_ime_key_inject {
        //   app_info = 1 { app_package = 12 } ; text_field_status = 2 }
        // La 0.1.2 lisait les champs 2 puis 1 : d'où les « ? » au journal.
        // Repli prudent sur l'ancien couple de champs si une box varie.
        val reader = Proto.Reader(bytes)
        var pkg: String? = null
        while (true) {
            val (f, w) = reader.nextField() ?: break
            if ((f == 1 || f == 2) && w == 2) {
                val info = Proto.Reader(reader.readBytes())
                while (true) {
                    val (af, aw) = info.nextField() ?: break
                    when {
                        af == 12 && aw == 2 -> pkg = info.readString()
                        af == 1 && aw == 2 && pkg == null -> {
                            // Ne pas confondre un compteur emballé : seul un
                            // texte ressemblant à un package est retenu.
                            val candidate = info.readString()
                            if (candidate.contains('.')) pkg = candidate
                        }
                        else -> info.skip(aw)
                    }
                }
            } else {
                reader.skip(w)
            }
        }
        return pkg
    }

    private fun decodeRemoteError(bytes: ByteArray): Incoming.RemoteError {
        // remote_error { value = 1 ; message = 2 (RemoteMessage imbriqué) }
        val reader = Proto.Reader(bytes)
        var value: Boolean? = null
        val nested = mutableListOf<Int>()
        while (true) {
            val (f, w) = reader.nextField() ?: break
            when {
                f == 1 && w == 0 -> value = reader.readVarint() != 0L
                f == 2 && w == 2 -> {
                    val inner = Proto.Reader(reader.readBytes())
                    while (true) {
                        val (nf, nw) = inner.nextField() ?: break
                        nested += nf
                        inner.skip(nw)
                    }
                }
                else -> reader.skip(w)
            }
        }
        return Incoming.RemoteError(value, nested)
    }

    private fun decodeVolume(bytes: ByteArray): Incoming.VolumeLevel {
        // remotemessage.proto : volume_max = 6, volume_level = 7,
        // volume_muted = 8. La 0.1.2 inversait niveau et maximum.
        // En proto3, un champ à zéro peut être absent : défaut 0/false.
        val reader = Proto.Reader(bytes)
        var level: Int? = null
        var max: Int? = null
        var muted: Boolean? = null
        while (true) {
            val (f, w) = reader.nextField() ?: break
            when {
                f == 6 && w == 0 -> max = reader.readVarint().toInt()
                f == 7 && w == 0 -> level = reader.readVarint().toInt()
                f == 8 && w == 0 -> muted = reader.readVarint() != 0L
                else -> reader.skip(w)
            }
        }
        return Incoming.VolumeLevel(level ?: 0, max ?: 0, muted ?: false)
    }
}

/** Touches envoyées par Phoenix Remote : codes Android KeyEvent standards. */
enum class RemoteKey(val keyCode: Int, val label: String) {
    UP(19, "Haut"),
    DOWN(20, "Bas"),
    LEFT(21, "Gauche"),
    RIGHT(22, "Droite"),
    OK(23, "OK"),
    BACK(4, "Retour"),
    HOME(3, "Accueil"),
    MENU(82, "Menu"),
    PLAY_PAUSE(85, "Lecture/Pause"),
    VOLUME_UP(24, "Volume +"),
    VOLUME_DOWN(25, "Volume −"),
    MUTE(164, "Muet"),
    POWER(26, "Veille"),
    REWIND(89, "Retour rapide"),
    FAST_FORWARD(90, "Avance rapide"),
    CHANNEL_UP(166, "Chaîne +"),
    CHANNEL_DOWN(167, "Chaîne −"),
}
