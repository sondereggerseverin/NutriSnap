package ch.nutrisnap.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompoundSplitterTest {

    /** Ausschnitt, wie ihn SearchVocab aus den Katalognamen gewinnt (gefaltet). */
    private val vocab = setOf(
        "brot", "kornbrot", "korn", "voll", "kase", "hutten", "hafer", "flocken",
        "mager", "quark", "pommes", "kartoffel", "susskartoffel", "suss",
        "leinsamen", "lein", "samen", "protein", "riegel", "tomaten", "sauce",
        "apfel", "saft", "butter", "erdnuss", "beere", "preis", "rinder",
        "hackfleisch", "hack", "fleisch", "poulet", "brust", "filet", "brustfilet"
    )

    @Test
    fun `zerlegt bis zum Grundwort auch wenn ein Teil selbst bekannt ist`() {
        // "kornbrot" steht im Vokabular – trotzdem muss "brot" erreichbar bleiben,
        // sonst findet die Anfrage "brot" das Vollkornbrot nicht.
        val parts = CompoundSplitter.split("vollkornbrot", vocab)
        assertTrue("brot fehlt: $parts", "brot" in parts)
        assertTrue("korn fehlt: $parts", "korn" in parts)
        assertTrue("voll fehlt: $parts", "voll" in parts)
    }

    @Test
    fun `zerlegt mehrstufige Komposita`() {
        val parts = CompoundSplitter.split("susskartoffelpommes", vocab)
        assertTrue("pommes fehlt: $parts", "pommes" in parts)
        assertTrue("kartoffel fehlt: $parts", "kartoffel" in parts)
    }

    @Test
    fun `beruecksichtigt Fugenelemente`() {
        val parts = CompoundSplitter.split("rinderhackfleisch", vocab)
        assertTrue("fleisch fehlt: $parts", "fleisch" in parts)
        assertTrue("rinder fehlt: $parts", "rinder" in parts)
    }

    @Test
    fun `erfindet keine Teilwoerter in der Wortmitte`() {
        // "erdbeerjoghurt" ist unbekannt; "beere" steckt nicht als Wort darin,
        // und "reis" in "preiselbeere" darf nie als Treffer gelten.
        val parts = CompoundSplitter.split("preiselbeere", vocab)
        assertTrue("reis darf nicht auftauchen: $parts", "reis" !in parts)
    }

    @Test
    fun `laesst unbekannten Rest stehen statt zu raten`() {
        // Kein vollstaendiger Weg: "xyzbrot" -> "brot" abschaelen, "xyz" bleibt weg
        val parts = CompoundSplitter.split("knusperbrot", vocab)
        assertTrue("brot fehlt: $parts", "brot" in parts)
        assertTrue("kein erfundenes Teilwort: $parts", parts.all { it in vocab })
    }

    @Test
    fun `kurze Woerter und leeres Vokabular bleiben unberuehrt`() {
        assertEquals(emptyList<String>(), CompoundSplitter.split("brot", vocab))
        assertEquals(emptyList<String>(), CompoundSplitter.split("vollkornbrot", emptySet()))
    }

    @Test
    fun `segments verlangt mindestens zwei bekannte Teile`() {
        // "brotbrot" zerfaellt, "quarkxx" nicht
        assertEquals(listOf("brot", "brot"), CompoundSplitter.segments("brotbrot", vocab))
        assertEquals(null, CompoundSplitter.segments("quarkxx", vocab))
    }

    @Test
    fun `enthaelt das Ausgangswort nie selbst`() {
        val parts = CompoundSplitter.split("haferflocken", vocab)
        assertTrue(parts.isNotEmpty())
        assertTrue("haferflocken" !in parts)
    }
}
