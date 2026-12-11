package ch.nutrisnap.app.domain

/**
 * Zerlegt deutsche Komposita anhand eines Vokabulars, das aus dem Katalog selbst
 * gewonnen wird (siehe [ch.nutrisnap.app.data.db.SearchVocab]) – statt anhand einer
 * handgepflegten Suffix-Liste.
 *
 * Vorgehen: zuerst eine **vollständige** Zerlegung in bekannte Wörter
 * ([segments]) – jedes Teilwort muss im Vokabular stehen, sonst gilt die Zerlegung
 * nicht. Das hält Unsinn draussen: "Haferflocken" wird zu "hafer"+"flocken", aber
 * "flocken" selbst nicht weiter zu "floc"+"ken". Erst wenn gar keine vollständige
 * Zerlegung existiert, wird ein bekanntes Wort am Ende oder Anfang abgeschält
 * ([peel]) und der unbekannte Rest stehen gelassen.
 *
 * Die Zerlegung wird rekursiv fortgesetzt, auch wenn ein Teil selbst im Vokabular
 * steht: "Vollkornbrot" ergibt "voll", "kornbrot", "korn", "brot" – sonst wäre
 * "brot" nicht als Suchbegriff erreichbar, weil "kornbrot" als ganzes Wort bekannt
 * ist.
 *
 * Erwartet gefaltete Tokens (Kleinschreibung, ä→a; siehe [FoodSearchText.fold]).
 */
object CompoundSplitter {

    /** Kürzere Vokabeln trennen zu aggressiv ("ei" in "Eis", "tee" in "Teewurst"). */
    const val MIN_SEGMENT = 4

    /** Darunter lohnt keine Zerlegung – das Wort ist selbst schon ein Suchbegriff. */
    const val MIN_COMPOUND = 8

    /** Begrenzt Laufzeit und Index-Grösse bei Ketten wie "Vollkorntoastbrotscheiben". */
    const val MAX_SEGMENTS = 4

    /** Längstes sinnvolles Teilwort – begrenzt die Schleifen bei sehr langen Namen. */
    private const val MAX_LOOKUP = 24

    /** Fugenelemente zwischen zwei Teilwörtern ("rinder|s|teak", "schweine|braten"). */
    private val LINKING = listOf("es", "en", "er", "s", "n", "e")

    /**
     * Liefert die erkannten Teilwörter von [token] (ohne das Token selbst), oder eine
     * leere Liste, wenn keine Zerlegung möglich ist.
     */
    fun split(token: String, vocab: Set<String>): List<String> {
        if (token.length < MIN_COMPOUND || vocab.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        expand(token, vocab, out, depth = 0)
        if (out.isEmpty()) peel(token, vocab, out, depth = 0)
        out.remove(token)
        return out.toList()
    }

    /**
     * Vollständige Zerlegung in mindestens zwei bekannte Wörter, oder `null`.
     *
     * Dynamische Programmierung von links: `best[i]` ist die kürzeste bekannte
     * Zerlegung der ersten `i` Zeichen. Das ganze Wort als einzige Lösung ist
     * ausgeschlossen – sonst zerfiele "kornbrot" nie in "korn"+"brot", weil es
     * selbst im Vokabular steht.
     */
    fun segments(word: String, vocab: Set<String>): List<String>? {
        val n = word.length
        val best = arrayOfNulls<List<String>>(n + 1)
        best[0] = emptyList()
        for (i in 0 until n) {
            val prefixSolution = best[i] ?: continue
            val hi = minOf(n - i, MAX_LOOKUP)
            for (len in hi downTo MIN_SEGMENT) {
                val j = i + len
                val part = word.substring(i, j)
                if (part !in vocab) continue
                if (i == 0 && j == n) continue // ganzes Wort ist keine Zerlegung
                val candidate = prefixSolution + part
                if (best[j] == null || best[j]!!.size > candidate.size) best[j] = candidate
                if (j == n) continue
                // Fugenelement überspringen und dahinter weitersuchen
                for (l in LINKING) {
                    val k = j + l.length
                    if (k < n && word.regionMatches(j, l, 0, l.length) && n - k >= MIN_SEGMENT) {
                        if (best[k] == null || best[k]!!.size > candidate.size) best[k] = candidate
                    }
                }
            }
        }
        return best[n]?.takeIf { it.size >= 2 }
    }

    private fun expand(word: String, vocab: Set<String>, out: MutableSet<String>, depth: Int) {
        if (depth >= MAX_SEGMENTS) return
        val parts = segments(word, vocab) ?: return
        for (p in parts) {
            out.add(p)
            expand(p, vocab, out, depth + 1)
        }
    }

    /**
     * Rückfall ohne vollständige Zerlegung: bekanntes Wort am Ende (deutsche
     * Komposita sind kopffinal) oder am Anfang abschälen. Treffer in der Wortmitte
     * werden bewusst nicht akzeptiert – "Preiselbeere" enthält "reis", ist aber
     * keine Reis-Sorte.
     */
    private fun peel(rest: String, vocab: Set<String>, out: MutableSet<String>, depth: Int) {
        if (depth >= MAX_SEGMENTS || rest.length < MIN_SEGMENT) return
        longestSuffix(rest, vocab)?.let { suffix ->
            out.add(suffix)
            expand(suffix, vocab, out, depth + 1)
            val head = rest.dropLast(suffix.length)
            val trimmed = trimLinking(head)
            for (cand in listOf(head, trimmed)) {
                if (cand.length >= MIN_SEGMENT && cand in vocab) {
                    out.add(cand)
                    return
                }
            }
            peel(head, vocab, out, depth + 1)
            return
        }
        longestPrefix(rest, vocab)?.let { prefix ->
            out.add(prefix)
            val tail = rest.drop(prefix.length)
            if (tail.length >= MIN_SEGMENT && tail in vocab) out.add(tail)
        }
    }

    private fun longestPrefix(s: String, vocab: Set<String>): String? {
        for (len in minOf(s.length - 1, MAX_LOOKUP) downTo MIN_SEGMENT) {
            val candidate = s.substring(0, len)
            if (candidate in vocab) return candidate
        }
        return null
    }

    private fun longestSuffix(s: String, vocab: Set<String>): String? {
        for (len in minOf(s.length - 1, MAX_LOOKUP) downTo MIN_SEGMENT) {
            val candidate = s.substring(s.length - len)
            if (candidate in vocab) return candidate
        }
        return null
    }

    private fun trimLinking(head: String): String {
        for (l in LINKING) {
            if (head.length - l.length >= MIN_SEGMENT && head.endsWith(l)) {
                return head.dropLast(l.length)
            }
        }
        return head
    }
}
