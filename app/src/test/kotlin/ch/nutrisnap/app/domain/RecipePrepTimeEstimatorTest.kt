package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipePrepTimeEstimatorTest {

    @Test
    fun storedTimeWins() {
        val t = RecipePrepTimeEstimator.estimate(Recipe(title = "X", prepTimeMinutes = 20))!!
        assertEquals(20, t.minutes)
        assertFalse(t.estimated)
    }

    @Test
    fun sumsStepTimesPlusPrep() {
        val r = Recipe(
            title = "Muffins",
            ingredients = "200 g Mehl\n2 Eier\n100 g Skyr",
            instructions = "Ofen auf 180 °C vorheizen. Teig rühren. 20-25 Minuten backen, 10 Min abkühlen."
        )
        val t = RecipePrepTimeEstimator.estimate(r)!!
        assertTrue(t.estimated)
        assertEquals(40, t.minutes) // 5 prep + 25 + 10
    }

    @Test
    fun overnightIsNotWorkTime() {
        val r = Recipe(
            title = "Overnight Oats",
            ingredients = "40 g Haferflocken\n150 g Skyr\n100 ml Milch",
            instructions = "Alles verrühren und über Nacht 8 h im Kühlschrank ziehen lassen."
        )
        val t = RecipePrepTimeEstimator.estimate(r)!!
        assertEquals(5, t.minutes)
        assertTrue(t.overnight)
        assertEquals("~5 Min + Nacht", t.label())
    }

    @Test
    fun ingredientNamesAreNotHours() {
        val r = Recipe(title = "Pfanne", ingredients = "3 Hähnchenbrüste", instructions = "3 Hähnchen anbraten.")
        assertEquals(5, RecipePrepTimeEstimator.estimate(r)!!.minutes)
    }

    @Test
    fun emptyRecipeHasNoEstimate() {
        assertNull(RecipePrepTimeEstimator.estimate(Recipe(title = "Leer")))
    }
}
