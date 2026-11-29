package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.FoodItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortionUnitsTest {

    private fun food(name: String, serving: Float = 100f, unit: String = "g") =
        FoodItem(name = name, calories = 150f, protein = 12f, carbs = 1f, fat = 11f, servingSize = serving, servingUnit = unit)

    @Test
    fun `Eier werden als Ei zu 55 g gezaehlt`() {
        val u = PortionUnits.forFood(food("Eier"))
        assertEquals("Ei", u.singular)
        assertEquals("Eier", u.plural)
        assertEquals(55f, u.gramsPerUnit)
        assertEquals(165f, PortionUnits.gramsFor(3f, u))
    }

    @Test
    fun `Produkt-Portion aus der Quelle hat Vorrang`() {
        val u = PortionUnits.forFood(food("Proteinriegel", serving = 50f))
        assertEquals("Portion", u.singular)
        assertEquals(50f, u.gramsPerUnit)
        assertEquals(0.5f, u.step)
        assertFalse(u.estimated)
    }

    @Test
    fun `Obst und Gemuese zaehlen als mittleres Stueck`() {
        val u = PortionUnits.forFood(food("Apfel"))
        assertEquals("Stück", u.singular)
        assertEquals(150f, u.gramsPerUnit)
    }

    @Test
    fun `Unbekanntes Lebensmittel nutzt zuletzt verwendete Menge sonst 100 g`() {
        assertEquals(80f, PortionUnits.forFood(food("Xyz"), rememberedGrams = 80f).gramsPerUnit)
        assertEquals(100f, PortionUnits.forFood(food("Xyz")).gramsPerUnit)
    }

    @Test
    fun `Stepper rastet auf volle Einheiten ein`() {
        val ei = PortionUnit("Ei", "Eier", 55f)
        assertEquals(110f, PortionUnits.stepUp(55f, ei))
        assertEquals(110f, PortionUnits.stepUp(80f, ei))   // 1,45 Eier -> 2 Eier
        assertEquals(55f, PortionUnits.stepDown(110f, ei))
        assertEquals(55f, PortionUnits.stepDown(80f, ei))  // 1,45 -> 1
        assertEquals(55f, PortionUnits.stepDown(55f, ei))  // nie unter 1 Einheit
    }

    @Test
    fun `Halbe Portionen`() {
        val p = PortionUnit("Portion", "Portionen", 50f, step = 0.5f)
        assertEquals(75f, PortionUnits.stepUp(50f, p))
        assertEquals(25f, PortionUnits.stepDown(50f, p))
        assertEquals(25f, PortionUnits.stepDown(25f, p))
    }

    @Test
    fun `Beschriftung mit Singular Plural und Komma`() {
        val ei = PortionUnit("Ei", "Eier", 55f)
        assertEquals("1 Ei", PortionUnits.label(1f, ei))
        assertEquals("2 Eier", PortionUnits.label(2f, ei))
        assertEquals("1,5 Eier", PortionUnits.label(1.5f, ei))
        assertEquals("0,5 Eier", PortionUnits.label(0.5f, ei))
    }

    @Test
    fun `Gramm-Text ist parsebar`() {
        assertEquals("110", PortionUnits.gramsText(110f))
        assertEquals("49.5", PortionUnits.gramsText(49.5f))
        assertTrue(parseGramsInput(PortionUnits.gramsText(49.5f)) == 49.5f)
    }
}
