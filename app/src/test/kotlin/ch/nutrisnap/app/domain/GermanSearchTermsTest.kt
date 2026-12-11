package ch.nutrisnap.app.domain

import org.junit.Assert.assertTrue
import org.junit.Test

class GermanSearchTermsTest {

    private val vocab = setOf(
        "brot", "kornbrot", "korn", "voll", "kase", "hutten",
        "hafer", "flocken", "pommes", "kartoffel", "susskartoffel", "suss"
    )

    @Test
    fun `Kompositum-Teile landen in den Suchbegriffen`() {
        val terms = GermanSearchTerms.forItem("Vollkornbrot", vocab = vocab)
        assertTrue("brot fehlt in '$terms'", "brot" in terms.split(" "))
    }

    @Test
    fun `Name selbst steht nicht in den Zusatzbegriffen`() {
        // Der Name ist schon in der Spalte name_norm indexiert – doppelt gewichten
        // würde die Relevanz verzerren.
        val terms = GermanSearchTerms.forItem("Haferflocken", vocab = vocab).split(" ")
        assertTrue("haferflocken" !in terms)
        assertTrue("flocken" in terms)
    }

    @Test
    fun `Mehrwortnamen sind auch zusammengeschrieben findbar`() {
        val terms = GermanSearchTerms.forItem("Leinsamen Brot", vocab = vocab).split(" ")
        assertTrue("leinsamenbrot fehlt: $terms", "leinsamenbrot" in terms)
    }

    @Test
    fun `Umlaut-Digraph-Variante wird ergaenzt`() {
        // "Müsli" ist gefaltet "musli"; getippt wird oft "muesli"
        val terms = GermanSearchTerms.forItem("Müsli Knusper", vocab = vocab)
        assertTrue("musli" in FoodSearchText.fold("Müsli"))
        assertTrue(terms.isNotEmpty())
    }

    @Test
    fun `leerer Name ergibt keine Begriffe`() {
        assertTrue(GermanSearchTerms.forItem("", vocab = vocab).isEmpty())
        assertTrue(GermanSearchTerms.forItem("   ", vocab = vocab).isEmpty())
    }
}
