package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NutrientReferenceDataTest {

    @Test
    fun jederReferenzwertHatMetadaten() {
        (NRV_REFERENCE.keys + ORIENTATION_REFERENCE.keys).forEach { key ->
            assertNotNull("Kein MICRO_META-Eintrag für $key", MICRO_META[key])
        }
    }

    @Test
    fun richtwerteUeberschneidenSichNichtMitNrv() {
        // Sonst würde die Anzeige für denselben Nährstoff zwei Prozentwerte kennen
        // und je nach Reihenfolge einen anderen nehmen.
        val overlap = NRV_REFERENCE.keys intersect ORIENTATION_REFERENCE.keys
        assertTrue("Doppelt definiert: $overlap", overlap.isEmpty())
    }

    @Test
    fun highlightNaehrstoffeHabenEinenReferenzwert() {
        MICRO_HIGHLIGHT.forEach { key ->
            val ref = NRV_REFERENCE[key] ?: ORIENTATION_REFERENCE[key]
            assertNotNull("Kein Referenzwert für $key", ref)
            assertTrue("Referenzwert für $key muss positiv sein", (ref ?: 0f) > 0f)
        }
    }

    @Test
    fun highlightNaehrstoffeSindTeilVonMicroOther() {
        // NutrientBreakdown zieht sie aus der Gruppe "Weitere" heraus; stehen sie dort
        // nicht drin, tauchen sie doppelt oder gar nicht auf.
        MICRO_HIGHLIGHT.forEach { key ->
            assertTrue("$key fehlt in MICRO_OTHER", key in MICRO_OTHER)
        }
    }

    @Test
    fun gruppenSindDisjunkt() {
        assertTrue((MICRO_VITAMINS intersect MICRO_MINERALS.toSet()).isEmpty())
        assertTrue((MICRO_VITAMINS intersect MICRO_OTHER.toSet()).isEmpty())
        assertTrue((MICRO_MINERALS intersect MICRO_OTHER.toSet()).isEmpty())
    }

    @Test
    fun richtwerteInGrammWieNrv() {
        // Alle Rohwerte sind in Gramm – 30 g Ballaststoffe, 6 g Salz.
        assertEquals(30f, ORIENTATION_REFERENCE.getValue("fiber"), 0.001f)
        assertEquals(6f, ORIENTATION_REFERENCE.getValue("salt"), 0.001f)
        // Gegenprobe NRV: Vitamin C sind 80 mg = 0.08 g
        assertEquals(0.08f, NRV_REFERENCE.getValue("vitaminC"), 0.0001f)
    }

    @Test
    fun keinErfundenerNrvFuerSpurenelemente() {
        listOf("vanadium", "tin", "arsenic", "rubidium").forEach { key ->
            assertFalse("$key hat keinen offiziellen EU-NRV", NRV_REFERENCE.containsKey(key))
        }
    }
}
