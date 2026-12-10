package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Echte Suchfälle aus der App. Jeder Test beschreibt, was der Nutzer eintippt und was
 * oben stehen muss – inklusive der Fälle, die früher Unsinn geliefert haben.
 */
class FoodSearchRelevanceTest {

    private fun food(
        name: String, brand: String? = null, barcode: String? = null,
        kcal: Float? = 150f, popularity: Int = 0, timesUsed: Int = 0,
        source: FoodSource = FoodSource.OPEN_FOOD_FACTS
    ) = FoodItem(
        name = name, brand = brand, barcode = barcode,
        calories = kcal, protein = 10f, carbs = 5f, fat = 8f,
        source = source, popularity = popularity, timesUsed = timesUsed
    )

    private fun results(items: List<FoodItem>, query: String) =
        FoodRanker.searchResults(items, query).map { it.name }

    // ── Der Auslöser: "weisswurst" ───────────────────────────────────────────

    private val wurstKatalog = listOf(
        food("Mandelmus weiß", "Alnatura", "1", 673f, popularity = 20, timesUsed = 3),
        food("Mandelmus weiss", "dmBio", "2", 653f, popularity = 15),
        food("Balsamico-Essig, weiß", "Hengstenberg", "3", 102f, timesUsed = 5),
        food("Kokos Blaubeere (Weiß)", "Red Bull", "4", 45f, popularity = 80),
        food("LES GRANDES 32% MANDEL weiss", "Lindt", "5", 590f),
        food("Weißwurst", kcal = 267f, popularity = 40),
        food("Münchner Weißwurst", "Lidl", "6", 184f, popularity = 30),
        food("Weißwurst", "Aldi", "7", 160f),
        food("Weißwurstsenf", "Händlmaier", "8", 225f),
        food("Weisswurst", "Purland", "9", 166f)
    )

    @Test
    fun weisswurst_liefertNurWuerste() {
        val r = results(wurstKatalog, "weisswurst")
        assertEquals("Weißwurst", r.first())
        assertTrue("Alle Treffer müssen Wurst sein, war: $r", r.all { it.contains("wurst", true) })
        assertFalse(r.any { it.contains("Mandel", true) })
        assertFalse(r.any { it.contains("Balsamico", true) })
        assertFalse(r.any { it.contains("Blaubeere", true) })
    }

    @Test
    fun weisswurst_mitScharfemSUndOhneFindetDasGleiche() {
        assertEquals(results(wurstKatalog, "weisswurst"), results(wurstKatalog, "weißwurst"))
    }

    @Test
    fun muenchnerWeisswurst_spezifischerTrefferZuerst() {
        val r = results(wurstKatalog, "münchner weisswurst")
        assertEquals("Münchner Weißwurst", r.first())
        // Die übrigen Weisswürste dürfen als Auffüllung folgen
        assertTrue(r.size > 1)
    }

    @Test
    fun ganzesWortSchlaegtWortanfang() {
        // "Münchner Weißwurst" ist näher an der Anfrage als die Senf-Variante
        val r = results(
            listOf(
                food("Weißwurstsenf", "Händlmaier", "1", 225f),
                food("Münchner Weißwurst", "Lidl", "2", 184f, popularity = 30)
            ),
            "weisswurst"
        )
        assertEquals(listOf("Münchner Weißwurst", "Weißwurstsenf"), r)
    }

    @Test
    fun weiss_alleinDarfBreitSuchen() {
        val r = results(wurstKatalog, "weiss")
        assertTrue("Bei 'weiss' ist Mandelmus ein legitimer Treffer", r.any { it.contains("Mandelmus") })
    }

    @Test
    fun kurzesNamenswortIstKeinTrefferFuerLangeAnfrage() {
        val tokens = FoodSearchText.tokens("weisswurst")
        assertFalse(FoodRanker.isWeakOrBetter(food("Mandelmus weiss"), tokens))
        assertFalse(FoodFuzzy.matchesAll(listOf("weisswurst"), "Mandelmus weiss"))
        // umgekehrt bleibt die normale Präfixsuche erhalten
        assertTrue(FoodFuzzy.matchesAll(listOf("weiss"), "Weisswurst"))
    }

    // ── Deckung allgemein ────────────────────────────────────────────────────

    @Test
    fun jedesAnfragewortMussVorkommen() {
        val items = listOf(
            food("Griechischer Joghurt"),
            food("Joghurt natur"),
            food("Griechischer Salat")
        )
        assertEquals(listOf("Griechischer Joghurt"), results(items, "griechischer joghurt").take(1))
        assertEquals(
            FoodRanker.RELEVANCE_PARTIAL,
            FoodRanker.relevance(food("Joghurt natur"), FoodSearchText.tokens("griechischer joghurt"))
        )
    }

