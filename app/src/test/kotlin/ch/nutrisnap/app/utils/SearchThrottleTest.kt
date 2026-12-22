package ch.nutrisnap.app.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchThrottleTest {
    private var time = 0L

    @Test
    fun `cache expires and evicts least recently used`() {
        val cache = TtlCache<String, Int>(maxEntries = 2, ttlMs = 100) { time }
        cache.put("a", 1); cache.put("b", 2)
        assertEquals(1, cache.get("a"))
        cache.put("c", 3)
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        time = 100
        assertNull(cache.get("a"))
    }

    @Test
    fun `limiter allows calls again after the window`() {
        val limiter = RateLimiter(maxCalls = 2, windowMs = 1000) { time }
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertFalse(limiter.tryAcquire())
        time = 1000
        assertTrue(limiter.tryAcquire())
    }

    @Test
    fun `server side block pauses all calls`() {
        val limiter = RateLimiter(maxCalls = 10, windowMs = 1000) { time }
        limiter.blockFor(500)
        assertFalse(limiter.tryAcquire())
        time = 500
        assertTrue(limiter.tryAcquire())
    }
}
