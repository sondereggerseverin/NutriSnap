package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeKindDetectorTest {

    @Test
    fun bakedGoodsByTitle() {
        assertTrue(RecipeKindDetector.isBaking(Recipe(title = "Protein Brownie Cheesecake")))
        assertTrue(RecipeKindDetector.isBaking(Recipe(title = "Zimtschnecken")))
    }

    @Test
    fun ovenPlusFlourIsBaking() {
        val r = Recipe(
            title = "Saftig & schnell",
            ingredients = "200 g Mehl\n1 TL Backpulver",
            instructions = "Im vorgeheizten Backofen bei 180 °C 25 Min backen."
        )
        assertTrue(RecipeKindDetector.isBaking(r))
    }

    @Test
    fun ovenVegetablesAreCooking() {
        val r = Recipe(
            title = "Ofengemüse mit Feta",
            ingredients = "500 g Kürbis\n200 g Feta",
            instructions = "Im Ofen bei 200 °C 30 Min rösten."
        )
        assertFalse(RecipeKindDetector.isBaking(r))
        assertTrue(RecipeKind.COOK.matches(r))
    }

    @Test
    fun curryIsCooking() {
        assertFalse(RecipeKindDetector.isBaking(Recipe(title = "Reis Bowl mit roter Curry Kokossauce")))
    }
}
