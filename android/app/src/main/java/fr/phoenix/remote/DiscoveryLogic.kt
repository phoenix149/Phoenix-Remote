package fr.phoenix.remote

/**
 * Déduplication des services mDNS pendant une recherche : un même
 * service annoncé plusieurs fois n'est résolu qu'une fois. Un service
 * perdu avant résolution peut être réannoncé et résolu ensuite.
 * Logique pure, testable sans Android.
 */
class ServiceDeduper {
    private val seen = mutableSetOf<String>()

    /** true si ce service doit être mis en file de résolution. */
    @Synchronized
    fun shouldResolve(key: String): Boolean = seen.add(key)

    /** Un service perdu non encore résolu redevient résoluble. */
    @Synchronized
    fun lost(key: String, wasResolved: Boolean) {
        if (!wasResolved) seen.remove(key)
    }

    @Synchronized
    fun size(): Int = seen.size
}
