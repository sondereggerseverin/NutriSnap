package ch.nutrisnap.app.domain

/**
 * Text-Normalisierung für die Lebensmittelsuche. MUSS zur SQL-Normalisierung in
 * [ch.nutrisnap.app.data.db.FoodSearchIndex] passen (ä/ö/ü → a/o/u, ß → ss).
 */
object FoodSearchText {
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** Kleinschreibung + Umlaut-Faltung (ä→a, ö→o, ü→u, ß→ss). */
    fun fold(text: String): String = text.lowercase()
        .replace('ä', 'a').replace('ö', 'o').replace('ü', 'u')
        .replace("ß", "ss")

    /** Gefaltete Wörter (an allen Nicht-Buchstaben/-Ziffern getrennt), max. [max] Stück. */
    fun tokens(text: String, max: Int = 6): List<String> =
        fold(text).split(SEPARATORS).filter { it.isNotBlank() }.take(max)

    /** "aepfel" → "apfel", "muesli" → "musli": Schreibweise ohne Umlaut-Digraph. */
    fun collapseDigraphs(token: String): String =
        token.replace("ae", "a").replace("oe", "o").replace("ue", "u")

    /**
     * Deutsche Flexionsendung abtrennen, damit die Präfixsuche auch rückwärts greift:
     * „tomate*" findet „Tomaten", aber „tomaten*" fand „Tomate" nicht. Gestrippt wird
     * nur, wenn mindestens drei Zeichen übrig bleiben.
     */
    fun stem(token: String): String? {
        // Zweibuchstabige Endungen sind eindeutiger ("tomaten" → "tomat"); einzelne
        // Buchstaben nur bei längeren Wörtern abtrennen, sonst wird aus "Reis" ein "rei".
        for ((suffix, minRest) in SUFFIXES) {
            if (token.length - suffix.length >= minRest && token.endsWith(suffix)) {
                return token.dropLast(suffix.length)
            }
        }
        return null
    }

    private val SUFFIXES = listOf(
        "en" to 3, "er" to 3, "es" to 3,
        "n" to 4, "e" to 4, "s" to 4
    )

    /**
     * FTS4-Anfragen (reines AND aus Präfix-Tokens, ohne OR/Klammern – deren Semantik hängt
     * vom SQLite-Build ab). Zweite Anfrage nur, wenn die Digraph-Variante abweicht.
     * Tokens < 2 Zeichen werden ausgelassen (zu unspezifisch für Präfixsuche).
     */
    fun matchQueries(query: String): List<String> {
        val t = tokens(query).filter { it.length >= 2 }
        if (t.isEmpty()) return emptyList()
        val primary = t.joinToString(" ") { "$it*" }
        val out = linkedSetOf(primary)
        val alt = t.map { collapseDigraphs(it) }.filter { it.length >= 2 }
        if (alt.size == t.size) out += alt.joinToString(" ") { "$it*" }
        val stemmed = t.map { stem(it) ?: it }
        if (stemmed != t) out += stemmed.joinToString(" ") { "$it*" }
        return out.toList()
    }

    /**
     * Verkürzte Präfixe für die Tippfehler-Suche: „brokoli" → „bro", damit „Brokkoli"
     * überhaupt als Kandidat auftaucht. Nur Tokens ab vier Zeichen, sonst wird die
     * Kandidatenmenge beliebig.
     */
    fun fuzzyPrefixQuery(query: String, prefixLen: Int = 3): String? {
        val t = tokens(query).filter { it.length >= 4 }
        if (t.isEmpty()) return null
        return t.joinToString(" ") { "${it.take(prefixLen)}*" }
    }
}

/**
 * Näherungsvergleich für die Lebensmittelsuche: findet Treffer trotz Tippfehler.
 *
 * Bis hierher brachte ein Tippfehler **null** Ergebnisse: die FTS-Präfixsuche
 * verfehlte, der LIKE-Fallback ebenfalls, und [SearchUtils.fuzzyMatch] hing nur im
 * Rezept-Analyzer. „brokoli", „joghrt" oder „zuchini" waren damit nicht findbar.
 */
object FoodFuzzy {

    /** Erlaubte Editierdistanz nach Wortlänge – kurze Wörter vertragen kaum Abweichung. */
    fun tolerance(length: Int): Int = when {
        length <= 4 -> 0
        length <= 6 -> 1
        length <= 10 -> 2
        else -> 3
    }

    /**
     * Levenshtein mit früher Abbruchgrenze. Zwei Zeilen statt Matrix: bei 400 Kandidaten
     * × mehreren Wörtern zählt das.
     */
    fun distance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > max) return max + 1
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }

    /** Trifft [token] eines der [words] näherungsweise (inkl. Präfix-Treffer)? */
    fun matchesWord(token: String, words: List<String>): Boolean {
        val tol = tolerance(token.length)
        for (w in words) {
            if (w.startsWith(token)) return true
            // Umgekehrt (Anfrage länger als das Namenswort) nur bei fast gleicher Länge:
            // sonst galt "Mandelmus weiss" als Treffer für "weisswurst".
            if (token.startsWith(w) && w.length >= token.length - tol) return true
            if (tol == 0) continue
            if (distance(token, w, tol) <= tol) return true
            // Tippfehler in einem langen Produktnamen: nur den gleich langen Anfang vergleichen
            if (w.length > token.length + tol) {
                val head = w.substring(0, (token.length + tol).coerceAtMost(w.length))
                if (distance(token, head, tol) <= tol) return true
            }
        }
        return false
    }

    /** Treffen alle Query-Tokens näherungsweise ein Wort des Namens? */
    fun matchesAll(queryTokens: List<String>, name: String): Boolean {
        if (queryTokens.isEmpty()) return false
        val words = FoodSearchText.tokens(name, max = 40)
        if (words.isEmpty()) return false
        return queryTokens.all { matchesWord(it, words) }
    }
}
