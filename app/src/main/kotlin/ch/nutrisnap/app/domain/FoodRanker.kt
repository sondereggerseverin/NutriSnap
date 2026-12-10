package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource

/**
 * Relevanz und Reihenfolge der Lebensmittelsuche.
 *
 * Zwei Stufen, bewusst getrennt:
 *
 * 1. **Deckung** ([relevance]): Jedes Wort der Anfrage muss im Eintrag vorkommen –
 *    als ganzes Wort, Wortanfang, Teil des zusammengeschriebenen Namens, in der Marke
 *    oder näherungsweise (Tippfehler). Wird ein Wort gar nicht getroffen, ist der
 *    Eintrag kein Treffer. Genau daran scheiterte die alte Suche: „weisswurst" lieferte
 *    „Mandelmus weiss", weil ein kurzes Namenswort als Präfix der langen Anfrage zählte.
 *
 * 2. **Reihenfolge** ([score]): Der Textwert dominiert (×3), erst danach entscheiden
 *    eigene Nutzung, Beliebtheit und Datenqualität. Vorher konnte `timesUsed` allein
 *    bis zu +1000 Punkte geben und damit exakte Treffer überholen.
 *
 * Textwert: exakt 1000 · zusammengeschrieben gleich 980 · jedes Wort ganz enthalten 885
 * · beginnt mit der Anfrage 880 · sonst 300 + 5× schwächstes Anfragewort (ganzes Wort 100 · Wortanfang 85
 * · im Namen enthalten 70 · Marke 45 · Näherung 35) · Teildeckung bis 200.
 */
object FoodRanker {

    // Wie gut ein einzelnes Anfragewort im Eintrag steckt.
    private const val T_EXACT_WORD = 100
    private const val T_PREFIX_WORD = 85
    private const val T_COMPACT = 70
    private const val T_BRAND = 45
    private const val T_FUZZY = 35

    /** Ab dieser Trefferzahl reichen die vollwertigen Treffer; sonst wird aufgefüllt. */
    private const val MIN_FULL_HITS = 5

    /** Deckungsstufen. */
    const val RELEVANCE_NONE = -1
    const val RELEVANCE_PARTIAL = 0
    const val RELEVANCE_NEAR = 1
    const val RELEVANCE_FULL = 2

    private class Parsed(
        val words: List<String>,
        val joined: String,
        val compact: String,
        val brandWords: List<String>
    )

    private fun parse(item: FoodItem): Parsed {
        val words = FoodSearchText.tokens(item.name, max = 40)
        val joined = words.joinToString(" ")
        return Parsed(
            words = words,
            joined = joined,
            compact = joined.replace(" ", ""),
            brandWords = FoodSearchText.tokens(item.brand.orEmpty(), max = 10)
        )
    }

    private fun tokenScore(token: String, p: Parsed): Int = when {
        p.words.any { it == token } -> T_EXACT_WORD
        p.words.any { it.startsWith(token) } -> T_PREFIX_WORD
        // Erst ab drei Zeichen, sonst findet "ei" jedes "Speiseeis".
        token.length >= 3 && p.compact.contains(token) -> T_COMPACT
        p.brandWords.any { it.startsWith(token) } -> T_BRAND
        FoodFuzzy.matchesWord(token, p.words) -> T_FUZZY
        else -> 0
    }

    private fun tokenScores(p: Parsed, queryTokens: List<String>): List<Int> =
        queryTokens.map { tokenScore(it, p) }

    private fun textScore(p: Parsed, queryTokens: List<String>, scores: List<Int>): Int {
        if (queryTokens.isEmpty()) return 0
        val weakest = scores.minOrNull() ?: 0
        if (weakest == 0) {
            val hit = scores.count { it > 0 }
            return 200 * hit / queryTokens.size
        }
        val qJoined = queryTokens.joinToString(" ")
        val qCompact = qJoined.replace(" ", "")
        return when {
            p.joined == qJoined -> 1000
            p.compact == qCompact -> 980
            // Jedes Anfragewort steht als ganzes Wort im Namen ("Münchner Weißwurst")
            // – knapp stärker als ein blosser Wortanfang ("Weißwurstsenf"), den
            // Abstand macht die Strafe für zusätzliche Wörter.
            weakest == T_EXACT_WORD -> 885
            p.joined.startsWith("$qJoined ") || p.compact.startsWith(qCompact) -> 880
            else -> 300 + weakest * 5
        }
    }

    /** -1 kein Treffer · 0 Teildeckung · 1 nur Näherung/Marke · 2 jedes Wort im Namen. */
    fun relevance(item: FoodItem, queryTokens: List<String>): Int {
        if (queryTokens.isEmpty()) return RELEVANCE_FULL
        val scores = tokenScores(parse(item), queryTokens)
        val weakest = scores.minOrNull() ?: 0
        return when {
            weakest >= T_COMPACT -> RELEVANCE_FULL
            weakest > 0 -> RELEVANCE_NEAR
            scores.any { it > 0 } -> RELEVANCE_PARTIAL
            else -> RELEVANCE_NONE
        }
    }

