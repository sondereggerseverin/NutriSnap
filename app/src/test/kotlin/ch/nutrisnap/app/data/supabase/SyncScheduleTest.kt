package ch.nutrisnap.app.data.supabase

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScheduleTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60_000L

    @Test
    fun `due on first run and after a day`() {
        assertTrue(SyncSchedule.isDue(SyncSchedule.NEVER, now))
        assertFalse(SyncSchedule.isDue(now - 23 * hour, now))
        assertTrue(SyncSchedule.isDue(now - 24 * hour, now))
    }

    @Test
    fun `due after an import requested it`() {
        assertTrue(SyncSchedule.isDue(-now, now))
    }

    @Test
    fun `due when the clock was set back`() {
        assertTrue(SyncSchedule.isDue(now + hour, now))
    }
}
