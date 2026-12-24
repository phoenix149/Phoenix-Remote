package fr.phoenix.remote

/** Certificat client présenté pendant une tentative TLS. */
enum class ClientCertificateKind(val label: String) {
    COMPAT("compatible CA+SAN, même clé"),
    KEYSTORE("AndroidKeyStore par défaut"),
}

/**
 * Variante de handshake bornée et journalisée. Aucune variante ne
 * descend sous TLS 1.2 et SNI/ALPN sont toujours désactivés : la box
 * est jointe par adresse locale et le service Android TV Remote
 * n'attend ni nom SNI ni protocole ALPN. Depuis la 0.1.2, l'identité
 * logicielle chiffrée sait aussi déchiffrer : la variante « suites par
 * défaut » laisse donc la box ancienne choisir une suite statique RSA
 * si c'est tout ce qu'elle sait faire, sans jamais descendre sous
 * TLS 1.2.
 */
data class TlsVariant(
    val id: String,
    val protocols: List<String>,
    val cipherSuites: List<String>?,
    val certificateKind: ClientCertificateKind,
) {
    val label: String
        get() = "$id [${protocols.joinToString("+")}, " +
            (cipherSuites?.joinToString(",") ?: "suites par défaut") +
            ", certificat ${certificateKind.label}, SNI/ALPN désactivés]"
}

object TlsCompat {

    /**
     * Suites ECDHE_RSA classiques : signature RSA PKCS#1 côté client,
     * compatible avec une clé AndroidKeyStore limitée à la signature et
     * avec les piles TLS anciennes (Android TV 9 et avant).
     */
    val ECDHE_RSA_SUITES = listOf(
        "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA384",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
    )

    /**
     * Ordre borné des tentatives d'appairage, trois maximum depuis la
     * 0.1.2 (les cinq variantes 0.1.1 échouaient toutes à l'identique
     * sur l'identité AndroidKeyStore limitée). On commence par la
     * combinaison la plus compatible avec une box ancienne
     * (certificat CA+SAN, TLS 1.2 seul, ECDHE_RSA), puis suites par
     * défaut TLS 1.2, puis TLS 1.3+1.2. Arrêt dès qu'un handshake passe.
     */
    val PAIRING_VARIANTS: List<TlsVariant> = listOf(
        TlsVariant(
            id = "compat-tls12-ecdhe-rsa",
            protocols = listOf("TLSv1.2"),
            cipherSuites = ECDHE_RSA_SUITES,
            certificateKind = ClientCertificateKind.COMPAT,
        ),
        TlsVariant(
            id = "compat-tls12-defaut",
            protocols = listOf("TLSv1.2"),
            cipherSuites = null,
            certificateKind = ClientCertificateKind.COMPAT,
        ),
        TlsVariant(
            id = "compat-tls13-tls12-defaut",
            protocols = listOf("TLSv1.3", "TLSv1.2"),
            cipherSuites = null,
            certificateKind = ClientCertificateKind.COMPAT,
        ),
    )

    /** Variante mémorisée d'abord, puis les autres, sans doublon. */
    fun orderedVariants(preferredId: String?): List<TlsVariant> {
        val preferred = PAIRING_VARIANTS.firstOrNull { it.id == preferredId }
            ?: return PAIRING_VARIANTS
        return listOf(preferred) + PAIRING_VARIANTS.filter { it.id != preferred.id }
    }

    fun supportedProtocols(variant: TlsVariant, supported: Array<String>): List<String> =
        variant.protocols.filter { it in supported }

    fun supportedSuites(variant: TlsVariant, supported: Array<String>): List<String>? =
        variant.cipherSuites?.filter { it in supported }

    private val IPV4 = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
    private val LONG_HEX = Regex("""\b[0-9A-Fa-f]{32,}\b""")
    private val TLS_ALERT = Regex(
        """(?i)(handshake_failure|bad_certificate|unsupported_certificate|""" +
            """certificate_revoked|certificate_expired|certificate_unknown|""" +
            """illegal_parameter|unknown_ca|access_denied|decode_error|""" +
            """decrypt_error|protocol_version|internal_error|no_certificate|""" +
            """fatal alert[^\n\r]*)""",
    )

    /**
     * Résumé d'erreur exact mais expurgé : type d'exception, message
     * système nettoyé (adresses IP et longues chaînes hexadécimales
     * masquées), alerte TLS si le message en contient une, causes en
     * chaîne. Jamais de code, de clé ni de secret : ces valeurs ne
     * transitent pas par les messages d'exception TLS, et le nettoyage
     * couvre le reste par prudence.
     */
    fun errorSummary(error: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 4) {
            val message = sanitize(current.message)
            parts += if (message.isBlank()) {
                current.javaClass.simpleName
            } else {
                "${current.javaClass.simpleName}: $message"
            }
            if (current.cause === current) break
            current = current.cause
            depth++
        }
        val alert = TLS_ALERT.find(error.message ?: "")?.value
            ?: error.cause?.message?.let { TLS_ALERT.find(it)?.value }
        val base = parts.joinToString(" ← cause: ")
        return if (alert != null && !base.contains(alert, ignoreCase = true)) {
            "$base [alerte TLS: ${sanitize(alert)}]"
        } else {
            base
        }
    }

    /**
     * Résumé COURT pour l'écran : une phrase lisible, jamais le pavé
     * technique Conscrypt qui couvrait l'interface en 0.1.1. Le détail
     * exact reste dans le Journal via [errorSummary].
     */
    fun shortUserError(purpose: String, detail: String): String {
        val lower = detail.lowercase()
        return when {
            "04000044" in lower || "rsa routines" in lower ->
                "La box a refusé la connexion sécurisée avant d'afficher le code. " +
                    "Le détail exact est dans le Journal."
            "handshake" in lower || "ssl" in lower ->
                if (purpose == "Appairage") {
                    "Connexion sécurisée refusée par la box, aucun code affiché. " +
                        "Le détail exact est dans le Journal."
                } else {
                    "Reconnexion sécurisée refusée par la box. " +
                        "Le détail exact est dans le Journal."
                }
            else ->
                "La liaison avec la box a échoué. Le détail exact est dans le Journal."
        }
    }

    fun sanitize(message: String?): String {
        if (message.isNullOrBlank()) return ""
        return message
            .replace(IPV4, "<adresse locale>")
            .replace(LONG_HEX, "<valeur masquée>")
            .replace(Regex("""[\u0000-\u001F\u007F]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(240)
    }
}
