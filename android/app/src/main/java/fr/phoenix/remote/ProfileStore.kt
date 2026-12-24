package fr.phoenix.remote

import android.content.Context

/**
 * Profil d'une box. Ne contient AUCUN secret : l'identité vit dans
 * l'AndroidKeyStore (voir Identity), ici on ne garde que l'adresse,
 * le nom et l'empreinte publique du certificat de la box apprise
 * pendant l'appairage, pour vérifier qu'on reparle bien à la même box.
 */
data class BoxProfile(
    val id: String = "box-principale",
    val displayName: String = "Ma box Android TV",
    val host: String? = null,
    val paired: Boolean = false,
    val serverFingerprint: String? = null,
    val serverName: String? = null,
    /** Variante TLS qui a réussi l'appairage, réutilisée en contrôle. */
    val tlsVariant: String? = null,
    /**
     * Génération d'identité TLS : 1 = AndroidKeyStore 0.1.0/0.1.1,
     * 2 = logicielle chiffrée 0.1.2. Un profil appairé ne migre jamais
     * silencieusement (voir IdentityMigration).
     */
    val identityVersion: Int = 1,
) {
    val keyAlias: String get() = "phoenix-remote-$id"

    /** Sérialisation simple, sans aucun champ secret par construction. */
    fun serialize(): Map<String, String> = buildMap {
        put("id", id)
        put("displayName", displayName)
        host?.let { put("host", it) }
        put("paired", paired.toString())
        serverFingerprint?.let { put("serverFingerprint", it) }
        serverName?.let { put("serverName", it) }
        tlsVariant?.let { put("tlsVariant", it) }
        put("identityVersion", identityVersion.toString())
    }

    companion object {
        fun deserialize(map: Map<String, String>): BoxProfile = BoxProfile(
            id = map["id"] ?: "box-principale",
            displayName = map["displayName"] ?: "Ma box Android TV",
            host = map["host"],
            paired = map["paired"] == "true",
            serverFingerprint = map["serverFingerprint"],
            serverName = map["serverName"],
            tlsVariant = map["tlsVariant"],
            identityVersion = map["identityVersion"]?.toIntOrNull() ?: 1,
        )
    }
}

class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("phoenix-remote-profile", Context.MODE_PRIVATE)

    fun load(): BoxProfile {
        val map = prefs.all.mapValues { it.value.toString() }
        return if (map.isEmpty()) BoxProfile() else BoxProfile.deserialize(map)
    }

    fun save(profile: BoxProfile) {
        prefs.edit().apply {
            clear()
            profile.serialize().forEach { (k, v) -> putString(k, v) }
            apply()
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
