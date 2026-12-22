package ch.nutrisnap.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecipeCategoryCorrectionTest {

    private val pancakes = Recipe(title = "Protein Pancakes", ingredients = "2 Eier\n50 g Mehl")
    private val brownie = Recipe(title = "Brownie", ingredients = "200 g Zucker\n100 g Kakao")

    @Test
    fun `fehlende Kategorie wird aus dem Text bestimmt`() {
        assertEquals(RecipeCategory.BREAKFAST, pancakes.categoryCorrection(recheckDessert = false))
        assertEquals(RecipeCategory.DESSERT, brownie.categoryCorrection(recheckDessert = false))
    }

    @Test
    fun `von Hand gewaehltes Dessert bleibt bestehen`() {
        assertNull(pancakes.copy(mealCategory = "DESSERT").categoryCorrection(recheckDessert = false))
    }

    @Test
    fun `einmalige Pruefung korrigiert falsche Desserts, echte bleiben`() {
        assertEquals(
            RecipeCategory.BREAKFAST,
            pancakes.copy(mealCategory = "DESSERT").categoryCorrection(recheckDessert = true)
        )
        assertNull(brownie.copy(mealCategory = "DESSERT").categoryCorrection(recheckDessert = true))
    }

    @Test
    fun `andere gespeicherte Kategorien werden nie angefasst`() {
        assertNull(pancakes.copy(mealCategory = "SIDE_SNACK").categoryCorrection(recheckDessert = true))
    }
}
