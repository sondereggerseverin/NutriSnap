package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeTitleCleanupTest {

    private fun title(t: String) = Recipe(title = t).displayTitle()

    @Test
    fun stripsCreatorHandleAndPromoCode() {
        assertEquals("High Protein Porridge", title("@fayn. code XENIA 🤑 in High Protein Porridge"))
    }

    @Test
    fun stripsZumRezeptPrefix() {
        assertEquals("Saftiger Karottenkuchen", title("Zum Rezept ⬇️ Saftiger Karottenkuchen"))
    }

    @Test
    fun stripsGermanTrailingHint() {
        assertEquals("Protein Brownies", title("Protein Brownies – Rezept in der Caption"))
    }

    @Test
    fun keepsNormalTitles() {
        assertEquals("Griesspudding", title("Griesspudding"))
        assertEquals("One-Pot-Kürbis-Curry mit Linsen", title("One-Pot-Kürbis-Curry mit Linsen"))
    }
}
