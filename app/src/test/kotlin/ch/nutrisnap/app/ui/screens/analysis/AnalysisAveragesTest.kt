package ch.nutrisnap.app.ui.screens.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AnalysisAveragesTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun day(date: LocalDate, kcal: Float, active: Float = 0f) =
        DayPoint(date, "", kcal, protein = 0f, carbs = 0f, fat = 0f, activityCalories = active, weightKg = null)

    /** Dezember mit 2500 kcal an jedem vergangenen Tag, heute erst 400, danach leer. */
    private val month = (1..31).map { LocalDate.of(2026, 12, it) }
        .map { day(it, kcal = if (it < today) 2500f else if (it == today) 400f else 0f, active = if (it <= today) 300f else 0f) }

    @Test
    fun `running and future days do not lower the average`() {
        assertEquals(2500f, averagedDays(month, today).averageOf { it.calories }, 0.1f)
        assertEquals(300f, averageActivity(month), 0.1f)
    }

    @Test
    fun `month bars show the average of the logged days`() {
        val bars = weekBuckets(month, today)
        assertEquals(listOf("1.\u20137.", "8.\u201314.", "15.\u201321.", "22.\u201328.", "29.\u201331."), bars.map { it.label })
        // Vierte Woche: nur heute, noch angefangen. Letzte Woche liegt in der Zukunft.
        assertEquals(listOf(2500f, 2500f, 2500f, 400f, 0f), bars.map { it.calories })
        assertEquals(listOf(300f, 300f, 300f, 300f, 0f), bars.map { it.activityCalories })
    }

    @Test
    fun `half logged days are left out as in the week table`() {
        val days = listOf(day(today.minusDays(3), 2400f), day(today.minusDays(2), 600f), day(today.minusDays(1), 2600f))
        assertEquals(2500f, averagedDays(days, today).averageOf { it.calories }, 0.1f)
    }

    @Test
    fun `without a complete day the started ones count`() {
        val days = listOf(day(today, 700f), day(today.plusDays(1), 0f))
        assertEquals(700f, averagedDays(days, today).averageOf { it.calories }, 0.1f)
        assertTrue(completeDays(days, today).isEmpty())
        assertTrue(averagedDays(listOf(day(today, 0f)), today).isEmpty())
    }
}
