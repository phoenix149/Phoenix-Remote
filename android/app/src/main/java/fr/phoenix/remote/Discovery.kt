package fr.phoenix.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class DiscoveredBox(val name: String, val host: String, val port: Int)

/**
 * Découverte locale des Android TV par mDNS (_androidtvremote2._tcp)
 * via NsdManager : aucune permission de localisation nécessaire.
 * Un verrou multicast Wi-Fi est tenu le temps de la recherche.
 *
 * Robustesse (correctif 0.1.1) : le crash du premier test venait très
 * probablement de la réutilisation d'un seul ResolveListener pour
 * Deux box annoncées en même temps — Android refuse un
 * listener déjà actif (« listener already in use ») et l'exception,
 * levée dans le callback, tuait l'application. Ici : résolutions
 * strictement séquentielles, un listener neuf par résolution, état
 * protégé par un verrou (les callbacks NsdManager arrivent sur un
 * thread binder), arrêt idempotent, doublons dédupliqués, et toute
 * erreur est journalisée au lieu de crasher.
 */
class Discovery(context: Context, private val log: DiagLog? = null) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val searchMutex = Mutex()

    suspend fun search(timeoutMs: Long = 8_000): List<DiscoveredBox> =
        searchMutex.withLock {
            if (nsd == null) {
                log?.add("Découverte : service mDNS indisponible sur ce téléphone")
                return@withLock emptyList()
            }
            val lock = acquireMulticastLock()
            log?.add("Découverte : recherche des box sur le réseau local…")
            try {
                val result = withTimeoutOrNull(timeoutMs) { discover(nsd) }
                if (result == null) {
                    log?.add("Découverte : délai dépassé, aucune liste rendue")
                    emptyList()
                } else {
                    log?.add(
                        "Découverte : terminée, ${result.size} box " +
                            result.joinToString(", ") { it.name }.ifBlank { "(aucune)" },
                    )
                    result
                }
            } catch (e: CancellationException) {
                log?.add("Découverte : recherche annulée")
                throw e
            } catch (e: Exception) {
                log?.add("Découverte : échec sans crash — ${TlsCompat.errorSummary(e)}")
                emptyList()
            } finally {
                releaseMulticastLock(lock)
            }
        }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? = try {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("phoenix-remote-mdns")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    } catch (e: Exception) {
        log?.add("Découverte : verrou multicast refusé (${e.javaClass.simpleName}), on continue sans")
        null
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (e: Exception) {
            log?.add("Découverte : libération du verrou multicast en échec (${e.javaClass.simpleName})")
        }
    }

    private suspend fun discover(nsd: NsdManager): List<DiscoveredBox> =
        suspendCancellableCoroutine { cont ->
            val stateLock = Any()
            val found = LinkedHashMap<String, DiscoveredBox>()
            val resolvedKeys = mutableSetOf<String>()
            val deduper = ServiceDeduper()
            val queue = ArrayDeque<NsdServiceInfo>()
            var resolvingKey: String? = null
            var discoveryDone = false
            var finished = false
            val stopRequested = AtomicBoolean(false)
            val handler = Handler(Looper.getMainLooper())
            lateinit var discoveryListener: NsdManager.DiscoveryListener

            fun serviceKey(service: NsdServiceInfo): String =
                "${service.serviceName}|${service.serviceType}"

            fun snapshotLocked(): List<DiscoveredBox> = found.values.toList()

            // Termine une seule fois, rend la liste partielle ou complète.
            fun finish(reason: String) {
                val snapshot: List<DiscoveredBox>
                synchronized(stateLock) {
                    if (finished) return
                    finished = true
                    snapshot = snapshotLocked()
                }
                handler.removeCallbacksAndMessages(null)
                if (stopRequested.compareAndSet(false, true)) {
                    try {
                        nsd.stopServiceDiscovery(discoveryListener)
                    } catch (_: Exception) {
                        // Déjà arrêtée ou jamais démarrée : rien à faire.
                    }
                }
                log?.add("Découverte : fin ($reason), ${snapshot.size} box retenue(s)")
                if (cont.isActive) cont.resume(snapshot)
            }

            fun maybeFinish() {
                val shouldFinish = synchronized(stateLock) {
                    discoveryDone && resolvingKey == null && queue.isEmpty() && !finished
                }
                if (shouldFinish) finish("recherche et résolutions terminées")
            }

            fun startNextResolution() {
                val next: NsdServiceInfo
                synchronized(stateLock) {
                    if (finished || resolvingKey != null) return
                    next = queue.removeFirstOrNull() ?: return
                    resolvingKey = serviceKey(next)
                }
                val key = serviceKey(next)
                // Un listener NEUF par résolution : jamais réutilisé.
                val resolveListener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        try {
                            log?.add(
                                "Découverte : résolution échouée pour " +
                                    "${serviceInfo.serviceName} (code $errorCode)",
                            )
                            synchronized(stateLock) {
                                if (resolvingKey == key) resolvingKey = null
                            }
                            startNextResolution()
                            maybeFinish()
                        } catch (e: Exception) {
                            log?.add("Découverte : erreur callback résolution — ${TlsCompat.errorSummary(e)}")
                        }
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        try {
                            val host = serviceInfo.host?.hostAddress
                            synchronized(stateLock) {
                                if (resolvingKey == key) resolvingKey = null
                                resolvedKeys += key
                                if (host != null) {
                                    val name = serviceInfo.serviceName ?: "Android TV"
                                    val existing = found[name]
                                    // Préférer IPv4 si la même box répond des deux façons.
                                    if (existing == null ||
                                        (existing.host.contains(':') && !host.contains(':'))
                                    ) {
                                        found[name] = DiscoveredBox(name, host, serviceInfo.port)
                                    }
                                }
                            }
                            if (host != null) {
                                log?.add("Découverte : box résolue ${serviceInfo.serviceName}")
                            } else {
                                log?.add(
                                    "Découverte : ${serviceInfo.serviceName} résolue sans adresse, ignorée",
                                )
                            }
                            startNextResolution()
                            maybeFinish()
                        } catch (e: Exception) {
                            log?.add("Découverte : erreur callback résolution — ${TlsCompat.errorSummary(e)}")
                            synchronized(stateLock) {
                                if (resolvingKey == key) resolvingKey = null
                            }
                            startNextResolution()
                            maybeFinish()
                        }
                    }
                }
                try {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(next, resolveListener)
                } catch (e: Exception) {
                    // Inclut « listener already in use » : journalisé, jamais fatal.
                    log?.add(
                        "Découverte : resolveService refusé pour ${next.serviceName} — " +
                            TlsCompat.errorSummary(e),
                    )
                    synchronized(stateLock) {
                        if (resolvingKey == key) resolvingKey = null
                    }
                    startNextResolution()
                    maybeFinish()
                }
            }

            fun requestStop(reason: String) {
                if (!stopRequested.compareAndSet(false, true)) return
                try {
                    nsd.stopServiceDiscovery(discoveryListener)
                } catch (e: Exception) {
                    log?.add("Découverte : arrêt refusé ($reason) — ${TlsCompat.errorSummary(e)}")
                    synchronized(stateLock) { discoveryDone = true }
                    maybeFinish()
                }
            }

            discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    log?.add("Découverte : écoute mDNS démarrée")
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    try {
                        val key = serviceKey(service)
                        val accepted = synchronized(stateLock) {
                            if (finished || !deduper.shouldResolve(key)) {
                                false
                            } else {
                                queue.addLast(service)
                                true
                            }
                        }
                        if (accepted) {
                            log?.add("Découverte : service vu ${service.serviceName}")
                            startNextResolution()
                        }
                    } catch (e: Exception) {
                        log?.add("Découverte : erreur callback service trouvé — ${TlsCompat.errorSummary(e)}")
                    }
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    try {
                        val key = serviceKey(service)
                        synchronized(stateLock) {
                            queue.removeAll { serviceKey(it) == key }
                            deduper.lost(key, wasResolved = key in resolvedKeys)
                        }
                        log?.add("Découverte : service perdu ${service.serviceName}")
                        maybeFinish()
                    } catch (e: Exception) {
                        log?.add("Découverte : erreur callback service perdu — ${TlsCompat.errorSummary(e)}")
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    synchronized(stateLock) { discoveryDone = true }
                    maybeFinish()
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    log?.add("Découverte : démarrage refusé (code $errorCode)")
                    synchronized(stateLock) { discoveryDone = true }
                    maybeFinish()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    log?.add("Découverte : arrêt refusé par le système (code $errorCode)")
                    synchronized(stateLock) { discoveryDone = true }
                    maybeFinish()
                }
            }

            cont.invokeOnCancellation {
                synchronized(stateLock) { finished = true }
                handler.removeCallbacksAndMessages(null)
                if (stopRequested.compareAndSet(false, true)) {
                    try {
                        nsd.stopServiceDiscovery(discoveryListener)
                    } catch (_: Exception) {
                    }
                }
            }

            try {
                nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            } catch (e: Exception) {
                log?.add("Découverte : discoverServices refusé — ${TlsCompat.errorSummary(e)}")
                finish("démarrage impossible")
                return@suspendCancellableCoroutine
            }

            // Fenêtre bornée : arrêt de l'écoute, les résolutions en file
            // finissent, puis liste rendue. Échéance dure ensuite pour ne
            // jamais rester bloqué sur une résolution muette.
            handler.postDelayed({ requestStop("fenêtre de recherche écoulée") }, SEARCH_WINDOW_MS)
            handler.postDelayed({ finish("échéance dure, liste partielle") }, HARD_DEADLINE_MS)
        }

    companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
        private const val SEARCH_WINDOW_MS = 5_000L
        private const val HARD_DEADLINE_MS = 7_500L
    }
}
