package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SleepInsightTest {
    private val start = LocalDate.of(2026, 12, 1)

    /** Paare aus Schlafstunden und kcal, ein Tag nach dem anderen. */
    private fun insight(vararg days: Pair<Double, Double>): CorrelationInsight? {
        val dates = days.indices.map { start.plusDays(it.toLong()) }
        return sleepCaloriesInsight(
            dates.zip(days.map { it.first }).toMap(),
            dates.zip(days.map { it.second }).toMap()
        )
    }

    @Test
    fun `more food after short nights`() {
        val i = insight(5.0 to 2900.0, 5.5 to 2800.0, 5.2 to 2850.0, 7.5 to 2500.0, 8.0 to 2450.0, 7.8 to 2550.0, 7.2 to 2500.0)!!
        assertEquals("Wenig Schlaf → mehr gegessen", i.title)
        assertEquals("Nach Nächten mit weniger als 6 h Schlaf isst du im Schnitt 350 kcal mehr.", i.description)
        assertTrue(i.strength < 0)
    }

    @Test
    fun `less food after short nights is not called more`() {
        val i = insight(5.0 to 2100.0, 5.5 to 2200.0, 5.2 to 2150.0, 7.5 to 2500.0, 8.0 to 2550.0, 7.8 to 2450.0, 7.2 to 2500.0)!!
        assertEquals("Wenig Schlaf → weniger gegessen", i.title)
        assertTrue(i.description.endsWith("350 kcal weniger."))
    }

    @Test
    fun `a single short night proves nothing`() {
        assertNull(insight(5.0 to 3500.0, 7.0 to 2500.0, 7.5 to 2500.0, 8.0 to 2450.0, 7.8 to 2550.0, 7.2 to 2500.0, 7.1 to 2480.0))
    }

    @Test
    fun `small differences are noise`() {
        assertNull(insight(5.0 to 2540.0, 5.5 to 2530.0, 5.2 to 2550.0, 7.5 to 2500.0, 8.0 to 2490.0, 7.8 to 2510.0, 7.2 to 2500.0))
    }
}
