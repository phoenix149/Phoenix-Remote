package fr.phoenix.remote

/**
 * File bornée des touches pressées pendant une reconnexion.
 *
 * Une touche n'est livrée qu'une seule fois : [drain] vide la file,
 * les touches trop anciennes sont abandonnées et comptées pour le
 * journal, jamais rejouées en boucle après une reconnexion tardive.
 */
class PendingKeyQueue(
    private val capacity: Int = 8,
    private val ttlMs: Long = 10_000L,
) {
    data class Entry(val key: RemoteKey, val enqueuedAtMs: Long)

    data class DrainResult(val keys: List<RemoteKey>, val expired: Int)

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun offer(key: RemoteKey, nowMs: Long): Boolean {
        if (entries.size >= capacity) return false
        entries.addLast(Entry(key, nowMs))
        return true
    }

    @Synchronized
    fun drain(nowMs: Long): DrainResult {
        val ready = mutableListOf<RemoteKey>()
        var expired = 0
        while (entries.isNotEmpty()) {
            val entry = entries.removeFirst()
            if (nowMs - entry.enqueuedAtMs < ttlMs) ready += entry.key else expired++
        }
        return DrainResult(ready, expired)
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() = entries.clear()
}
