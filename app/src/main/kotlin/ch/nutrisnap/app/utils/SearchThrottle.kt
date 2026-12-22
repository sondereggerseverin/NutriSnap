package ch.nutrisnap.app.utils

/** Kleiner LRU-Cache mit Ablaufzeit. Thread-sicher. */
class TtlCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val now: () -> Long = System::currentTimeMillis
) {
    private class Entry<V>(val value: V, val storedAt: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val e = map[key] ?: return null
        if (now() - e.storedAt >= ttlMs) {
            map.remove(key)
            return null
        }
        return e.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = Entry(value, now())
    }
}

/** Höchstens [maxCalls] pro [windowMs]; nach [blockFor] gar keine bis zum Ablauf. Thread-sicher. */
class RateLimiter(
    private val maxCalls: Int,
    private val windowMs: Long,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val calls = ArrayDeque<Long>()
    private var blockedUntil = 0L

    /** true und gezählt, wenn der Aufruf jetzt erlaubt ist. */
    @Synchronized
    fun tryAcquire(): Boolean {
        val t = now()
        if (t < blockedUntil) return false
        while (calls.isNotEmpty() && t - calls.first() >= windowMs) calls.removeFirst()
        if (calls.size >= maxCalls) return false
        calls.addLast(t)
        return true
    }

    @Synchronized
    fun blockFor(ms: Long) {
        blockedUntil = maxOf(blockedUntil, now() + ms)
    }
}
