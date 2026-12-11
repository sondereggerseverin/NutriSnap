package ch.nutrisnap.app.domain

/**
 * Baut die zusätzlichen Suchbegriffe, die neben Name und Marke in den Volltextindex
 * wandern (Spalte `terms` in [ch.nutrisnap.app.data.db.FoodSearchIndex]).
 *
 * Damit wandert die deutsche Morphologie in die **Daten** statt in die Abfrage:
 * "Süsskartoffelpommes" wird beim Indexieren in "susskartoffel pommes kartoffel"
 * zerlegt, also findet die Anfrage "pommes" den Eintrag ohne dass die Suche raten
 * muss, wie der Nutzer ein Kompositum zerlegt. Vorher versuchte
 * `FoodSearchRepository` genau das mit handgepflegten Wortlisten – für ein paar
 * Dutzend Begriffe, bei 285 000 Produkten also für den Bruchteil eines Prozents.
 *
 * Alle Begriffe sind gefaltet ([FoodSearchText.fold]) und passen damit zur
 * SQL-Normalisierung des Index.
 */
object GermanSearchTerms {

    /** Mehr bringt keine Trefferqualität, bläht aber den Index auf. */
    private const val MAX_TERMS = 12

    /**
     * Zusatzbegriffe für ein Produkt. [vocab] kommt aus dem Katalog selbst
     * ([ch.nutrisnap.app.data.db.SearchVocab]); ohne Vokabular entfällt nur die
     * Kompositum-Zerlegung, Synonyme und Digraph-Varianten bleiben.
     */
    fun forItem(name: String, brand: String? = null, vocab: Set<String> = emptySet()): String {
        val words = FoodSearchText.tokens(name, max = 12)
        if (words.isEmpty()) return ""
        val out = LinkedHashSet<String>()

        for (w in words) {
            if (w.length >= CompoundSplitter.MIN_COMPOUND) {
                out.addAll(CompoundSplitter.split(w, vocab))
            }
            // "muesli" ↔ "müsli": Schreibweisen mit und ohne Umlaut-Digraph
            val collapsed = FoodSearchText.collapseDigraphs(w)
            if (collapsed != w && collapsed.length >= 3) out += collapsed
            // Regionalismen und Sprachvarianten ("poulet" → "hähnchen", "chicken").
            // SearchUtils.normalize faltet ä→ae, FoodSearchText.fold ä→a; die
            // Synonym-Schlüssel liegen in der ae-Form, deshalb beide Varianten fragen.
            for (key in setOf(w, SearchUtils.normalize(w))) {
                SearchUtils.synonymsOf(key).take(3).forEach { out += FoodSearchText.fold(it) }
            }
        }

        // Mehrwort-Namen auch zusammengeschrieben finden: "Leinsamen Brot" ← "leinsamenbrot"
        if (words.size in 2..3) {
            val joined = words.joinToString("")
            if (joined.length <= 28) out += joined
        }

        brand?.let { b ->
            FoodSearchText.tokens(b, max = 3).forEach { bw ->
                if (bw.length >= CompoundSplitter.MIN_COMPOUND) {
                    out.addAll(CompoundSplitter.split(bw, vocab))
                }
            }
        }

        out.removeAll(words.toSet())
        return out.filter { it.length >= 3 }.take(MAX_TERMS).joinToString(" ")
    }
}
