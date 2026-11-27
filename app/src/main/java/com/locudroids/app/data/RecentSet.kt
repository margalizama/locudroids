package com.locudroids.app.data

/** Recuerda claves vistas hace poco, para no repetir el mismo aviso (las apps republican la misma notificación). */
class RecentSet(
    private val windowMs: Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val seen = LinkedHashMap<String, Long>()

    /** true la primera vez que llega [key] dentro de la ventana; false si ya se vio. */
    @Synchronized
    fun firstTime(key: String): Boolean {
        val t = now()
        val it = seen.entries.iterator()
        while (it.hasNext()) if (t - it.next().value > windowMs) it.remove()
        if (seen.containsKey(key)) return false
        seen[key] = t
        return true
    }
}
