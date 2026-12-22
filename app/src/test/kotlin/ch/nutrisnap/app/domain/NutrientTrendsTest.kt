package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NutrientTrendsTest {
    private val nrvC = NRV_REFERENCE.getValue("vitaminC")

    private fun intake(kcal: Float, vararg micros: Pair<String, Float>) = MicroIntake(kcal, mapOf(*micros))

    @Test
    fun `missing data is unknown and not critical`() {
        val r = NutrientTrends.analyze(List(10) { listOf(intake(2500f)) })
        assertTrue(r.hasEnoughData)
        assertTrue(r.trends.isEmpty())
        assertEquals(0, r.ratedCount)
        assertEquals(NRV_REFERENCE.size, r.unknownCount)
    }

    @Test
    fun `known low intake is reported`() {
        val r = NutrientTrends.analyze(List(7) { listOf(intake(2500f, "vitaminC" to nrvC * 0.2f)) })
        val trend = r.trends.single()
        assertEquals("vitaminC", trend.key)
        assertEquals(20, trend.avgPctOfNrv)
        assertEquals(7, trend.daysCritical)
        assertEquals(DeficiencySeverity.KRITISCH, trend.severity)
        assertEquals(1, r.ratedCount)
    }

    @Test
    fun `known part is projected to the whole day`() {
        // 80 % der Kalorien bekannt und dort 72 % der Referenz: hochgerechnet 90 %, also kein Mangel.
        val r = NutrientTrends.analyze(List(5) { listOf(intake(2000f, "vitaminC" to nrvC * 0.72f), intake(500f)) })
        assertTrue(r.trends.isEmpty())
        assertEquals(1, r.ratedCount)
    }

    @Test
    fun `days with mostly unknown food do not count`() {
        val known = listOf(intake(2500f, "vitaminC" to nrvC * 0.5f))
        val mostlyUnknown = listOf(intake(500f, "vitaminC" to 0f), intake(2000f))
        assertEquals(0, NutrientTrends.analyze(List(4) { known } + List(6) { mostlyUnknown }).ratedCount)
        val trend = NutrientTrends.analyze(List(5) { known } + List(6) { mostlyUnknown }).trends.single()
        assertEquals(50, trend.avgPctOfNrv)
        assertEquals(5, trend.daysTracked)
    }

    @Test
    fun `too few days`() {
        assertFalse(NutrientTrends.analyze(List(4) { listOf(intake(2500f)) }).hasEnoughData)
    }
}
