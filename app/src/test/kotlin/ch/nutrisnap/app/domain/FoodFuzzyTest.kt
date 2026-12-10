package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodFuzzyTest {

    private fun food(name: String, brand: String? = null) = FoodItem(
        name = name, brand = brand, barcode = null,
        calories = 100f, protein = 5f, carbs = 10f, fat = 2f,
        source = FoodSource.OPEN_FOOD_FACTS
    )

    // ── Editierdistanz ────────────────────────────────────────────────────────

    @Test
    fun distanzBrichtFruehAb() {
        assertEquals(0, FoodFuzzy.distance("brokkoli", "brokkoli", 2))
        assertEquals(1, FoodFuzzy.distance("brokoli", "brokkoli", 2))
        // Über der Grenze wird nur max+1 zurückgegeben, nicht der echte Abstand
        assertTrue(FoodFuzzy.distance("apfel", "zwiebel", 1) > 1)
    }

    @Test
    fun kurzeWoerterVertragenKeineAbweichung() {
        assertEquals(0, FoodFuzzy.tolerance(4))
        assertEquals(1, FoodFuzzy.tolerance(6))
        assertEquals(2, FoodFuzzy.tolerance(10))
    }

    // ── Tippfehler ────────────────────────────────────────────────────────────

    @Test
    fun typischeTippfehlerTreffen() {
        assertTrue(FoodFuzzy.matchesAll(listOf("brokoli"), "Brokkoli"))
        assertTrue(FoodFuzzy.matchesAll(listOf("joghrt"), "Joghurt natur"))
        assertTrue(FoodFuzzy.matchesAll(listOf("zuchini"), "Zucchini"))
        assertTrue(FoodFuzzy.matchesAll(listOf("spagetti"), "Spaghetti"))
    }

    @Test
    fun andereLebensmittelTreffenNicht() {
        assertFalse(FoodFuzzy.matchesAll(listOf("apfel"), "Zwiebel"))
        assertFalse(FoodFuzzy.matchesAll(listOf("reis"), "Brot"))
        // Kurze Wörter dürfen nicht ineinander laufen
        assertFalse(FoodFuzzy.matchesAll(listOf("mehl"), "Mohn"))
    }

    @Test
    fun alleTokensMuessenTreffen() {
        assertTrue(FoodFuzzy.matchesAll(listOf("griechischer", "joghrt"), "Griechischer Joghurt"))
        assertFalse(FoodFuzzy.matchesAll(listOf("griechischer", "kaese"), "Griechischer Joghurt"))
    }

    // ── Pluralformen ──────────────────────────────────────────────────────────

    @Test
    fun stemTrenntFlexionsendung() {
        assertEquals("tomat", FoodSearchText.stem("tomaten"))
        assertEquals("brot", FoodSearchText.stem("brote"))
        assertEquals("apfelsin", FoodSearchText.stem("apfelsinen"))
        // Zu kurz zum Abtrennen
        assertNull(FoodSearchText.stem("eis"))
        assertNull(FoodSearchText.stem("reis"))
    }

    @Test
    fun matchQueriesEnthaeltStammform() {
        val q = FoodSearchText.matchQueries("tomaten")
        assertTrue(q.contains("tomaten*"))
        assertTrue(q.contains("tomat*"))
    }

    @Test
    fun fuzzyPrefixNurAbVierZeichen() {
        assertEquals("bro*", FoodSearchText.fuzzyPrefixQuery("brokoli"))
        assertEquals("gri* jog*", FoodSearchText.fuzzyPrefixQuery("griechischer joghrt"))
        assertNull(FoodSearchText.fuzzyPrefixQuery("ei"))
    }

    // ── Zusammenspiel mit dem Ranking ─────────────────────────────────────────

    @Test
    fun naeherungstrefferKommtDurchDenFilterAberHinterExaktem() {
        val tokens = FoodSearchText.tokens("brokoli")
        val fuzzy = food("Brokkoli")
        assertTrue(FoodRanker.isWeakOrBetter(fuzzy, tokens))
        assertFalse("Näherung darf nicht als starker Treffer gelten",
            FoodRanker.isStrong(fuzzy, tokens))

        val exakt = food("Brokoli Hofladen")
        assertTrue(FoodRanker.score(exakt, tokens) > FoodRanker.score(fuzzy, tokens))
    }

    @Test
    fun fremdesLebensmittelBleibtGefiltert() {
        val tokens = FoodSearchText.tokens("brokoli")
        assertFalse(FoodRanker.isWeakOrBetter(food("Zwiebel"), tokens))
    }
}