    fun score(item: FoodItem, queryTokens: List<String>): Int {
        if (queryTokens.isEmpty()) return 0
        val p = parse(item)
        val scores = tokenScores(p, queryTokens)
        var s = textScore(p, queryTokens, scores) * 3

        // Gleichstand auflösen – nie den Textwert überstimmen (max. ~+200).
        s += minOf(item.timesUsed, 20) * 5
        s += item.popularity.coerceIn(0, 100) * 3 / 5
        s += item.completenessScore.coerceIn(0, 100) / 20
        if (item.brand.isNullOrBlank() && item.barcode.isNullOrBlank()) s += 25
        if (item.source == FoodSource.USDA || item.source == FoodSource.SWISS_FSVO ||
            item.source == FoodSource.BLS
        ) s += 10
        s -= minOf(30, p.joined.length / 3)
        // Je mehr Wörter über die Anfrage hinaus, desto unspezifischer der Eintrag:
        // "Kakaopulver" vor "Kakao schwach entölt - Bio".
        s -= minOf(60, (p.words.size - queryTokens.size).coerceAtLeast(0) * 15)

        val hasNutrition = (item.calories ?: 0f) > 0f || (item.protein ?: 0f) > 0f ||
            (item.carbs ?: 0f) > 0f || (item.fat ?: 0f) > 0f
        if (!hasNutrition) s -= 1500
        val b = item.brand.orEmpty().lowercase()
        if (b.contains("ki-gesch") || b.contains("ki-gericht")) s -= 900
        return s
    }

    fun score(item: FoodItem, query: String): Int =
        score(item, FoodSearchText.tokens(query))

    /**
     * Treffer auswählen: vollwertige zuerst; Näherungstreffer und Teildeckung füllen nur
     * auf, wenn es zu wenige gibt. So verdrängt „Weißwurst" alles Ungefähre, aber bei
     * einem Tippfehler bleibt trotzdem etwas übrig.
     */
    fun selectRelevant(items: List<FoodItem>, query: String): List<FoodItem> {
        val tokens = FoodSearchText.tokens(query)
        if (tokens.isEmpty()) return items
        val full = ArrayList<FoodItem>()
        val near = ArrayList<FoodItem>()
        val partial = ArrayList<FoodItem>()
        for (item in items) {
            when (relevance(item, tokens)) {
                RELEVANCE_FULL -> full += item
                RELEVANCE_NEAR -> near += item
                RELEVANCE_PARTIAL -> partial += item
            }
        }
        var pool = if (full.size >= MIN_FULL_HITS) full else full + near
        if (pool.size < MIN_FULL_HITS) pool = pool + partial
        return pool
    }

    /** [selectRelevant] + [rank] in einem Durchgang – der übliche Weg für die Suche. */
    fun searchResults(
        items: List<FoodItem>,
        query: String,
        favoriteKeys: Set<String> = emptySet()
    ): List<FoodItem> = rank(selectRelevant(items, query), query, favoriteKeys)

    /**
     * Sortiert absteigend: Favoriten, dann Score, dann kürzerer Name.
     * Filtert nicht – dafür ist [selectRelevant] da.
     */
    fun rank(
        items: List<FoodItem>,
        query: String,
        favoriteKeys: Set<String> = emptySet(),
    ): List<FoodItem> {
        val q = FoodSearchText.tokens(query)
        if (q.isEmpty()) {
            if (favoriteKeys.isEmpty()) return items
            return items.sortedWith(
                compareByDescending<FoodItem> { foodKey(it) in favoriteKeys }
                    .thenByDescending { it.timesUsed }.thenBy { it.name.length }
            )
        }
        return items
            .map { item ->
                var s = score(item, q)
                if (foodKey(item) in favoriteKeys) s += 10_000
                item to s
            }
            .sortedWith(
                compareByDescending<Pair<FoodItem, Int>> { it.second }
                    .thenBy { it.first.name.length }
            )
            .map { it.first }
    }

    private fun foodKey(item: FoodItem): String =
        "${item.name.trim().lowercase()}|${item.brand?.trim()?.lowercase() ?: ""}"

    /** Name ist die Anfrage oder beginnt damit. */
    fun isExactish(item: FoodItem, queryTokens: List<String>): Boolean {
        if (queryTokens.isEmpty()) return false
        val p = parse(item)
        return textScore(p, queryTokens, tokenScores(p, queryTokens)) >= 880
    }

    /** Jedes Anfragewort steckt im Namen (keine blosse Näherung). */
    fun isStrong(item: FoodItem, queryTokens: List<String>): Boolean =
        relevance(item, queryTokens) >= RELEVANCE_FULL

    /** Überhaupt ein Treffer – inklusive Tippfehler und Teildeckung. */
    fun isWeakOrBetter(item: FoodItem, queryTokens: List<String>): Boolean =
        relevance(item, queryTokens) >= RELEVANCE_PARTIAL
}
