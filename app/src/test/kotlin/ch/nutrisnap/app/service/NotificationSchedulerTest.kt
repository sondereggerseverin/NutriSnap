package ch.nutrisnap.app.service

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.ZonedDateTime

class NotificationSchedulerTest {
    private fun at(text: String) = ZonedDateTime.parse("$text[Europe/Zurich]")
    private fun next(minutes: Int, after: String) = NotificationScheduler.nextAt(minutes, at(after))

    @Test
    fun `later today or tomorrow`() {
        assertEquals(at("2026-12-22T12:30+01:00"), next(12 * 60 + 30, "2026-12-22T08:00+01:00"))
        assertEquals(at("2026-12-23T12:30+01:00"), next(12 * 60 + 30, "2026-12-22T12:34+01:00"))
        assertEquals(at("2027-01-01T00:00+01:00"), next(0, "2026-12-31T23:59+01:00"))
    }

    @Test
    fun `exactly now counts as done`() {
        assertEquals(at("2026-12-23T12:30+01:00"), next(12 * 60 + 30, "2026-12-22T12:30+01:00"))
    }

    @Test
    fun `keeps the clock time across daylight saving`() {
        val spring = next(8 * 60, "2026-03-28T08:05+01:00")
        assertEquals(at("2026-03-29T08:00+02:00"), spring)
        assertEquals(Duration.ofHours(23), Duration.between(at("2026-03-28T08:00+01:00"), spring))
        assertEquals(at("2026-10-25T08:00+01:00"), next(8 * 60, "2026-10-24T08:05+02:00"))
    }
}