    @Test
    fun zusammengeschriebenFindetGetrenntGeschriebenes() {
        val items = listOf(food("Leinsamen Brot"), food("Weissbrot"), food("Leinsamen"))
        assertEquals("Leinsamen Brot", results(items, "leinsamenbrot").first())
        assertFalse(results(items, "leinsamenbrot").contains("Weissbrot"))
    }

    @Test
    fun getrenntGeschriebenFindetZusammengeschriebenes() {
        val items = listOf(food("Süsskartoffelpommes"), food("Pommes"))
        assertEquals("Süsskartoffelpommes", results(items, "süsskartoffel pommes").first())
    }

    @Test
    fun teilwortTrefferStehtHinterGanzemWort() {
        val r = results(listOf(food("Weißwurstsenf"), food("Weißwurst")), "weisswurst")
        assertEquals(listOf("Weißwurst", "Weißwurstsenf"), r)
    }

    @Test
    fun kurzeAnfrageTrifftNichtMittenImWort() {
        // "ei" darf nicht jedes "Speiseeis"/"Reis" einsammeln
        val tokens = FoodSearchText.tokens("ei")
        assertFalse(FoodRanker.isWeakOrBetter(food("Reis"), tokens))
        assertFalse(FoodRanker.isWeakOrBetter(food("Speiseeis"), tokens))
        assertTrue(FoodRanker.isStrong(food("Ei"), tokens))
        assertTrue(FoodRanker.isStrong(food("Eiweiss Pulver"), tokens))
    }

    @Test
    fun markeAlleinIstSchwaecherAlsName() {
        val items = listOf(
            food("Haferdrink", "Oatly", "1"),
            food("Oatly Barista", "Oatly", "2")
        )
        assertEquals("Oatly Barista", results(items, "oatly").first())
    }

    // ── Tippfehler ───────────────────────────────────────────────────────────

    @Test
    fun tippfehlerFindetTrotzdem() {
        assertEquals("Brokkoli", results(listOf(food("Brokkoli"), food("Zwiebel")), "brokoli").first())
        assertEquals("Zucchini", results(listOf(food("Zucchini"), food("Zwiebel")), "zuchini").first())
        assertEquals("Spaghetti", results(listOf(food("Spaghetti"), food("Reis")), "spagetti").first())
    }

    @Test
    fun exakterTrefferVerdraengtNaeherung() {
        val items = listOf(
            food("Brokkoli"), food("Brokkoli Röschen"), food("Brokkoli tiefgekühlt"),
            food("Brokkoli Bio"), food("Brokkolicremesuppe"), food("Brokoli Hofladen")
        )
        // Sechs saubere Treffer: der Näherungstreffer wird nicht mehr gebraucht
        val r = results(items, "brokkoli")
        assertFalse(r.contains("Brokoli Hofladen"))
    }

    @Test
    fun naeherungFuelltAufWennEsSonstLeerBliebe() {
        val r = results(listOf(food("Brokkoli"), food("Zwiebel"), food("Reis")), "brokoli")
        assertEquals(listOf("Brokkoli"), r)
    }

    // ── Reihenfolge ──────────────────────────────────────────────────────────

    @Test
    fun textschlagtNutzung() {
        val items = listOf(
            food("Zwiebelsuppe", timesUsed = 50, popularity = 100),
            food("Zwiebel")
        )
        assertEquals("Zwiebel", results(items, "zwiebel").first())
    }

    @Test
    fun beiGleichemTextEntscheidetNutzung() {
        val items = listOf(
            food("Vollkornbrot", "A", "1"),
            food("Vollkornbrot", "B", "2", timesUsed = 12)
        )
        assertEquals("B", FoodRanker.searchResults(items, "vollkornbrot").first().brand)
    }

    @Test
    fun favoritStehtGanzOben() {
        val items = listOf(
            food("Vollkornbrot", "A", "1", popularity = 90),
            food("Vollkornbrot", "B", "2")
        )
        val ranked = FoodRanker.searchResults(items, "vollkornbrot", setOf("vollkornbrot|b"))
        assertEquals("B", ranked.first().brand)
    }

    @Test
    fun eintraegeOhneNaehrwerteGanzNachUnten() {
        val leer = food("Weißwurst", "X", "1", kcal = null)
            .copy(protein = null, carbs = null, fat = null)
        val r = FoodRanker.searchResults(listOf(leer, food("Weißwurst Metzger")), "weisswurst")
        assertEquals("Weißwurst Metzger", r.first().name)
        assertEquals(null, r.last().calories)
    }

    @Test
    fun leereAnfrageLaesstListeUnveraendert() {
        val items = listOf(food("A"), food("B"))
        assertEquals(items.map { it.name }, FoodRanker.searchResults(items, "   ").map { it.name })
    }

    @Test
    fun nichtsPassendesBleibtLeer() {
        val r = results(listOf(food("Bratwurst"), food("Mandelmus weiss")), "himbeerjoghurt")
        assertTrue("Erwartet: keine Treffer, war $r", r.isEmpty())
    }
}
