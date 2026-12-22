package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class RecipeWebTextTest {
    @Test
    fun `hyphenated titles stay intact`() {
        assertEquals("Low-Carb-Brot", RecipeWebText.cleanTitle("Low-Carb-Brot"))
        assertEquals("One-Pot-Pasta", RecipeWebText.cleanTitle("One-Pot-Pasta | Betty Bossi"))
        assertEquals("Zürcher Geschnetzeltes", RecipeWebText.cleanTitle("Zürcher Geschnetzeltes - Swissmilk - Rezepte"))
        assertEquals("Älplermagronen", RecipeWebText.cleanTitle(" Älplermagronen – Fooby "))
    }

    @Test
    fun `navigation is not mistaken for ingredients`() {
        val nav = listOf("Startseite", "Rezepte", "Über uns", "Kontakt", "Impressum")
        assertTrue(RecipeWebText.ingredientsFromLists(listOf(nav)).isEmpty())
        val ingredients = listOf("200 g Mehl", "2 Eier", "1 Prise Salz", "Butter zum Braten")
        assertEquals(ingredients, RecipeWebText.ingredientsFromLists(listOf(nav, ingredients)))
        assertTrue(RecipeWebText.ingredientsFromLists(emptyList()).isEmpty())
    }

    @Test
    fun `errors are explained without technical text`() {
        val url = "https://example.com"
        assertTrue(RecipeWebText.errorMessage(HttpStatusException(404, url)).startsWith("Seite nicht gefunden"))
        assertTrue("blockiert" in RecipeWebText.errorMessage(HttpStatusException(403, url)))
        assertTrue("Keine Verbindung" in RecipeWebText.errorMessage(UnknownHostException("example.com")))
        assertTrue("Zeitüberschreitung" in RecipeWebText.errorMessage(SocketTimeoutException()))
        assertTrue("keine Zutaten" in RecipeWebText.errorMessage(NoRecipeFoundException(url)))
    }
}
