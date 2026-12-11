package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.data.api.GroqFoodEstimatorApi
import ch.nutrisnap.app.data.api.NutritionixApi
import ch.nutrisnap.app.data.api.SwissFoodApi
import ch.nutrisnap.app.data.api.UsdaFoodApi
import ch.nutrisnap.app.data.db.FoodItemDao
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import ch.nutrisnap.app.data.db.FoodSearchIndex
import ch.nutrisnap.app.domain.FoodRanker
import ch.nutrisnap.app.domain.FoodSearchText
import ch.nutrisnap.app.domain.NutritionSanity
import ch.nutrisnap.app.domain.SearchUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow

class FoodSearchRepository(
    private val foodItemDao: FoodItemDao,
    private val usdaApi: UsdaFoodApi,
    private val nutritionixApi: NutritionixApi,
    private val openFoodFactsSearch: suspend (String) -> List<FoodItem>
) {

    /**
     * Lokal zuerst: der Katalog liegt mit ~285 000 Produkten auf dem Gerät, und der
     * Volltextindex liefert mit `bm25()` eine echte Relevanz
     * ([FoodSearchIndex]). Reichen die lokalen Treffer, fällt keine Netzrunde an.
     *
     * Komposita, Synonyme und Schreibvarianten stehen beim Indexieren in der Spalte
     * `terms` ([ch.nutrisnap.app.domain.GermanSearchTerms]) – die Suche muss also
     * nicht mehr raten, wie der Nutzer ein Wort zusammengeschrieben hat. Die früheren
     * Wortlisten in dieser Klasse (`swissGermanRoots`, `compoundSplitWords`,
     * `endingCorrections`) sind damit weg.
     */
    suspend fun search(query: String): List<FoodItem> {
        val queryTokens = FoodSearchText.tokens(query)
        if (queryTokens.isEmpty()) return emptyList()

        val local = localCandidates(query, queryTokens)
        if (isSelfSufficient(local, queryTokens)) {
            return assemble(local, query, queryTokens)
        }

        return coroutineScope {
            // Gestaffelt, nicht acht Calls parallel:
            // 1) OFF + Swiss  2) Synonym-Variante  3) USDA + Nutritionix  4) KI-Schätzung
            val offDeferred = async { runCatching { openFoodFactsSearch(query) }.getOrDefault(emptyList()) }
            val swissDeferred = async { runCatching { SwissFoodApi.search(query) }.getOrDefault(emptyList()) }
            var combined = local + swissDeferred.await() + offDeferred.await()

            // Externe Quellen führen hochdeutsche/englische Namen: "Poulet" findet dort
            // nichts, "Hähnchen" schon. Die Synonyme kommen aus SearchUtils, nicht aus
            // einer zweiten Liste hier.
            if (usableCount(combined, queryTokens) < ENOUGH_REMOTE) {
                val variant = SearchUtils.synonymsOf(SearchUtils.normalize(query)).firstOrNull()
                if (variant != null && !variant.equals(query, ignoreCase = true)) {
                    combined = combined + runCatching { openFoodFactsSearch(variant) }.getOrDefault(emptyList())
                }
            }

            // Reserve: englischsprachige Quellen. Bei einem deutschen Tippfehler finden
            // sie nichts, deshalb erst wenn auch lokal kaum etwas da ist.
            if (usableCount(combined, queryTokens) < MIN_BEFORE_RESERVE &&
                local.size < MIN_LOCAL_INSTEAD_OF_REMOTE
            ) {
                val usdaDeferred = async { runCatching { usdaApi.search(query) }.getOrDefault(emptyList()) }
                val nixDeferred = async {
                    runCatching { nutritionixApi.searchBranded(query) }.getOrDefault(emptyList())
                }
                combined = combined + usdaDeferred.await() + nixDeferred.await()
            }

            // Echte Treffer haben Vorrang vor der KI-Schätzung: bei "brokoli" würde sie
            // nur einen erfundenen Eintrag mit falschem Namen liefern.
            if (local.size < MIN_LOCAL_INSTEAD_OF_REMOTE &&
                combined.none { hasUsableNutrition(it) && FoodRanker.isStrong(it, queryTokens) }
            ) {
                GroqFoodEstimatorApi.estimate(query)?.let { combined = combined + it }
            }

            assemble(combined, query, queryTokens)
        }
    }

    /**
     * Kandidaten aus dem lokalen Index, bei Bedarf mit Tippfehler-Durchlauf. Schlägt
     * der Index fehl (alte DB, FTS nicht verfügbar), greifen die FTS/LIKE-Abfragen
     * des DAO.
     */
    private suspend fun localCandidates(query: String, queryTokens: List<String>): List<FoodItem> {
        val indexed = runCatching { FoodSearchIndex.candidates(foodItemDao, query) }
            .getOrDefault(emptyList())
        val base = indexed.ifEmpty { daoFallback(query) }

        val exact = base
            .distinctBy { normalizeKey(it) }
            .filter { hasUsableNutrition(it) || FoodRanker.isStrong(it, queryTokens) }

        // Tippfehler lokal abfangen, bevor vier Netzrunden danebengreifen – OFF, Swiss,
        // USDA und Nutritionix kennen "brokoli" genauso wenig.
        if (exact.size >= MIN_LOCAL_HITS) return exact
        val fuzzy = runCatching { FoodSearchIndex.fuzzyCandidates(foodItemDao, query) }
            .getOrDefault(emptyList())
            .filter { hasUsableNutrition(it) }
            .distinctBy { normalizeKey(it) }
            .filterNot { f -> exact.any { normalizeKey(it) == normalizeKey(f) } }
        return exact + fuzzy
    }

    private suspend fun daoFallback(query: String): List<FoodItem> {
        val fts = SearchUtils.toFtsMatchQuery(query)
        if (fts.isNotBlank()) {
            val hits = runCatching { foodItemDao.searchFts(fts) }.getOrDefault(emptyList())
            if (hits.isNotEmpty()) return hits
        }
        return runCatching { foodItemDao.searchFoods(query) }.getOrDefault(emptyList())
    }

    /** Genug brauchbare lokale Treffer, um das Netz ganz auszulassen. */
    private fun isSelfSufficient(items: List<FoodItem>, queryTokens: List<String>): Boolean {
        val strong = usableCount(items, queryTokens)
        if (strong >= ENOUGH_LOCAL) return true
        return strong >= ENOUGH_LOCAL_WITH_EXACT &&
            items.any { hasUsableNutrition(it) && FoodRanker.isExactish(it, queryTokens) }
    }

    private fun usableCount(items: List<FoodItem>, queryTokens: List<String>): Int =
        items.count { hasUsableNutrition(it) && FoodRanker.isStrong(it, queryTokens) }

    /**
     * Gemeinsamer Abschluss für beide Wege: entdoppeln, unplausible Werte aussortieren,
     * nach Spezifität filtern, ranken, cachen.
     */
    private suspend fun assemble(
        items: List<FoodItem>,
        query: String,
        queryTokens: List<String>
    ): List<FoodItem> {
        val localRef = ch.nutrisnap.app.domain.IngredientNutritionDatabase.lookup(query)

        val result = items
            .distinctBy { normalizeKey(it) }
            .let { list ->
                val usable = list.filter { hasUsableNutrition(it) }
                val plausible = if (localRef != null && localRef.calories > 0f) {
                    // Ausreisser wie "Mais 433 kcal/100g" statt ~86 verwerfen, solange
                    // genug Alternativen bleiben; tolerant genug für Markenbrote.
                    val filtered = usable.filter { item ->
                        val kcal = item.calories ?: return@filter true
                        kcal / localRef.calories in 0.3f..2.5f
                    }
                    filtered.ifEmpty { usable }
                } else usable
                val specific = plausible.filter { FoodRanker.isStrong(it, queryTokens) }
                val weak = plausible.filter {
                    !FoodRanker.isStrong(it, queryTokens) && FoodRanker.isWeakOrBetter(it, queryTokens)
                }
                when {
                    specific.size >= 5 -> specific
                    specific.isNotEmpty() -> (specific + weak).distinct().take(15)
                    weak.isNotEmpty() -> weak.take(10)
                    plausible.isNotEmpty() -> plausible.take(10)
                    else -> list
                }
            }
            .let { FoodRanker.rank(it, query) }
            .take(RESULT_LIMIT)

        // Remote-Treffer cachen. searchTerms bleibt null – der Nachtrag-Lauf in
        // SearchIndexMaintenance berechnet sie beim nächsten Start; der Name steht
        // über den FTS-Trigger sofort im Index.
        foodItemDao.insertAll(result.filter { it.source != FoodSource.MANUAL }.take(CACHE_LIMIT))
        return result
    }

    /** Mindestens eine sinnvolle Makro-Angabe (kein komplett leerer OFF-Eintrag). */
    private fun hasUsableNutrition(item: FoodItem): Boolean {
        val kcal = item.calories ?: 0f
        val p = item.protein ?: 0f
        val c = item.carbs ?: 0f
        val f = item.fat ?: 0f
        return kcal > 0f || p > 0f || c > 0f || f > 0f
    }

    companion object {
        /** Darunter lohnt der zusätzliche Tippfehler-Durchlauf auf dem Katalog. */
        private const val MIN_LOCAL_HITS = 5

        /** So viele starke lokale Treffer ersetzen jede Netzrunde. */
        private const val ENOUGH_LOCAL = 8

        /** Mit einem Volltreffer im Namen genügen weniger. */
        private const val ENOUGH_LOCAL_WITH_EXACT = 3

        /** Darunter wird eine Synonym-Variante remote nachgefragt. */
        private const val ENOUGH_REMOTE = 6

        /** Darunter kommen USDA und Nutritionix als Reserve dazu. */
        private const val MIN_BEFORE_RESERVE = 5

        /** So viele lokale Treffer ersetzen Reserve-Quellen und KI-Schätzung. */
        private const val MIN_LOCAL_INSTEAD_OF_REMOTE = 3

        /** UI soll nicht endlos scrollen, aber ~10+ sind drin. */
        private const val RESULT_LIMIT = 20

        private const val CACHE_LIMIT = 40

        /**
         * Räumt Suchergebnisse auf: Einträge ganz ohne Nährwerte raus, und Einträge, deren
         * kcal den Makros widersprechen, nur dann raus, wenn genug brauchbare Alternativen
         * bleiben (sonst würden z. B. Süssstoffe/Polyole mit 0 kcal aber hohen "Kohlenhydraten"
         * komplett verschwinden). Nie leer, solange die Eingabe nicht leer ist.
         */
        fun cleanSearchResults(items: List<FoodItem>): List<FoodItem> = with(NutritionSanity) {
            val usable = items.filter { it.hasSearchableNutrition() }
            val base = if (usable.isNotEmpty()) usable else items
            val consistent = base.filterNot { it.looksInconsistent() }
            if (consistent.size >= 3) consistent else base
        }
    }

    suspend fun searchNaturalLanguage(query: String): List<FoodItem> {
        return runCatching { nutritionixApi.parseNaturalLanguage(query) }.getOrDefault(emptyList())
    }

    suspend fun searchByBarcode(barcode: String): FoodItem? {
        val cached = foodItemDao.searchByBarcode(barcode)
        // Cache ohne Bild: OFF nachladen und imageUrl nachziehen (ältere DB-Zeilen)
        if (cached != null && !cached.imageUrl.isNullOrBlank()) return cached
        val remote = runCatching { SwissFoodApi.search("barcode:$barcode").firstOrNull() }.getOrNull()
            ?: runCatching { openFoodFactsSearch("barcode:$barcode").firstOrNull() }.getOrNull()
        if (remote == null) return cached
        return runCatching {
            if (cached != null) {
                val merged = cached.copy(imageUrl = remote.imageUrl ?: cached.imageUrl)
                foodItemDao.update(merged)
                merged
            } else {
                val id = foodItemDao.insert(remote.copy(id = 0)).toInt()
                foodItemDao.getById(id) ?: remote.copy(id = id)
            }
        }.getOrDefault(remote)
    }

    fun getRecentFoods(): Flow<List<FoodItem>> = foodItemDao.getRecentFoods()
    fun getFrequentFoods(): Flow<List<FoodItem>> = foodItemDao.getFrequentFoods()

    suspend fun incrementUsage(foodItem: FoodItem) {
        if (foodItem.id != 0) foodItemDao.incrementUsage(foodItem.id)
    }

    private fun normalizeKey(item: FoodItem): String =
        (item.barcode ?: item.name.lowercase().trim())
}
