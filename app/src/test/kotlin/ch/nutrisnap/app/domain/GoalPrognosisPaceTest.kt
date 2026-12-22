package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalPrognosisPaceTest {
    private fun pace(current: Double, target: Double, weekly: Double, actual: Double?) =
        GoalPrognosisCalculator.project(current, target, weekly, actual)!!

    @Test
    fun `losing on plan`() {
        val p = pace(80.0, 75.0, 0.5, -0.5)
        assertEquals(70, p.daysRemaining)
        assertTrue(p.isOnTrack)
        assertEquals(0, p.kcalAdjustment)
    }

    @Test
    fun `gaining on plan is on track`() {
        val p = pace(70.0, 75.0, 0.25, 0.25)
        assertEquals(140, p.daysRemaining)
        assertEquals(0.25, p.targetRateKg, 0.001)
        assertTrue(p.isOnTrack)
    }

    @Test
    fun `losing although the goal is higher suggests eating more`() {
        val p = pace(70.0, 75.0, 0.5, -0.3)
        assertTrue(p.isStalled)
        assertFalse(p.isOnTrack)
        assertEquals(70, p.daysRemaining) // Wunschtempo, nicht das falsche Ist-Tempo
        assertTrue(p.kcalAdjustment > 0)
    }

    @Test
    fun `losing too slowly suggests eating less`() {
        assertTrue(pace(80.0, 75.0, 0.5, -0.1).kcalAdjustment < 0)
    }

    @Test
    fun `reached goal gives no prognosis`() {
        assertNull(GoalPrognosisCalculator.project(75.0, 75.05, 0.5, null))
    }
}
