package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputLimitsTest {
    private fun problems(weight: String = "78,5", height: String = "180", age: String = "30", kcal: String = "2400") =
        InputLimits.profileProblems(weight, height, age, kcal, protein = "150", carbs = "270", fat = "80")

    @Test
    fun `missing decimal comma in weight is rejected`() {
        assertNull(InputLimits.parseWeightKg("785"))
        assertEquals(78.5f, InputLimits.parseWeightKg("78,5")!!, 0.001f)
        assertNull(InputLimits.parseWeightKg(""))
    }

    @Test
    fun `valid and blank profile fields are accepted`() {
        assertTrue(problems().isEmpty())
        assertTrue(problems(weight = "", height = "", age = "").isEmpty())
    }

    @Test
    fun `out of range fields are named`() {
        assertEquals(listOf("Grösse (100–250 cm)"), problems(height = "18"))
        assertEquals(listOf("Kalorienziel (800–8000 kcal)"), problems(kcal = "24000"))
    }

    @Test
    fun `macro goals far from calorie goal are reported`() {
        assertNull(InputLimits.macroKcalMismatch(2400, 150f, 270f, 80f))
        assertEquals(1480, InputLimits.macroKcalMismatch(2400, 100f, 200f, 31.111f))
        assertNull(InputLimits.macroKcalMismatch(2400, 0f, 0f, 0f))
    }
}
