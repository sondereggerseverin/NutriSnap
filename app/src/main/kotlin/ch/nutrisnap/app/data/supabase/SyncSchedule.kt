package ch.nutrisnap.app.data.supabase

import android.content.Context

/** Merkt sich pro Konto, wann beide Seiten zuletzt vollständig verglichen wurden. */
internal class SyncSchedule(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)

    fun lastFullSync(userId: String): Long = prefs.getLong(KEY_PREFIX + userId, NEVER)

    /** War dieses Handy schon einmal abgeglichen? Ohne [userId] (Token abgelaufen, kein Netz) zählt jedes Konto. */
    fun hasSynced(userId: String?): Boolean =
        if (userId != null) lastFullSync(userId) != NEVER else prefs.all.keys.any { it.startsWith(KEY_PREFIX) }

    /** @param seen Stand beim Start des Laufs. Kam unterwegs ein Import dazu, bleibt der Abgleich fällig. */
    fun markDone(userId: String, seen: Long, now: Long) {
        if (lastFullSync(userId) == seen) prefs.edit().putLong(KEY_PREFIX + userId, now).apply()
    }

    /** Negativ heisst «bald wieder fällig», anders als [NEVER] aber «war schon einmal abgeglichen». */
    fun requestFullSync() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) if (key.startsWith(KEY_PREFIX)) editor.putLong(key, -System.currentTimeMillis())
        editor.apply()
    }

    companion object {
        const val NEVER = 0L
        private const val KEY_PREFIX = "full_sync_at_"
        private const val INTERVAL_MS = 24 * 60 * 60_000L

        /** Eine zurückgestellte Uhr darf den Abgleich nicht auf Jahre verschieben. */
        fun isDue(last: Long, now: Long): Boolean = last <= 0L || now < last || now - last >= INTERVAL_MS
    }
}
