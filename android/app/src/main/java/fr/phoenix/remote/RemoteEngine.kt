package fr.phoenix.remote

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** État honnête de la liaison, affiché tel quel dans l'interface. */
sealed interface LinkState {
    data object NotPaired : LinkState
    data class Pairing(val step: String) : LinkState
    data object WaitingCode : LinkState
    data object Connecting : LinkState
    data object Connected : LinkState
    data class Reconnecting(val reason: String) : LinkState
    data class Failed(val message: String, val nextAction: String) : LinkState
    data object CertMismatch : LinkState
}

data class PairingResult(
    val serverName: String?,
    val serverFingerprint: String,
    val tlsVariant: String,
)

/**
 * Moteur Phoenix Remote : appairage (6467) puis session de contrôle
 * (6466) avec reconnexion automatique sans nouveau code.
 *
 * Règles tenues ici :
 * - le profil n'est jamais effacé après un échec réseau ;
 * - l'identité du profil (AndroidKeyStore) est réutilisée telle quelle
 *   à chaque reconnexion : aucun code n'est redemandé ;
 * - le certificat de la box est épinglé après l'appairage et vérifié
 *   pendant le handshake de contrôle : si une autre box répond à la
 *   même adresse, on s'arrête et on le dit ;
 * - les variantes TLS de compatibilité sont bornées, journalisées avec
 *   leur cause exacte expurgée, et ne descendent jamais sous TLS 1.2 ;
 * - une touche pressée pendant une reconnexion courte est gardée
 *   quelques secondes et envoyée dès le retour de la liaison.
 */
