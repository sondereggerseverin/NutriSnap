package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.repository.FitnessGoal
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DailyTargetCalculatorTest {
    private val day = LocalDate.of(2026, 6, 15)
    private val profile = UserProfile(
        dailyCalorieGoal = 2500, proteinGoalG = 160f, carbsGoalG = 300f, fatGoalG = 70f,
        weightKg = 80f, heightCm = 180, ageYears = 30, activityFactor = 1.55f,
        fitnessGoal = FitnessGoal.MAINTAIN, sex = Sex.MALE
    )

    private fun target(
        p: UserProfile = profile,
        s: TargetSettings = TargetSettings(),
        h: TargetHistory = TargetHistory(),
        today: LocalDate = day
    ) = DailyTargetCalculator.compute(day, p, s, h, today)

    @Test
    fun `fixed mode returns exactly the profile goal even on a sport day`() {
        val t = target(
            s = TargetSettings(mode = GoalMode.FIXED),
            h = TargetHistory(hcActiveByDate = mapOf(day to 1500.0))
        )
        assertEquals(2500, t.kcal)
        assertEquals(300f, t.carbsG, 0.01f)
        assertNull(t.adaptive)
    }

    @Test
    fun `minimum target is configurable`() {
        val small = profile.copy(weightKg = 50f, heightCm = 155, activityFactor = 1.2f, fitnessGoal = FitnessGoal.LOSE_WEIGHT)
        assertEquals(2000, target(p = small).kcal)
        assertTrue(target(p = small, s = TargetSettings(minTargetKcal = 1200)).kcal in 1200..1999)
    }

    @Test
    fun `latest weight replaces the outdated profile weight`() {
        val h = TargetHistory(weightByDate = mapOf(day.minusDays(10) to 95f, day.minusDays(2) to 90f, day.plusDays(1) to 60f))
        assertEquals(10.0 * (90 - 80) * 1.55, (target(h = h).kcal - target().kcal).toDouble(), 2.0)
    }

    @Test
    fun `extra calories go mostly to carbs and never to protein`() {
        val (p, c, f) = DailyTargetCalculator.scaleMacros(profile, 3500)
        assertEquals(160f, p, 0.01f)
        assertEquals(500f, c, 0.01f)
        assertEquals(70f + 200f / 9f, f, 0.01f)
        assertEquals(1000f, (c - 300f) * 4 + (f - 70f) * 9, 0.5f)
    }

    @Test
    fun `gaining weight raises the target above maintenance`() {
        val t = target(p = profile.copy(fitnessGoal = FitnessGoal.GAIN_WEIGHT, weeklyTargetLossKg = 0.25f))
        assertTrue(t.kcal > t.maintenanceKcal)
        assertEquals(275, t.kcal - t.maintenanceKcal)
    }

    @Test
    fun `planned day counts as an average day`() {
        val h = TargetHistory(hcActiveByDate = (1L..10L).associate { day.minusDays(it) to 600.0 })
        val planned = target(h = h, today = day.minusDays(1))
        assertNotNull(planned.adaptive)
        assertEquals(0, planned.adaptive!!.activityBonusKcal)
    }

    @Test
    fun `incomplete profile falls back to goal plus activity`() {
        val t = target(p = UserProfile(dailyCalorieGoal = 2200), h = TargetHistory(hcActiveByDate = mapOf(day to 300.0)))
        assertNull(t.adaptive)
        assertEquals(2500, t.kcal)
    }

    @Test
    fun `festgelegtes Fett bleibt auch bei angepasstem Tagesziel stehen`() {
        val p = UserProfile(dailyCalorieGoal = 2000, proteinGoalG = 150f, carbsGoalG = 200f, fatGoalG = 70f, fatGoalFixed = true)
        val (protein, carbs, fat) = DailyTargetCalculator.scaleMacros(p, 2400)
        assertEquals(150f, protein, 0.01f)
        assertEquals(300f, carbs, 0.01f)
        assertEquals(70f, fat, 0.01f)
    }
}
