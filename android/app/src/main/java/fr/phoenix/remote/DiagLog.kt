package fr.phoenix.remote

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal de diagnostic local, expurgé par construction : on n'y écrit
 * que des étapes, des états et des causes d'erreur nettoyées. Jamais le
 * code d'appairage, jamais une clé, jamais un secret, jamais un numéro
 * de série. Conservé dans le stockage privé de l'application, borné.
 *
 * Sûr depuis n'importe quel thread (callbacks mDNS, moteur TLS) et
 * incapable de crasher l'application : un échec d'écriture du journal
 * est avalé, la ligne reste visible en mémoire via les observateurs.
 */
class DiagLog(context: Context) {
    private val file = File(context.filesDir, "journal-diagnostic.log")
    private val lock = Any()
    private val listeners = mutableListOf<(List<String>) -> Unit>()

    fun lines(): List<String> = synchronized(lock) {
        try {
            if (!file.exists()) emptyList()
            else file.readLines().takeLast(MAX_LINES)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun add(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date())
        val line = "$stamp  $message"
        var snapshot: List<String> = listOf(line)
        val targets: List<(List<String>) -> Unit>
        synchronized(lock) {
            try {
                file.appendText(line + "\n")
                val all = file.readLines()
                if (all.size > MAX_LINES * 2) {
                    file.writeText(all.takeLast(MAX_LINES).joinToString("\n") + "\n")
                }
                snapshot = all.takeLast(MAX_LINES)
            } catch (_: Exception) {
                snapshot = listOf(line)
            }
            targets = listeners.toList()
        }
        targets.forEach { listener ->
            try {
                listener(snapshot)
            } catch (_: Exception) {
                // Un observateur en échec ne doit jamais tuer l'appelant.
            }
        }
    }

    fun observe(listener: (List<String>) -> Unit) {
        synchronized(lock) { listeners += listener }
        listener(lines())
    }

    fun clear() {
        val targets: List<(List<String>) -> Unit>
        synchronized(lock) {
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {
            }
            targets = listeners.toList()
        }
        targets.forEach { listener ->
            try {
                listener(emptyList())
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val MAX_LINES = 300
    }
}
