package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class IngredientNutritionDatabaseTest {

    private val egg = IngredientNutritionDatabase.exact("ei")!!.calories

    @Test
    fun `ein Ei steckt nicht in Griess, Stärke oder Parmesan`() {
        for (name in listOf(
            "Hartweizengriess", "Speisestärke", "Parmigiano Reggiano", "weisse Kuvertüre",
            "Rotwein", "proteinreicher Pudding", "Reibkäse"
        )) {
            assertNotEquals(name, egg, IngredientNutritionDatabase.lookup(name)?.calories)
        }
    }

    @Test
    fun `Eier in allen üblichen Schreibweisen`() {
        for (name in listOf("Ei", "2 Eier", "Eier (Grösse M)", "Hühnerei", "Wachteleier", "eggs", "1 egg")) {
            assertEquals(name, egg, IngredientNutritionDatabase.lookup(name)?.calories)
        }
    }

    @Test
    fun `kalorienfreier Süssstoff zählt nicht als Ei`() {
        assertEquals(0f, IngredientNutritionDatabase.lookup("kalorienfreier Süssstoff")?.calories)
        assertEquals(0f, IngredientNutritionDatabase.lookup("Erythrit")?.calories)
    }

    @Test
    fun `Lauch ist kein Knoblauchpulver`() {
        assertEquals(IngredientNutritionDatabase.exact("lauchzwiebel"), IngredientNutritionDatabase.lookup("Lauch"))
    }

    @Test
    fun `zusammengesetzte Wörter finden weiterhin ihre Zutat`() {
        assertEquals(884f, IngredientNutritionDatabase.lookup("Rapsöl")?.calories)
        assertEquals(884f, IngredientNutritionDatabase.lookup("etwas Ölspray")?.calories)
        assertEquals(
            IngredientNutritionDatabase.exact("pute"), IngredientNutritionDatabase.lookup("Putenbrustaufschnitt")
        )
        assertEquals(
            IngredientNutritionDatabase.exact("mehl"), IngredientNutritionDatabase.lookup("Dinkelmehl")
        )
    }

    @Test
    fun `exact kennt nur den ganzen Namen, egal wie er getrennt ist`() {
        assertNotNull(IngredientNutritionDatabase.exact("Hafer-Flocken"))
        assertNull(IngredientNutritionDatabase.exact("Haferflocken fein (Migros)"))
        assertNull(IngredientNutritionDatabase.exact("Kürbis"))
    }

    @Test
    fun `Namen ohne Marke und Zubereitung`() {
        assertEquals(
            listOf("frisch gehackte Haselnüsse (Migros)", "frisch gehackte Haselnüsse", "Haselnüsse"),
            RecipeNutritionAnalyzer.plainNames("frisch gehackte Haselnüsse (Migros)")
        )
        // «light» ändert die Nährwerte und bleibt stehen.
        assertEquals(listOf("Butter light"), RecipeNutritionAnalyzer.plainNames("Butter light"))
        assertEquals(listOf("ungesüßte Mandelmilch", "Mandelmilch"), RecipeNutritionAnalyzer.plainNames("ungesüßte Mandelmilch"))
    }
}
