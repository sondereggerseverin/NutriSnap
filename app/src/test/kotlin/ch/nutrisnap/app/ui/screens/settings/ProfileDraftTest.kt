package ch.nutrisnap.app.ui.screens.settings

import ch.nutrisnap.app.data.repository.FitnessGoal
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileDraftTest {

    private val profile = UserProfile(
        weightKg = 80f, heightCm = 180, ageYears = 30, sex = Sex.MALE,
        dailyCalorieGoal = 2500, proteinGoalG = 144.6f, carbsGoalG = 301.3f, fatGoalG = 64.4f,
        targetWeightKg = 75f, weeklyTargetLossKg = 0.5f, applianceModel = "Ofen"
    )

    @Test
    fun `unbearbeiteter Entwurf aendert nichts, auch nicht durch Runden der Anzeige`() {
        assertEquals(profile, ProfileDraft.from(profile).applyTo(profile))
    }

    @Test
    fun `ungueltige Eingaben behalten den gespeicherten Wert`() {
        val d = ProfileDraft.from(profile).copy(calorieText = "2", heightText = "", fiberText = "abc", bodyFatText = "99")
        assertFalse(d.calorieValid)
        assertFalse(d.fiberValid)
        assertFalse(d.bodyFatValid)
        assertEquals(profile, d.applyTo(profile))
    }

    @Test
    fun `leere optionale Felder loeschen den Wert`() {
        val r = ProfileDraft.from(profile).copy(targetWeightText = "", weeklyChangeText = "").applyTo(profile)
        assertNull(r.targetWeightKg)
        assertNull(r.weeklyTargetLossKg)
    }

    @Test
    fun `Vertipper beim Wochenziel wird gemeldet und nicht verrechnet`() {
        val d = ProfileDraft.from(profile).copy(weeklyChangeText = "5", fitnessGoal = FitnessGoal.LOSE_WEIGHT)
        assertTrue(d.problems().any { it.startsWith("Wochenziel") })
        assertEquals(0.5f, d.applyTo(profile).weeklyTargetLossKg)
        // Rechnet mit dem Standard von 0,5 kg pro Woche weiter statt mit 5 kg.
        val standard = d.copy(weeklyChangeText = "").recalculated(80f)
        assertEquals(standard.calorieText, d.recalculated(80f).calorieText)
        assertTrue(d.copy(weeklyChangeText = "0,8").problems().isEmpty())
    }

    @Test
    fun `Entwurf ueberschreibt keine zwischenzeitliche Waegung`() {
        val d = ProfileDraft.from(profile).copy(fiberText = "35")
        val r = d.applyTo(profile.copy(weightKg = 79f))
        assertEquals(79f, r.weightKg, 0.001f)
        assertEquals(35f, r.fiberGoalG, 0.001f)
    }

    @Test
    fun `Zielwechsel rechnet neu, laesst festgelegtes Fett und Protein aber stehen`() {
        val d = ProfileDraft.from(profile)
            .copy(fatText = "90", fatFixed = true, proteinText = "170", proteinFixed = true, fitnessGoal = FitnessGoal.LOSE_WEIGHT)
            .recalculated(80f)
        assertEquals("90", d.fatText)
        assertEquals("170", d.proteinText)
        assertEquals("2209", d.calorieText)
        assertEquals("179", d.carbsText) // (2209 - 680 - 810) / 4
        assertTrue(d.applyTo(profile).fatGoalFixed)
    }

    @Test
    fun `Koerperfett senkt den Bedarf ueber Katch-McArdle`() {
        val ohne = ProfileDraft.from(profile).recalculated(80f)
        val mit = ProfileDraft.from(profile).copy(bodyFatText = "20").recalculated(80f)
        assertEquals("2759", ohne.calorieText)
        assertEquals("2716", mit.calorieText)
    }

    @Test
    fun `ohne Gewicht wird nicht gerechnet`() {
        val d = ProfileDraft.from(profile)
        assertEquals(d, d.recalculated(0f))
    }
}