class RemoteEngine(
    private val log: DiagLog,
    private val scope: CoroutineScope,
    context: Context,
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<LinkState>(LinkState.NotPaired)
    val state: StateFlow<LinkState> = _state

    private var controlJob: Job? = null
    @Volatile private var controlSocket: SSLSocket? = null
    private val writeLock = Any()
    @Volatile private var connected = false
    private val pendingKeys = PendingKeyQueue(capacity = 8, ttlMs = PENDING_KEY_TTL_MS)
    @Volatile private var pendingPhoenixLaunchAtMs: Long? = null

    // Écrivain unique de la session de contrôle. Point critique 0.1.3 :
    // les touches viennent du thread d'interface Android ; écrire dans
    // le socket depuis ce thread lève une erreur réseau, que la 0.1.2
    // transformait en fermeture de session. Toutes les écritures de
    // contrôle (configure, set_active, ping, touches, app link) passent
    // donc ici, sérialisées dans l'ordre d'émission.
    private val controlWriter = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "phoenix-remote-writer").apply { isDaemon = true }
    }
    private val sessionGeneration = AtomicLong(0)
    @Volatile private var activeSessionId: Long = 0

    // Session d'appairage en cours (entre ConfigurationAck et SecretAck).
    private var pairingSocket: SSLSocket? = null
    private var pairingServerCert: X509Certificate? = null
    private var pairingServerName: String? = null
    private var pairingTlsVariant: String? = null
    private var pairingIdentityVersion: Int? = null
    private val pairingGeneration = AtomicInteger(0)

    private fun identityFor(profile: BoxProfile): Identity =
        Identity(
            appContext,
            profile.keyAlias,
            "Phoenix Remote ${profile.id}",
            version = profile.identityVersion,
        )

    // ------------------------------------------------------------ TLS

    private class TlsAttemptFailure(
        val variant: TlsVariant,
        val stage: String,
        cause: Throwable,
    ) : Exception(cause)

    /**
     * [message] = résumé court pour l'écran ; [detail] = cause exacte
     * expurgée, réservée au Journal (le pavé Conscrypt ne couvre plus
     * l'interface comme en 0.1.1).
     */
    private class TlsAllVariantsFailed(
        message: String,
        val detail: String,
        cause: Throwable,
    ) : Exception(message, cause)

    private class CertMismatchException : Exception()

    private data class TlsOpenResult(val socket: SSLSocket, val variant: TlsVariant)

    private fun sslContext(
        identity: Identity,
        clientCertificate: X509Certificate,
        expectedServerFingerprint: String?,
        onChooseClientAlias: (List<String>, Int, Boolean) -> Unit,
    ): SSLContext {
        // La box présente un certificat auto-signé : pendant l'appairage,
        // la confiance vient du code affiché sur son écran, puis de
        // l'épinglage. En contrôle appairé, l'empreinte épinglée est
        // vérifiée ici même, pendant le handshake : aucun autre
        // certificat n'est accepté.
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (expectedServerFingerprint != null) {
                    val presented = chain?.firstOrNull()
                        ?: throw CertificateException(CERT_MISMATCH_MARKER)
                    if (Identity.fingerprint(presented) != expectedServerFingerprint) {
                        throw CertificateException(CERT_MISMATCH_MARKER)
                    }
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply {
            init(
                arrayOf(identity.keyManager(clientCertificate, onChooseClientAlias)),
                arrayOf<TrustManager>(trustManager),
                null,
            )
        }
    }

    /**
     * Une tentative TLS complète, journalisée : variante, protocoles et
     * suites réellement proposés, certificat client présenté, types de
     * clé demandés par la box, protocole/suite négociés ou cause exacte
     * expurgée avec l'étape (certificat, connexion, handshake).
     */
    private fun openTlsVariant(
        identity: Identity,
        host: String,
        port: Int,
        timeoutMs: Int,
        variant: TlsVariant,
        purpose: String,
        expectedServerFingerprint: String?,
    ): SSLSocket {
        var stage = "certificat client"
        var socket: SSLSocket? = null
        val chooseLogged = AtomicBoolean(false)
        try {
            val clientCertificate = identity.certificateFor(variant.certificateKind)
            log.add(
                "$purpose TLS ${variant.id} : certificat client " +
                    Identity.publicSummary(clientCertificate),
            )
            val context = sslContext(
                identity,
                clientCertificate,
                expectedServerFingerprint,
            ) { keyTypes, issuersCount, presented ->
                if (chooseLogged.compareAndSet(false, true)) {
                    log.add(
                        "$purpose TLS ${variant.id} : la box demande un certificat client " +
                            "(types=${keyTypes.ifEmpty { listOf("non précisés") }}, " +
                            "émetteurs acceptés=$issuersCount) → " +
                            if (presented) "certificat du profil présenté" else "aucun certificat compatible",
                    )
                }
            }
            socket = context.socketFactory.createSocket() as SSLSocket
            val protocols = TlsCompat.supportedProtocols(variant, socket.supportedProtocols)
            if (protocols.isEmpty()) {
                throw SSLException("aucun protocole de la variante n'est supporté par ce téléphone")
            }
            socket.enabledProtocols = protocols.toTypedArray()
            val suites = TlsCompat.supportedSuites(variant, socket.supportedCipherSuites)
            if (suites != null) {
                if (suites.isEmpty()) {
                    throw SSLException("aucune suite ECDHE_RSA de la variante n'est supportée par ce téléphone")
                }
                socket.enabledCipherSuites = suites.toTypedArray()
            }
            socket.sslParameters = SSLParameters().apply {
                // Adresse locale, pas de nom d'hôte : SNI et ALPN désactivés
                // explicitement, aucune vérification de nom d'hôte (la
                // confiance vient de l'appairage et de l'épinglage).
                serverNames = emptyList<SNIHostName>()
                if (Build.VERSION.SDK_INT >= 29) {
                    applicationProtocols = emptyArray()
                }
                endpointIdentificationAlgorithm = null
            }
            log.add(
                "$purpose TLS ${variant.id} : tentative port $port, " +
                    "protocoles=${protocols.joinToString("+")}, " +
                    "suites=${suites?.joinToString(",") ?: "par défaut (${socket.enabledCipherSuites.size})"}, " +
                    "SNI/ALPN désactivés",
            )
            stage = "connexion TCP"
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            stage = "handshake"
            socket.startHandshake()
            val session = socket.session
            log.add(
                "$purpose TLS ${variant.id} : handshake réussi, " +
                    "protocole négocié=${session.protocol}, suite=${session.cipherSuite}, " +
                    "certificat box reçu (${Identity.publicSummary(serverCert(socket), includeSubject = false)})",
            )
            return socket
        } catch (e: Exception) {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
            log.add(
                "$purpose TLS ${variant.id} : échec à l'étape « $stage » — " +
                    TlsCompat.errorSummary(e),
            )
            throw TlsAttemptFailure(variant, stage, e)
        }
    }

    /**
     * Essaie les variantes dans l'ordre borné, arrêt dès qu'un handshake
     * passe. Une erreur réseau franche (connexion refusée, délai TCP,
     * adresse inconnue) arrête tout : changer de variante n'y changerait
     * rien. Un certificat différent de l'épinglé arrête tout aussi.
     */
    private fun openTlsWithVariants(
        identity: Identity,
        host: String,
        port: Int,
        timeoutMs: Int,
        purpose: String,
        preferredVariantId: String?,
        expectedServerFingerprint: String? = null,
        isCancelled: () -> Boolean = { false },
    ): TlsOpenResult {
        val variants = TlsCompat.orderedVariants(preferredVariantId)
        var lastFailure: TlsAttemptFailure? = null
        for ((index, variant) in variants.withIndex()) {
            if (isCancelled()) throw IOException("opération annulée")
            if (index > 0) {
                try {
                    Thread.sleep(VARIANT_DELAY_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("opération interrompue")
                }
            }
            try {
                val socket = openTlsVariant(
                    identity, host, port, timeoutMs, variant, purpose,
                    expectedServerFingerprint,
                )
                if (index > 0) {
                    log.add("$purpose TLS : variante ${variant.id} retenue après ${index + 1} tentative(s)")
                }
                return TlsOpenResult(socket, variant)
            } catch (failure: TlsAttemptFailure) {
                lastFailure = failure
                val cause = failure.cause ?: failure
                if (causeChainContains(cause, CERT_MISMATCH_MARKER)) {
                    throw CertMismatchException()
                }
                if (failure.stage == "connexion TCP" && isNetworkRefusal(cause)) {
                    throw TlsAllVariantsFailed(
                        friendlyError(cause),
                        "$purpose : ${friendlyError(cause)} " +
                            "(variante ${variant.id}, étape connexion TCP) — " +
                            TlsCompat.errorSummary(cause),
                        cause,
                    )
                }
            }
        }
        val last = lastFailure
        val detail = last?.let {
            "dernière variante ${it.variant.id}, étape « ${it.stage} » : " +
                TlsCompat.errorSummary(it.cause ?: it)
        } ?: "aucune variante essayée"
        val fullDetail = "$purpose : les ${variants.size} variantes TLS bornées ont échoué" +
            (if (purpose == "Appairage") " avant l'affichage d'un code" else "") +
            ". Cause exacte de la dernière : $detail"
        throw TlsAllVariantsFailed(
            TlsCompat.shortUserError(purpose, fullDetail),
            fullDetail,
            last?.cause ?: IOException("échec TLS"),
        )
    }

    private fun isNetworkRefusal(error: Throwable): Boolean =
        error is java.net.ConnectException ||
            error is java.net.SocketTimeoutException ||
            error is java.net.UnknownHostException ||
            error is java.net.NoRouteToHostException

    private fun causeChainContains(error: Throwable, marker: String): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 6) {
            if (current.message?.contains(marker) == true) return true
            if (current.cause === current) break
            current = current.cause
            depth++
        }
        return false
    }

    private fun serverCert(socket: SSLSocket): X509Certificate =
        socket.session.peerCertificates.first() as X509Certificate

    private fun write(socket: SSLSocket, payload: ByteArray) {
        synchronized(writeLock) {
            socket.outputStream.write(Proto.frame(payload))
            socket.outputStream.flush()
        }
    }

    /**
     * Écriture de contrôle sérialisée hors thread d'interface.
     * Une écriture tentée puis échouée n'est jamais rejouée (elle a pu
     * atteindre la box) : elle est journalisée et la reconnexion sans
     * code prend le relais.
     */
    private fun submitControlWrite(
        sessionId: Long,
        socket: SSLSocket,
        payload: ByteArray,
        label: String,
        onSuccess: () -> Unit = {},
    ) {
        controlWriter.execute {
            if (sessionId != activeSessionId || socket.isClosed) {
                log.add("Contrôle : écriture abandonnée, session remplacée ($label)")
                return@execute
            }
            try {
                write(socket, payload)
                log.add(label)
                onSuccess()
            } catch (e: Exception) {
                connected = false
                log.add(
                    "Contrôle : échec d'écriture ($label) — " +
                        TlsCompat.errorSummary(e) +
                        " ; touche/action non rejouée, reconnexion sans code",
                )
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    // ------------------------------------------------------- Appairage

    /**
     * Première moitié de l'appairage : connexion, négociation, jusqu'à
     * l'affichage du code sur la box. Laisse la session ouverte en
     * attente de [submitPairingCode]. Retourne null si tout va bien,
     * sinon un message d'échec lisible avec la cause exacte.
     */
    suspend fun startPairing(
        profile: BoxProfile,
        host: String,
        onIdentityMigrated: (BoxProfile) -> Unit = {},
    ): String? =
        withContext(Dispatchers.IO) {
            val generation = pairingGeneration.incrementAndGet()
            closePairingSocket()
            _state.value = LinkState.Pairing("Connexion à la box…")
            try {
                // Migration d'identité : seul un profil pas encore appairé
                // passe en v2 logicielle chiffrée. Un profil appairé garde
                // son identité d'origine, sans remplacement silencieux.
                val decision = IdentityMigration.decide(profile.paired, profile.identityVersion)
                val effectiveProfile = if (
                    decision == IdentityMigration.Decision.MIGRATE_TO_SOFTWARE_V2
                ) {
                    profile.copy(identityVersion = 2)
                } else {
                    profile
                }
                val identity = identityFor(effectiveProfile)
                pairingIdentityVersion = effectiveProfile.identityVersion
                when (decision) {
                    IdentityMigration.Decision.MIGRATE_TO_SOFTWARE_V2 -> {
                        val softwareExisted = identity.exists()
                        if (identity.quarantineUnreadableSoftware()) {
                            log.add(
                                "Appairage : ancienne enveloppe d'identité illisible " +
                                    "mise de côté, recréation propre (profil non appairé)",
                            )
                        }
                        identity.ensureCreated(allowCreate = true)
                        log.add(
                            "Appairage : identité v2 logicielle chiffrée " +
                                (if (softwareExisted) "réutilisée" else "créée") +
                                " (clé RSA protégée par AndroidKeyStore, aucun secret en clair) ; " +
                                "ancienne identité AndroidKeyStore " +
                                (if (identity.legacyExists()) {
                                    "conservée en secours jusqu'à l'appairage réussi"
                                } else {
                                    "absente"
                                }),
                        )
                        onIdentityMigrated(effectiveProfile)
                    }
                    IdentityMigration.Decision.USE_SOFTWARE_V2 -> {
                        identity.ensureCreated(allowCreate = !profile.paired)
                        log.add("Appairage : identité v2 logicielle chiffrée réutilisée")
                    }
                    IdentityMigration.Decision.KEEP_LEGACY_PAIRED -> {
                        identity.ensureCreated(allowCreate = false)
                        log.add(
                            "Appairage : profil déjà appairé, identité d'origine " +
                                "conservée sans migration",
                        )
                    }
                }
                log.add("Appairage : connexion TLS à l'adresse locale choisie, port ${PairingProtocol.PORT}")
                val opened = openTlsWithVariants(
                    identity = identity,
                    host = host,
                    port = PairingProtocol.PORT,
                    timeoutMs = CONNECT_TIMEOUT_MS,
                    purpose = "Appairage",
                    preferredVariantId = profile.tlsVariant,
                    isCancelled = { pairingGeneration.get() != generation },
                )
                if (pairingGeneration.get() != generation) {
                    try {
                        opened.socket.close()
                    } catch (_: Exception) {
                    }
                    _state.value = LinkState.NotPaired
                    return@withContext "Appairage annulé."
                }
                val socket = opened.socket
                pairingSocket = socket
                pairingTlsVariant = opened.variant.id
                pairingServerCert = serverCert(socket)
                log.add("Appairage : TLS établi (${opened.variant.id}), certificat de la box reçu")

                write(socket, PairingProtocol.pairingRequest("Phoenix Remote"))
                log.add("Appairage : demande envoyée")
                when (val ack = readPairing(socket)) {
                    is PairingProtocol.Incoming.RequestAck -> {
                        pairingServerName = ack.serverName
                        log.add("Appairage : demande acceptée par la box")
                    }
                    else -> return@withContext pairingFailure("réponse inattendue à la demande", ack)
                }

                _state.value = LinkState.Pairing("Négociation du code…")
                write(socket, PairingProtocol.options())
                when (val opt = readPairing(socket)) {
                    is PairingProtocol.Incoming.Options ->
                        log.add("Appairage : options reçues de la box")
                    else -> return@withContext pairingFailure("réponse inattendue aux options", opt)
                }

                write(socket, PairingProtocol.configuration())
                when (val conf = readPairing(socket)) {
                    is PairingProtocol.Incoming.ConfigurationAck ->
                        log.add("Appairage : configuration acceptée, la box affiche le code")
                    else -> return@withContext pairingFailure("configuration refusée", conf)
                }

                socket.soTimeout = CODE_WAIT_TIMEOUT_MS
                _state.value = LinkState.WaitingCode
                null
            } catch (e: Exception) {
                closePairingSocket()
                if (pairingGeneration.get() != generation) {
                    _state.value = LinkState.NotPaired
                    log.add("Appairage : annulé par l'utilisateur")
                    return@withContext "Appairage annulé."
                }
                val msg = friendlyError(e)
                log.add(
                    "Appairage : échec — " +
                        ((e as? TlsAllVariantsFailed)?.detail ?: TlsCompat.errorSummary(e)),
                )
                _state.value = LinkState.Failed(
                    msg,
                    "Ne désinstalle pas l'application. Vérifie que la box est allumée " +
                        "et sur le même Wi-Fi, puis réessaie. Si ça persiste, envoie le " +
                        "journal : il contient la cause exacte.",
                )
                msg
            }
        }

    /**
     * Seconde moitié : envoie le secret dérivé du code tapé dans le
     * téléphone. Rien n'est à valider sur la box. En cas de faute de
     * frappe, le contrôle intégré au code le détecte avant l'envoi et
     * la session reste ouverte pour retaper.
     */
    suspend fun submitPairingCode(profile: BoxProfile, rawCode: String): Result<PairingResult> =
        withContext(Dispatchers.IO) {
            val socket = pairingSocket
                ?: return@withContext Result.failure(IllegalStateException("Session d'appairage expirée, relance l'appairage."))
            val serverCert = pairingServerCert
                ?: return@withContext Result.failure(IllegalStateException("Certificat de la box introuvable, relance l'appairage."))
            val identity = identityFor(
                profile.copy(
                    identityVersion = pairingIdentityVersion ?: profile.identityVersion,
                ),
            )
            val clientKey = try {
                identity.ensureCreated(allowCreate = false)
                identity.publicKey()
            } catch (e: Exception) {
                closePairingSocket()
                log.add("Appairage : identité illisible — ${TlsCompat.errorSummary(e)}")
                return@withContext Result.failure(
                    IllegalStateException("Identité du profil illisible. Relance l'appairage."),
                )
            }
            val serverKey = serverCert.publicKey as? RSAPublicKey
                ?: return@withContext Result.failure(IllegalStateException("La box ne présente pas une clé RSA, appairage impossible en l'état."))
            val secret = PairingProtocol.computeSecret(
                clientKey.modulus, clientKey.publicExponent,
                serverKey.modulus, serverKey.publicExponent,
                rawCode,
            ) ?: run {
                log.add("Appairage : code refusé par le contrôle local (faute de frappe probable)")
                return@withContext Result.failure(
                    IllegalArgumentException("Ce code ne correspond pas à celui affiché : vérifie les 6 caractères sur l'écran de la box."),
                )
            }
            try {
                _state.value = LinkState.Pairing("Vérification du code par la box…")
                write(socket, PairingProtocol.secret(secret))
                log.add("Appairage : secret envoyé")
                when (val ack = readPairing(socket)) {
                    is PairingProtocol.Incoming.SecretAck -> {
                        val fingerprint = Identity.fingerprint(serverCert)
                        val variant = pairingTlsVariant ?: TlsCompat.PAIRING_VARIANTS.first().id
                        log.add("Appairage : réussi (variante TLS $variant), identité du profil approuvée par la box")
                        if (identity.version >= 2 && identity.legacyExists()) {
                            identity.deleteLegacy()
                            log.add("Appairage : ancienne identité AndroidKeyStore de secours effacée")
                        }
                        closePairingSocket()
                        Result.success(PairingResult(pairingServerName, fingerprint, variant))
                    }
                    is PairingProtocol.Incoming.Error -> {
                        closePairingSocket()
                        log.add("Appairage : la box a refusé le secret (statut ${ack.status})")
                        Result.failure(IllegalStateException("La box a refusé le code (statut ${ack.status}). Relance l'appairage pour obtenir un nouveau code."))
                    }
                    else -> {
                        closePairingSocket()
                        log.add("Appairage : réponse inattendue au secret : $ack")
                        Result.failure(IllegalStateException("Réponse inattendue de la box pendant l'appairage. Relance l'appairage."))
                    }
                }
            } catch (e: Exception) {
                closePairingSocket()
                log.add("Appairage : échec pendant l'envoi du secret — ${TlsCompat.errorSummary(e)}")
                Result.failure(IllegalStateException("La connexion d'appairage a été interrompue. Relance l'appairage."))
            }
        }

    /** Annulation demandée par l'utilisateur : arrête aussi les variantes en cours. */
    fun cancelPairing() {
        pairingGeneration.incrementAndGet()
        closePairingSocket()
        if (_state.value is LinkState.Pairing || _state.value is LinkState.WaitingCode) {
            _state.value = LinkState.NotPaired
        }
    }

    private fun closePairingSocket() {
        try {
            pairingSocket?.close()
        } catch (_: Exception) {
        }
        pairingSocket = null
        pairingServerCert = null
        pairingTlsVariant = null
        pairingIdentityVersion = null
    }

    private fun readPairing(socket: SSLSocket): PairingProtocol.Incoming {
        val payload = Proto.readFrame(socket.inputStream)
            ?: throw IOException("la box a fermé la connexion d'appairage")
        return PairingProtocol.decode(payload)
    }

    private fun pairingFailure(context: String, incoming: PairingProtocol.Incoming): String {
        closePairingSocket()
        val detail = when (incoming) {
            is PairingProtocol.Incoming.Error -> "statut ${incoming.status}"
            is PairingProtocol.Incoming.Unknown -> "champs ${incoming.fields}"
            else -> incoming.javaClass.simpleName
        }
        log.add("Appairage : $context ($detail)")
        val msg = "La box a répondu de façon inattendue pendant l'appairage ($detail). " +
            "Son service télécommande est peut-être trop ancien."
        _state.value = LinkState.Failed(msg, "Réessaie une fois ; si ça persiste, envoie le journal de diagnostic.")
        return msg
    }

    // ------------------------------------------------- Session contrôle

    /** Démarre (ou redémarre) la session de contrôle avec reconnexion. */
    fun startControl(profile: BoxProfile) {
        stopControl()
        val host = profile.host ?: run {
            _state.value = LinkState.NotPaired
            return
        }
        controlJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (true) {
                try {
                    _state.value = if (attempt == 0) LinkState.Connecting
                    else LinkState.Reconnecting("tentative ${attempt + 1}")
                    runControlSession(profile, host)
                    attempt = 0
                } catch (e: CertMismatchException) {
                    log.add("Contrôle : le certificat présenté ne correspond pas à la box appairée, arrêt")
                    _state.value = LinkState.CertMismatch
                    return@launch
                } catch (e: Exception) {
                    if (!isActiveJob()) return@launch
                    connected = false
                    attempt++
                    val reason = friendlyError(e)
                    log.add(
                        "Contrôle : liaison perdue (" +
                            ((e as? TlsAllVariantsFailed)?.detail
                                ?: TlsCompat.errorSummary(e)) +
                            "), reconnexion automatique sans code",
                    )
                    _state.value = LinkState.Reconnecting(reason)
                }
                if (!isActiveJob()) return@launch
                delay(backoffMs(attempt))
            }
        }
    }

    private fun isActiveJob(): Boolean = controlJob?.isActive == true

    private fun backoffMs(attempt: Int): Long =
        minOf(1_000L shl minOf(attempt, 4), 15_000L)

    fun stopControl() {
        sessionGeneration.incrementAndGet()
        activeSessionId = 0
        controlJob?.cancel()
        controlJob = null
        connected = false
        try {
            controlSocket?.close()
        } catch (_: Exception) {
        }
        controlSocket = null
    }

    /** Coupure volontaire pour tester la reconnexion sans code. */
    fun simulateDrop() {
        log.add("Contrôle : coupure volontaire demandée pour tester la reconnexion")
        try {
            controlSocket?.close()
        } catch (_: Exception) {
        }
    }

    private fun runControlSession(profile: BoxProfile, host: String) {
        val sessionId = sessionGeneration.incrementAndGet()
        activeSessionId = sessionId
        val identity = identityFor(profile)
        // Profil appairé : jamais de régénération silencieuse d'identité.
        identity.ensureCreated(allowCreate = false)
        log.add(
            "Contrôle : connexion TLS à l'adresse locale du profil, " +
                "port ${RemoteProtocol.PORT}, avec l'identité du profil",
        )
        val opened = openTlsWithVariants(
            identity = identity,
            host = host,
            port = RemoteProtocol.PORT,
            timeoutMs = CONNECT_TIMEOUT_MS,
            purpose = "Contrôle",
            preferredVariantId = profile.tlsVariant,
            expectedServerFingerprint = profile.serverFingerprint,
        )
        val socket = opened.socket
        controlSocket = socket
        try {
            if (profile.serverFingerprint != null) {
                log.add("Contrôle : certificat de la box vérifié pendant le handshake, c'est bien la box appairée")
            } else {
                log.add("Contrôle : aucune empreinte épinglée dans le profil, vérification impossible")
            }

            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            var negotiated = RemoteProtocol.FEATURES_REQUESTED
            var ready = false
            var pingCount = 0
            while (true) {
                val payload = Proto.readFrame(socket.inputStream)
                    ?: throw IOException("la box a fermé la session")
                val msg = try {
                    RemoteProtocol.decode(payload)
                } catch (e: Exception) {
                    // Cadrage intact mais payload illisible : on journalise
                    // et on continue, un message inconnu ne doit jamais
                    // faire tomber la session ni l'appairage.
                    log.add(
                        "Contrôle : message illisible ignoré (${payload.size} octets) — " +
                            TlsCompat.errorSummary(e),
                    )
                    continue
                }
                when (msg) {
                    is RemoteProtocol.Incoming.Configure -> {
                        negotiated = RemoteProtocol.negotiate(msg.features)
                        log.add(
                            "Contrôle : remote_configure reçu, box ${msg.model ?: "?"} " +
                                "(${msg.vendor ?: "?"}), fonctionnalités ${msg.features}, " +
                                "négociées $negotiated",
                        )
                        submitControlWrite(
                            sessionId, socket,
                            RemoteProtocol.configure(
                                model = Build.MODEL ?: "Android",
                                vendor = Build.MANUFACTURER ?: "Phoenix",
                                packageName = "fr.phoenix.remote",
                                appVersion = "0.1.3",
                            ),
                            "Contrôle : remote_configure envoyé (code1=${RemoteProtocol.FEATURES_REQUESTED})",
                        )
                    }
                    is RemoteProtocol.Incoming.SetActive -> {
                        log.add(
                            "Contrôle : remote_set_active reçu (active=${msg.active}), " +
                                "réponse active=$negotiated",
                        )
                        val firstReady = !ready
                        ready = true
                        submitControlWrite(
                            sessionId, socket,
                            RemoteProtocol.setActive(negotiated),
                            "Contrôle : remote_set_active envoyé (active=$negotiated)",
                        ) {
                            if (firstReady && sessionId == activeSessionId) {
                                connected = true
                                socket.soTimeout = 0 // session ouverte, ping de la box en garde-fou
                                _state.value = LinkState.Connected
                                log.add("Contrôle : session active, touches prêtes, aucun code demandé")
                                flushPending(sessionId, socket)
                            }
                        }
                    }
                    is RemoteProtocol.Incoming.PingRequest -> {
                        pingCount++
                        submitControlWrite(
                            sessionId, socket,
                            RemoteProtocol.pingResponse(msg.value),
                            "Contrôle : ping #${pingCount} reçu (val1=${msg.value}, val2=${msg.value2}), " +
                                "remote_ping_response envoyée",
                        )
                    }
                    is RemoteProtocol.Incoming.RemoteError ->
                        log.add(
                            "Contrôle : remote_error reçu (value=${msg.value}, " +
                                "champs imbriqués=${msg.nestedFields}), session conservée",
                        )
                    is RemoteProtocol.Incoming.Start ->
                        log.add("Contrôle : remote_start, box ${if (msg.started) "allumée" else "en veille"}")
                    is RemoteProtocol.Incoming.VolumeLevel ->
                        log.add(
                            "Contrôle : remote_set_volume_level niveau=${msg.level} " +
                                "max=${msg.max} muet=${msg.muted}",
                        )
                    is RemoteProtocol.Incoming.CurrentApp ->
                        log.add(
                            "Contrôle : application au premier plan sur la box : " +
                                (msg.packageName ?: "inconnue"),
                        )
                    is RemoteProtocol.Incoming.Unknown ->
                        log.add(
                            "Contrôle : message non géré ignoré, champs ${msg.fields}, " +
                                "${payload.size} octets, session conservée",
                        )
                }
            }
        } finally {
            if (sessionId == activeSessionId) connected = false
            try {
                socket.close()
            } catch (_: Exception) {
            }
            if (controlSocket === socket) controlSocket = null
        }
    }

    private fun flushPending(sessionId: Long, socket: SSLSocket) {
        val drained = pendingKeys.drain(System.currentTimeMillis())
        if (drained.expired > 0) {
            log.add(
                "Contrôle : ${drained.expired} touche(s) en attente abandonnée(s), " +
                    "reconnexion trop tardive, aucun rejeu",
            )
        }
        drained.keys.forEach { key ->
            submitControlWrite(
                sessionId, socket,
                RemoteProtocol.keyInject(key.keyCode),
                "Touche en attente envoyée après reconnexion : ${key.label} " +
                    "(code ${key.keyCode}, direction SHORT)",
            )
        }
        val launchAt = pendingPhoenixLaunchAtMs
        if (launchAt != null) {
            pendingPhoenixLaunchAtMs = null
            if (System.currentTimeMillis() - launchAt < PENDING_KEY_TTL_MS) {
                submitPhoenixLaunch(sessionId, socket, queued = true)
            } else {
                log.add("PhoenixFlix : demande en attente abandonnée, reconnexion trop tardive")
            }
        }
    }

    /**
     * Envoie une touche via l'écrivain dédié, jamais depuis le thread
     * d'interface. Si la liaison est en reconnexion, la touche est
     * gardée dans la file bornée et partira une seule fois dès la
     * session réellement active. Retourne true si prise en charge
     * immédiate par l'écrivain, false si mise en attente ou abandonnée.
     */
    fun sendKey(key: RemoteKey): Boolean {
        val socket = controlSocket
        val sessionId = activeSessionId
        if (connected && socket != null && !socket.isClosed && sessionId != 0L) {
            submitControlWrite(
                sessionId, socket,
                RemoteProtocol.keyInject(key.keyCode),
                "Touche envoyée : ${key.label} (code ${key.keyCode}, direction SHORT)",
            )
            return true
        }
        val queued = pendingKeys.offer(key, System.currentTimeMillis())
        log.add(
            if (queued) {
                "Touche ${key.label} mise en attente de reconnexion " +
                    "(file ${pendingKeys.size()}/8, envoi unique dès session active)"
            } else {
                "Touche ${key.label} abandonnée, file d'attente pleine"
            },
        )
        return false
    }

    /**
     * Lance PhoenixFlix TV sur la box appairée via
     * remote_app_link_launch_request (champ 90). Aucun lancement sur le
     * téléphone, aucune source ni secret dans le lien.
     */
    fun launchPhoenixFlix(): Boolean {
        val socket = controlSocket
        val sessionId = activeSessionId
        if (connected && socket != null && !socket.isClosed && sessionId != 0L) {
            submitPhoenixLaunch(sessionId, socket, queued = false)
            return true
        }
        pendingPhoenixLaunchAtMs = System.currentTimeMillis()
        log.add("PhoenixFlix : lancement mis en attente de reconnexion, aucun code à retaper")
        return false
    }

    private fun submitPhoenixLaunch(sessionId: Long, socket: SSLSocket, queued: Boolean) {
        submitControlWrite(
            sessionId, socket,
            RemoteProtocol.appLinkLaunch(RemoteProtocol.PHOENIXFLIX_TV_APP_LINK),
            "PhoenixFlix : remote_app_link_launch_request envoyée à la box" +
                (if (queued) " après reconnexion" else "") +
                " (lien application TV, sans source ni secret) ; " +
                "confirmation par l'application au premier plan au journal",
        )
    }

    fun isConnected(): Boolean = connected

    private fun friendlyError(e: Throwable): String = when (e) {
        is TlsAllVariantsFailed -> e.message ?: "échec TLS sur toutes les variantes bornées"
        is java.net.ConnectException ->
            "connexion refusée par la box (éteinte, en veille profonde ou service télécommande absent)"
        is java.net.SocketTimeoutException ->
            "pas de réponse de la box (même Wi-Fi ? adresse correcte ?)"
        is java.net.UnknownHostException -> "adresse de la box introuvable"
        is javax.net.ssl.SSLHandshakeException ->
            TlsCompat.shortUserError("Appairage", TlsCompat.errorSummary(e))
        is javax.net.ssl.SSLException ->
            TlsCompat.shortUserError("Appairage", TlsCompat.errorSummary(e))
        is IOException -> TlsCompat.sanitize(e.message).ifBlank { "connexion interrompue" }
        else -> TlsCompat.shortUserError("Appairage", TlsCompat.errorSummary(e))
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val CODE_WAIT_TIMEOUT_MS = 180_000
        private const val PENDING_KEY_TTL_MS = 10_000L
        private const val VARIANT_DELAY_MS = 250L
        private const val CERT_MISMATCH_MARKER = "PHOENIX_CERT_MISMATCH"
    }
}
