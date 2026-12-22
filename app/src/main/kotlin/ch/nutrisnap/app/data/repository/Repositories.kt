package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.widget.WidgetUpdater

import android.content.Context
import android.util.Log
import ch.nutrisnap.app.BuildConfig
import ch.nutrisnap.app.data.api.NutritionixApi
import ch.nutrisnap.app.data.api.OpenFoodFactsApi
import ch.nutrisnap.app.data.api.UsdaFoodApi
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.*
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.supabase.SupabaseSync
import ch.nutrisnap.app.data.supabase.SyncOutbox
import ch.nutrisnap.app.data.supabase.SyncStatusHolder
import ch.nutrisnap.app.service.SyncQueueWorker
import ch.nutrisnap.app.data.db.FoodCatalog
import ch.nutrisnap.app.data.db.FoodSearchIndex
import ch.nutrisnap.app.domain.FoodRanker
import ch.nutrisnap.app.domain.RecipeScraper
import ch.nutrisnap.app.domain.SearchUtils
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_RECIPE_VIDEO_TRANSCRIPT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Fire-and-forget scope for pushing local changes to Supabase. Local save
 *  bleibt immer erfolgreich; Cloud-Push läuft parallel mit Retry. */
private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Unter so wenig Treffern lohnt der zusätzliche Tippfehler-Durchlauf. Er läuft einmal
 * pro Suche und nur für die Originalanfrage: pro Variante wären es bei sechs Varianten
 * bis zu zwölf zusätzliche Abfragen je Tastenanschlag, und eine Synonym- oder
 * Kompositum-Variante ist schon eine Erweiterung – darauf nochmal Tippfehler zu suchen
 * bringt nichts.
 */
private const val MIN_HITS_BEFORE_FUZZY = 5

/**
 * Postgres/Supabase „duplicate key value violates unique constraint …“
 * und ähnliche Konflikte: Daten sind schon in der Cloud → kein echter Fehler.
 */
internal fun isBenignSyncConflict(t: Throwable?): Boolean {
    if (t == null) return false
    val msg = (t.message ?: "") + " " + (t.cause?.message ?: "")
    val lower = msg.lowercase()
    return "duplicate key" in lower ||
        "unique constraint" in lower ||
        "23505" in lower || // Postgres unique_violation
        ("conflict" in lower && "409" in lower)
}

/** Kurze, nutzerfreundliche Sync-Meldung (kein Postgres-Jargon im Banner). */
internal fun humanizeSyncError(raw: String?): String {
    if (raw.isNullOrBlank()) return "Cloud-Sync fehlgeschlagen"
    val lower = raw.lowercase()
    return when {
        isBenignSyncConflict(Exception(raw)) -> "Bereits synchronisiert"
        "keine session" in lower || "not authenticated" in lower || "logged in" in lower || "jwt" in lower ->
            "Nicht angemeldet"
        "timeout" in lower || "timed out" in lower -> "Netz-Timeout"
        // «token has expired»: Es liess sich nicht erneuern, fast immer fehlt nur das Netz.
        "keine verbindung" in lower || "token has expired" in lower ||
            "unable to resolve host" in lower || "unknownhost" in lower ||
            "failed to connect" in lower || "network" in lower -> "Keine Verbindung"
        "permission" in lower || "rls" in lower || "row-level" in lower ->
            "Keine Cloud-Berechtigung"
        else -> raw
            .replace(Regex("""(?i)duplicate key value violates[^\n]*"""), "Konflikt (bereits vorhanden)")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(48)
    }
}

/**
 * Einzel-Push mit bis zu 4 Versuchen (Session/Netz kurz flackern oft).
 * Banner nur bei finalem Fehler — kein Dauer-„Synchronisiert…“ pro Tipp.
 * Duplicate-Key / Unique-Konflikt = Daten schon in Cloud → still OK.
 *
 * Die Änderung steht schon vor dem ersten Versuch in der Outbox
 * ([ch.nutrisnap.app.data.supabase.SyncOutbox]) und verlässt sie erst nach Erfolg. Damit
 * übersteht sie auch einen App-Abbruch mitten im Push; endgültig Gescheitertes wiederholt
 * der [SyncQueueWorker], sobald wieder Netz da ist.
 */
internal fun pushSafely(
    entity: SyncEntity,
    operation: SyncOperation,
    localId: String,
    block: suspend () -> Unit
) {
    syncScope.launch {
        val queueId = SyncQueueWorker.record(entity, operation, localId)
        SyncOutbox.lockFor(entity, localId).withLock {
            var lastError: Throwable? = null
            for (attempt in 1..4) {
                // Neuere Änderung am selben Datensatz: deren Push sendet den aktuellen Stand.
                if (queueId != null && !SyncQueueWorker.isQueued(queueId)) return@launch
                val error = runCatching { block() }.exceptionOrNull()
                if (error == null || isBenignSyncConflict(error)) {
                    if (error != null) Log.i("NutriSync", "Push: Duplikat – bereits in Cloud (${error.message?.take(80)})")
                    else if (attempt > 1) Log.i("NutriSync", "Push OK nach $attempt. Versuch")
                    queueId?.let { SyncQueueWorker.complete(it) }
                    return@launch
                }
                lastError = error
                Log.w("NutriSync", "Push Versuch $attempt/4 fehlgeschlagen: ${error.message}")
                if (attempt < 4) kotlinx.coroutines.delay(400L * attempt)
            }
            Log.e("NutriSync", "Push endgültig fehlgeschlagen: ${lastError?.message}", lastError)
            val message = humanizeSyncError(lastError?.message)
            SyncStatusHolder.opFailed(message)
            queueId?.let { SyncQueueWorker.fail(it, message) }
        }
    }
}

class DiaryRepository(db: NutriDatabase) {
    private val dao = db.diaryDao()

    private fun notifyWidget() {
        runCatching { WidgetUpdater.requestUpdate() }
    }

    fun getEntriesForDate(date: LocalDate): Flow<List<DiaryEntry>> =
        dao.getEntriesForDate(date.toString())

    fun getWeeklySummary(from: LocalDate): Flow<List<ch.nutrisnap.app.data.db.DailySummary>> =
        dao.getWeeklySummary(from.toString())

    /** Fuer Tages-/Wochen-/Monats-/Kalenderansicht in der Analyse: begrenzter Zeitraum. */
    fun getSummaryBetween(from: LocalDate, to: LocalDate): Flow<List<ch.nutrisnap.app.data.db.DailySummary>> =
        dao.getSummaryBetween(from.toString(), to.toString())

    /** Fuer Quick-Add: nach dem Insert den vollen Eintrag laden (fuer Undo-Snackbar). */
    suspend fun getById(id: Long): DiaryEntry? = dao.getById(id)

    suspend fun addEntry(food: FoodItem, amountGrams: Float, mealType: MealType, date: LocalDate): Long {
        val f = amountGrams / 100f
        // Ein Tagebuch-Eintrag braucht konkrete Zahlen (fuer Tagessummen/Ziele) - anders als
        // FoodItem selbst darf DiaryEntry keine unbekannten Makros haben. Das 0-Fallback passiert
        // deshalb bewusst genau hier, an der Erfassungsgrenze, statt still in der Datenquelle.
        val id = dao.insert(
            DiaryEntry(
                foodItemId  = food.id,
                foodName    = food.name + (food.brand?.let { " ($it)" } ?: ""),
                amountGrams = amountGrams,
                mealType    = mealType,
                dateStr     = date.toString(),
                calories    = (food.calories ?: 0f) * f,
                protein     = (food.protein  ?: 0f) * f,
                carbs       = (food.carbs    ?: 0f) * f,
                fat         = (food.fat      ?: 0f) * f,
                fiber       = (food.fiber ?: 0f) * f,
                sugar       = (food.sugar ?: 0f) * f,
                saturatedFat = (food.saturatedFat ?: 0f) * f,
                salt        = (food.salt ?: 0f) * f,
                sodium      = (food.sodium ?: 0f) * f,
                snapshotBrand = food.brand,
                snapshotBarcode = food.barcode,
                snapshotCaloriesPer100g = food.calories,
                snapshotProteinPer100g = food.protein,
                snapshotCarbsPer100g = food.carbs,
                snapshotFatPer100g = food.fat,
                snapshotSource = food.source.name,
                snapshotImageUrl = food.imageUrl
            )
        )
        dao.getById(id)?.let { entry -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, entry.id.toString()) { SupabaseSync.upsertDiaryEntry(entry) } }
        notifyWidget()
        return id
    }

    suspend fun getEntriesForDateOnce(date: LocalDate): List<DiaryEntry> =
        dao.getEntriesForDateOnce(date.toString())

    /** Kopiert einen bestehenden Eintrag auf ein anderes Datum (gleiche Makros/Menge). */
    suspend fun duplicateEntryToDate(entry: DiaryEntry, targetDate: LocalDate): Long {
        val copy = entry.copy(
            id = 0,
            dateStr = targetDate.toString()
        )
        val id = dao.insert(copy)
        dao.getById(id)?.let { e -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, e.id.toString()) { SupabaseSync.upsertDiaryEntry(e) } }
        notifyWidget()
        return id
    }

    /**
     * Add a recipe as a diary entry.
     * amountGrams stores the servingsFactor (e.g. 1.0 = 1 portion, 2.0 = 2 portions)
     * so the edit dialog can show and modify portions correctly.
     * foodItemId = -(recipe.id) to mark as recipe-type entry.
     */
    suspend fun addRecipeAsMeal(
        recipe: Recipe,
        servingsFactor: Float,
        mealType: MealType,
        date: LocalDate,
        gramsAmount: Float? = null
    ): Long {
        // Nur in-memory korrigieren (DiaryRepo hat kein updateRecipe)
        val recipe = if (recipe.macrosLookLikeBatchTotals()) {
            recipe.withNormalizedPerServingMacros()
        } else recipe
        val perServing  = recipe.servings.coerceAtLeast(1).toFloat()
        // Gramm-Modus: Anteil am Gesamtgericht (Roh- oder Kochgewicht).
        // Nur explizite Gramm-Angaben ≥ 10 g; kleinere Werte sind Portionsfaktoren
        // (nie als Gramm speichern — sonst „1 g“ bei voller Portions-kcal).
        val yieldG = recipe.yieldWeightG()
            ?: ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.estimateTotalGrams(recipe.ingredients)
                .takeIf { it > 0f }
        // Explizite Gramm-Angabe ODER Portionsfeld mit unrealistisch hohem Wert
        // (UI erzwang oft „Portion“ ohne Portionsgewicht → Nutzer tippt 650 für 650 g).
        val realGrams = gramsAmount?.takeIf { it >= 10f }
            ?: servingsFactor.takeIf { gramsAmount == null && it >= 20f }
        val factor = when {
            realGrams != null && yieldG != null && yieldG > 0f ->
                (realGrams / yieldG * perServing).coerceAtLeast(0.05f)
            // Gramm ohne Yield: 1 Portion als Näherung, Anzeige trotzdem in g
            realGrams != null -> 1f
            else -> servingsFactor.coerceAtLeast(0.05f)
        }
        // Effective: korrigiert Batch-Totale, die fälschlich als «pro Portion» lagen
        val calsPerServ = recipe.caloriesPerServingEffective() ?: 0f
        val calories    = calsPerServ * factor
        val protein     = (recipe.proteinPerServingEffective() ?: 0f) * factor
        val carbs       = (recipe.carbsPerServingEffective()   ?: 0f) * factor
        val fat         = (recipe.fatPerServingEffective()     ?: 0f) * factor
        val fiber       = (recipe.fiberPerServingEffective()   ?: 0f) * factor
        val sugar       = (recipe.sugarPerServingEffective()   ?: 0f) * factor
        val saturatedFat = (recipe.saturatedFatPerServingEffective() ?: 0f) * factor
        val salt        = (recipe.saltPerServingEffective()    ?: 0f) * factor
        val sodium      = (recipe.sodiumPerServingEffective()  ?: 0f) * factor

        // amountGrams = immer Portionsfaktor (Skalierung); recipeGrams = Anzeige in g
        val storedAmount = factor
        val storedRecipeGrams = realGrams

        val id = dao.insert(
            DiaryEntry(
                foodItemId  = ch.nutrisnap.app.data.model.recipeDiaryFoodItemId(recipe.id),
                foodName    = recipe.title,
                amountGrams = storedAmount,
                mealType    = mealType,
                dateStr     = date.toString(),
                calories    = calories,
                protein     = protein,
                carbs       = carbs,
                fat         = fat,
                fiber       = fiber,
                sugar       = sugar,
                saturatedFat = saturatedFat,
                salt        = salt,
                sodium      = sodium,
                recipeGrams = storedRecipeGrams,
                matchedRecipeId = recipe.id,
                snapshotImageUrl = recipe.imageUrl?.takeIf { it.isNotBlank() }
            )
        )
        dao.getById(id)?.let { entry -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, entry.id.toString()) { SupabaseSync.upsertDiaryEntry(entry) } }
        notifyWidget()
        return id
    }

    /**
     * Multi-Komponenten-Rezept ins Tagebuch: eine DiaryEntry pro Komponente.
     * [gramsByComponentId] = Map componentId → abgewogene Gramm (nach dem Kochen).
     * Leere/0-Gramm-Einträge werden übersprungen.
     * @return IDs der erzeugten Einträge
     */
    suspend fun addRecipeComponentsAsMeal(
        recipe: Recipe,
        components: List<RecipeComponent>,
        gramsByComponentId: Map<Long, Float>,
        mealType: MealType,
        date: LocalDate
    ): List<Long> {
        val ids = mutableListOf<Long>()
        for (c in components) {
            val grams = gramsByComponentId[c.id]?.takeIf { it >= 1f } ?: continue
            val scaled = c.scaledTo(grams)
            // amountGrams = Anteil am Komponenten-Batch (für spätere Skalierung);
            // recipeGrams = Anzeige in g
            val factor = if (c.cookedWeightG > 0f) (grams / c.cookedWeightG).coerceAtLeast(0.001f) else 1f
            val id = dao.insert(
                DiaryEntry(
                    foodItemId = ch.nutrisnap.app.data.model.recipeDiaryFoodItemId(recipe.id),
                    foodName = "${recipe.displayTitle()} – ${c.name}",
                    amountGrams = factor,
                    mealType = mealType,
                    dateStr = date.toString(),
                    calories = scaled.calories,
                    protein = scaled.protein,
                    carbs = scaled.carbs,
                    fat = scaled.fat,
                    fiber = scaled.fiber,
                    recipeGrams = grams,
                    matchedRecipeId = recipe.id,
                    snapshotImageUrl = recipe.imageUrl?.takeIf { it.isNotBlank() }
                )
            )
            dao.getById(id)?.let { entry -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, entry.id.toString()) { SupabaseSync.upsertDiaryEntry(entry) } }
            ids.add(id)
        }
        notifyWidget()
        return ids
    }

    /**
     * Manual entry: user types name + kcal + optional macros directly.
     * foodItemId = [MANUAL_FOOD_ITEM_ID] marks manual entries. amountGrams = 0
     * (Portionsbasis 1 beim ersten Edit).
     */
    suspend fun addManualEntry(
        name: String,
        kcal: Float,
        protein: Float,
        carbs: Float,
        fat: Float,
        mealType: MealType,
        date: LocalDate,
        fiber: Float = 0f,
        sugar: Float = 0f,
        saturatedFat: Float = 0f,
        salt: Float = 0f,
        sodium: Float = 0f,
        amountGrams: Float = 0f,
        matchedCustomFoodId: Int? = null,
        matchedRecipeId: Long? = null,
        snapshotImageUrl: String? = null,
        /** false bei Massen-Importen, die danach einen vollen Abgleich anstossen. */
        upload: Boolean = true
    ): Long {
        val id = dao.insert(
            DiaryEntry(
                foodItemId  = MANUAL_FOOD_ITEM_ID,
                foodName    = name,
                amountGrams = amountGrams,
                mealType    = mealType,
                dateStr     = date.toString(),
                calories    = kcal,
                protein     = protein,
                carbs       = carbs,
                fat         = fat,
                fiber        = fiber,
                sugar        = sugar,
                saturatedFat = saturatedFat,
                salt         = salt,
                sodium       = sodium,
                matchedCustomFoodId = matchedCustomFoodId,
                matchedRecipeId     = matchedRecipeId,
                snapshotImageUrl    = snapshotImageUrl
            )
        )
        if (!upload) return id
        dao.getById(id)?.let { entry -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, entry.id.toString()) { SupabaseSync.upsertDiaryEntry(entry) } }
        notifyWidget()
        return id
    }

    /**
     * Generischer Insert-Pfad fuer Aufrufer ausserhalb dieses Repositories (z.B.
     * KI-Tagesplan in RecipeGeneratorViewModel), die einen fertigen DiaryEntry
     * (foodItemId bereits gesetzt, z.B. -999) direkt anlegen wollen. Stellt sicher,
     * dass JEDER Insert-Pfad ueber Supabase synct statt db.diaryDao().insert()
     * direkt aufzurufen und den Push zu umgehen.
     */
    suspend fun insertAndSync(entry: DiaryEntry): Long {
        val id = dao.insert(entry)
        dao.getById(id)?.let { saved -> pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, saved.id.toString()) { SupabaseSync.upsertDiaryEntry(saved) } }
        notifyWidget()
        return id
    }

    suspend fun updateEntry(entry: DiaryEntry) {
        dao.update(entry)
        pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, entry.id.toString()) { SupabaseSync.upsertDiaryEntry(entry) }
        notifyWidget()
    }

    /**
     * Wie sich die Kalorien in der Vergangenheit tatsächlich auf die Mahlzeiten verteilt
     * haben – Grundlage für realistische Mahlzeit-Ziele statt einer festen Aufteilung.
     * Gezählt werden nur vollständig geloggte Tage; zu wenig Datenlage ergibt null,
     * dann bleibt die eingestellte Aufteilung massgeblich.
     *
     * @return Anteil je Mahlzeit (Summe 1.0) oder null
     */
    suspend fun learnedMealSplit(
        from: LocalDate,
        minDayKcal: Float,
        minCompleteDays: Int
    ): Map<MealType, Float>? {
        val entries = dao.getEntriesSince(from.toString())
        if (entries.isEmpty()) return null
        val completeDays = entries.groupBy { it.dateStr }
            .filterValues { day -> day.sumOf { it.calories.toDouble() } >= minDayKcal }
        if (completeDays.size < minCompleteDays) return null
        val perMeal = completeDays.values.flatten()
            .groupBy { it.mealType }
            .mapValues { (_, list) -> list.sumOf { it.calories.toDouble() } }
        val total = perMeal.values.sum()
        if (total <= 0.0) return null
        return perMeal.mapValues { (_, kcal) -> (kcal / total).toFloat() }
    }

    /** Zieht fehlende Eintrags-Fotos aus verknüpften Rezepten/Lebensmitteln nach. @return Anzahl aktualisierter Einträge */
    suspend fun backfillEntryImages(): Int =
        dao.backfillImagesFromRecipes() + dao.backfillImagesFromFoods()

    suspend fun deleteEntry(entry: DiaryEntry) {
        dao.delete(entry)
        pushSafely(SyncEntity.DIARY, SyncOperation.DELETE, entry.id.toString()) { SupabaseSync.deleteDiaryEntry(entry.id) }
        notifyWidget()
    }

    /**
     * Entfernt exakte Tagebuch-Duplikate (gleiches Datum, Mahlzeit, Name, Menge, kcal).
     * Behält jeweils den Eintrag mit der kleinsten ID. Löscht auch in Supabase.
     * @return Anzahl gelöschter Duplikate
     */
    suspend fun deduplicateEntries(): Int {
        val all = dao.getAllOnce()
        val seen = mutableSetOf<String>()
        var removed = 0
        // Stabil nach id sortieren, damit der älteste Eintrag bleibt
        for (entry in all.sortedBy { it.id }) {
            val key = contentFingerprint(entry)
            if (key in seen) {
                dao.delete(entry)
                pushSafely(SyncEntity.DIARY, SyncOperation.DELETE, entry.id.toString()) { SupabaseSync.deleteDiaryEntry(entry.id) }
                removed++
            } else {
                seen.add(key)
            }
        }
        return removed
    }

    /**
     * Korrigiert Tagebuch-Einträge, bei denen fälschlich die **Gesamt-Rezeptkalorien**
     * als eine Portion gespeichert wurden (z.B. 5169 kcal statt ~500).
     * Erkennt: Name matcht Rezept, kcal ≈ totalCalories (±3%), amount ≈ 1 Portion.
     * @return Anzahl korrigierter Einträge
     */
    suspend fun repairInflatedRecipeEntries(recipes: List<Recipe>): Int {
        if (recipes.isEmpty()) return 0
        val byTitle = recipes
            .filter { (it.totalCalories ?: 0f) > 200f && it.servings > 1 }
            .associateBy { it.title.trim().lowercase() }
        if (byTitle.isEmpty()) return 0

        var fixed = 0
        for (entry in dao.getAllOnce()) {
            val recipe = byTitle[entry.foodName.trim().lowercase()] ?: continue
            val total = recipe.totalCalories ?: continue
            val serv = recipe.servings.coerceAtLeast(1)
            // Nur wenn Eintrag ungefähr der Gesamtmenge entspricht (1:1 total)
            if (kotlin.math.abs(entry.calories - total) > total * 0.03f) continue
            // amountGrams: 1 Portion oder 0 (manuell)
            val looksLikeOnePortion = entry.amountGrams in 0f..1.5f || entry.recipeGrams == null
            if (!looksLikeOnePortion) continue

            val factor = 1f / serv
            val updated = entry.scaledBy(factor).copy(amountGrams = 1f)
            dao.update(updated)
            pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, updated.id.toString()) { SupabaseSync.upsertDiaryEntry(updated) }
            fixed++
        }
        return fixed
    }

    companion object {
        private const val DELETE_BLOCK = 500

        /**
         * Inhaltlicher Fingerprint für Dedup (Import + Sync-Pull).
         * foodItemId und feinere Rundung reduzieren False-Positives bei ähnlichen Mengen.
         */
        fun contentFingerprint(entry: DiaryEntry): String =
            listOf(
                entry.dateStr,
                entry.mealType.name,
                entry.foodItemId.toString(),
                entry.foodName.trim().lowercase(),
                "%.2f".format(entry.amountGrams),
                "%.1f".format(entry.calories),
                entry.recipeGrams?.let { "%.1f".format(it) } ?: "-"
            ).joinToString("|")
    }

    /** Für Undo nach Löschen: legt den Eintrag mit neuer ID erneut an. */
    suspend fun restoreEntry(entry: DiaryEntry): Long {
        val id = dao.insert(entry.copy(id = 0))
        pushSafely(SyncEntity.DIARY, SyncOperation.UPSERT, id.toString()) { SupabaseSync.upsertDiaryEntry(entry.copy(id = id)) }
        notifyWidget()
        return id
    }

    /** Hier und in der Cloud, sonst holte der nächste Abgleich alles wieder zurück. */
    suspend fun deleteAllEntries() = deleteEntries(dao.getAllIds())

    /** Viele Einträge auf einmal löschen (Aufräumen), hier und in der Cloud. */
    suspend fun deleteEntries(ids: List<Long>) {
        SyncQueueWorker.recordDeletes(SyncEntity.DIARY, ids.map { it.toString() })
        ids.chunked(DELETE_BLOCK).forEach { dao.deleteByIds(it) }
        notifyWidget()
    }

    /** Einmaliger Snapshot aller Tagebuch-Eintraege, u.a. fuer Dedup-Checks beim Bulk-Import. */
    suspend fun getAllEntriesOnce() = dao.getAllOnce()

    /** Rohe Einträge der letzten [days] Tage (heute mitgezählt), u.a. für die
     *  Mustererkennung wiederkehrender Mahlzeiten. */
    suspend fun getDiaryEntriesLastNDays(days: Int): List<DiaryEntry> =
        dao.getEntriesSince(LocalDate.now().minusDays((days - 1).toLong()).toString())

    /**
     * Persistiert die manuell per Drag-Handle geänderte Reihenfolge innerhalb einer Mahlzeit.
     * orderedIds = Einträge in der neuen Anzeigereihenfolge (Index = neue sortOrder).
     * Kein Supabase-Sync nötig, da sortOrder rein lokale UI-Präferenz ist.
     */
    suspend fun updateSortOrder(orderedIds: List<Long>) {
        orderedIds.forEachIndexed { index, id -> dao.updateSortOrder(id, index) }
    }
}

class RecipeRepository(db: NutriDatabase, private val context: Context) {
    private val dao           = db.recipeDao()
    private val componentDao  = db.recipeComponentDao()
    private val matchDao      = db.ingredientMatchDao()
    private val scraper       = RecipeScraper(context)

    fun getAll():          Flow<List<Recipe>> = dao.getAll()
    fun search(q: String): Flow<List<Recipe>> = dao.search(q)

    /**
     * Räumt den Bestand auf: Duplikate, «null»-Titel, fehlende Kategorien. Höchstens einmal pro
     * App-Start und im Hintergrund – vorher lief das bei jedem Öffnen von Tagebuch und Rezepten
     * über sämtliche Rezepte, auf dem UI-Thread.
     */
    fun maintainOnce() {
        if (!maintenanceStarted.compareAndSet(false, true)) return
        syncScope.launch {
            runCatching {
                val n = deduplicateRecipes()
                if (n > 0) Log.i("Recipes", "Rezept-Dedup: $n Duplikate entfernt")
            }
            runCatching {
                val n = repairNullTitleArtifacts()
                if (n > 0) Log.i("Recipes", "Null-Titel bereinigt: $n Rezepte")
            }
            runCatching {
                val n = correctCategories()
                if (n > 0) Log.i("Recipes", "Kategorien korrigiert: $n Rezepte")
            }
        }
    }

    /** @return Anzahl geänderter Rezepte */
    private suspend fun correctCategories(): Int {
        val prefs = context.getSharedPreferences("recipe_cleanup", Context.MODE_PRIVATE)
        val recheckDessert = !prefs.getBoolean(PREF_DESSERT_RECHECKED, false)
        var changed = 0
        for (r in dao.getAllOnce()) {
            val category = r.categoryCorrection(recheckDessert) ?: continue
            val current = dao.getById(r.id) ?: continue
            // Ohne Cloud-Push: die Kategorie gibt es nur lokal.
            dao.update(current.copy(mealCategory = category.name))
            changed++
        }
        prefs.edit().putBoolean(PREF_DESSERT_RECHECKED, true).apply()
        return changed
    }

    fun getComponents(recipeId: Long): Flow<List<RecipeComponent>> =
        componentDao.getForRecipe(recipeId)

    suspend fun getComponentsOnce(recipeId: Long): List<RecipeComponent> =
        componentDao.getForRecipeOnce(recipeId)

    /**
     * Merged Komponenten eines Rezepts per ID (kein blindes delete-all → insert-all).
     * - Bestehende Zeilen mit id > 0 werden per @Update aktualisiert
     * - Neue Zeilen (id == 0) werden eingefügt
     * - DB-Zeilen, die in [components] nicht mehr vorkommen, werden gelöscht
     * Leere Liste = One-Pot (alle Komponenten entfernen).
     */
    suspend fun setComponents(recipeId: Long, components: List<RecipeComponent>) {
        val existing = componentDao.getForRecipeOnce(recipeId)
        if (components.isEmpty()) {
            if (existing.isNotEmpty()) componentDao.deleteForRecipe(recipeId)
            return
        }
        val incomingById = components.filter { it.id > 0L }.associateBy { it.id }
        // Update vorhandene
        for (old in existing) {
            val neu = incomingById[old.id]
            if (neu != null) {
                val idx = components.indexOfFirst { it.id == old.id }.coerceAtLeast(0)
                componentDao.update(
                    neu.copy(id = old.id, recipeId = recipeId, sortOrder = idx)
                )
            } else {
                // Nicht mehr in der Liste → entfernen
                componentDao.delete(old)
            }
        }
        // Insert neue (id == 0 oder unbekannte id)
        val existingIds = existing.map { it.id }.toSet()
        components.forEachIndexed { index, c ->
            if (c.id == 0L || c.id !in existingIds) {
                componentDao.insert(
                    c.copy(id = 0, recipeId = recipeId, sortOrder = index)
                )
            }
        }
    }

    suspend fun deleteComponents(recipeId: Long) {
        componentDao.deleteForRecipe(recipeId)
    }

    /**
     * Speichert ein Rezept. Bei gleichem Inhalts-Fingerprint (sourceUrl oder
     * Titel+Zutaten+kcal) wird das **bestehende** Rezept unverändert zurückgegeben
     * — kein stilles Full-Overwrite mehr. Bewusste Änderungen laufen über
     * [updateRecipe]. Verhindert, dass ein erneuter Import Zutaten, Matches und
     * Komponenten still überschreibt.
     */
    suspend fun saveRecipe(r: Recipe): Long {
        val clean = r.withoutNullArtifacts().withGuessedCategoryIfEmpty()
        val existing = findByFingerprint(contentFingerprint(clean))
        if (existing != null && (clean.id == 0L || clean.id == existing.id)) {
            // Bestehendes Rezept unangetastet lassen (kein dao.update)
            return existing.id
        }
        val id = dao.insert(clean)
        dao.getById(id)?.let { saved -> pushSafely(SyncEntity.RECIPE, SyncOperation.UPSERT, saved.id.toString()) { SupabaseSync.upsertRecipe(saved) } }
        return id
    }

    suspend fun updateRecipe(r: Recipe) {
        val clean = r.withoutNullArtifacts()
            .let { if (it.mealCategory.isBlank()) it.withGuessedCategoryIfEmpty() else it }
            .withNormalizedPerServingMacros()
        dao.update(clean)
        pushSafely(SyncEntity.RECIPE, SyncOperation.UPSERT, clean.id.toString()) { SupabaseSync.upsertRecipe(clean) }
    }

    /** Einmalige Korrektur: Batch-Makros → pro Portion (z.B. nach falschem Import). */
    suspend fun normalizeRecipeMacrosIfNeeded(recipe: Recipe): Recipe {
        if (!recipe.macrosLookLikeBatchTotals()) return recipe
        val fixed = recipe.withNormalizedPerServingMacros()
        updateRecipe(fixed)
        return fixed
    }

    /**
     * Optional Deutsch/metrisch nach Import. [force] = true erzwingt Übersetzung
     * (z.B. Instagram/TikTok/Bild), unabhängig von der User-Einstellung.
     * Speichert nur wenn [recipe.id] > 0 und sich etwas geändert hat.
     */
    suspend fun applyGermanMetricIfNeeded(recipe: Recipe, enabled: Boolean, force: Boolean = false): Recipe {
        if (!enabled && !force) return recipe
        val converter = ch.nutrisnap.app.domain.RecipeGermanMetricConverter
        // Schneller Pfad: schon deutsch + metrisch (z. B. Server-Import) → nur Offline-Bereinigung.
        // Sonst KI mit hartem Zeitlimit; bei Timeout bleibt die Offline-Variante.
        val converted = if (!converter.needsAiConversion(recipe)) {
            converter.convertOffline(recipe)
        } else {
            kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                converter.convertWithAi(recipe).getOrNull()
            } ?: converter.convertOffline(recipe)
        }
        val updated = recipe.copy(
            title = converted.title.ifBlank { recipe.title },
            description = converted.description.ifBlank { recipe.description },
            ingredients = converted.ingredients.ifBlank { recipe.ingredients },
            instructions = converted.instructions.ifBlank { recipe.instructions },
            mealCategory = recipe.mealCategory.ifBlank {
                ch.nutrisnap.app.data.model.RecipeCategory.guess(
                    converted.title.ifBlank { recipe.title },
                    converted.ingredients.ifBlank { recipe.ingredients },
                    converted.description.ifBlank { recipe.description }
                ).name
            }
        )
        if (recipe.id > 0L && updated != recipe) updateRecipe(updated)
        return updated
    }

    /**
     * Nährwerte aus Zutaten berechnen und am Rezept persistieren.
     * Ohne UI-State — von Import-Pipeline und Detail-Screen gemeinsam nutzbar.
     * @return aktualisiertes Rezept + Analyse, oder null bei Fehler / fehlender ID.
     */
    suspend fun analyzeAndPersistNutrition(
        recipe: Recipe
    ): Pair<Recipe, ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.AnalysisResult>? {
        if (recipe.id <= 0L) return null
        val analysis = runCatching {
            ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.analyze(recipe)
        }.getOrNull() ?: return null
        val macroLine = "📊 Pro Portion: ${analysis.caloriesPerServing.toInt()} kcal" +
            " · ${analysis.proteinPerServing.toInt()}g Protein" +
            " · ${analysis.carbsPerServing.toInt()}g Kohlenhydrate" +
            " · ${analysis.fatPerServing.toInt()}g Fett"
        val baseDesc = recipe.description.lines()
            .filterNot { it.startsWith("📊") }.joinToString("\n").trim()
        val newDesc = if (baseDesc.isNotBlank()) "$baseDesc\n\n$macroLine" else macroLine
        val servDiv = recipe.servings.coerceAtLeast(1)
        // fiber/sugar/saturatedFat/salt/sodium haben eigene Spalten — der Rest (Vitamine,
        // Mineralstoffe, monoFat/polyFat/... ) wurde bisher berechnet, aber nie gespeichert.
        val dedicatedKeys = setOf("fiber", "sugar", "saturatedFat", "salt", "sodium")
        val restPerServing = analysis.totalMicros
            .filterKeys { it !in dedicatedKeys }
            .mapValues { (_, total) -> total / servDiv }
        val microJson = if (restPerServing.isEmpty()) null else {
            val obj = org.json.JSONObject()
            restPerServing.forEach { (k, v) -> obj.put(k, v.toDouble()) }
            obj.toString()
        }
        val updated = recipe.copy(
            totalCalories = analysis.totalCalories,
            proteinPerServing = analysis.proteinPerServing,
            carbsPerServing = analysis.carbsPerServing,
            fatPerServing = analysis.fatPerServing,
            fiberPerServing = analysis.totalMicros["fiber"]?.div(servDiv) ?: recipe.fiberPerServing,
            sugarPerServing = analysis.totalMicros["sugar"]?.div(servDiv) ?: recipe.sugarPerServing,
            saturatedFatPerServing = analysis.totalMicros["saturatedFat"]?.div(servDiv)
                ?: recipe.saturatedFatPerServing,
            saltPerServing = analysis.totalMicros["salt"]?.div(servDiv) ?: recipe.saltPerServing,
            sodiumPerServing = analysis.totalMicros["sodium"]?.div(servDiv) ?: recipe.sodiumPerServing,
            microNutrientsJson = microJson ?: recipe.microNutrientsJson,
            description = newDesc
        )
        updateRecipe(updated)
        // Bestehende IngredientMatches um Fiber/Makros ergänzen, manuelle Overrides behalten
        softFillMatchesFromAnalysis(recipe.id, analysis)
        return updated to analysis
    }

    /**
     * Alle Rezepte neu analysieren (Standards, Referenz-DB, optional KI für unmatched).
     * @return Anzahl erfolgreich aktualisierter Rezepte
     */
    suspend fun reanalyzeAllRecipes(
        onProgress: (done: Int, total: Int, title: String) -> Unit = { _, _, _ -> }
    ): Int {
        val all = dao.getAllOnce()
        var ok = 0
        all.forEachIndexed { index, recipe ->
            onProgress(index, all.size, recipe.title)
            val result = runCatching { analyzeAndPersistNutrition(recipe) }.getOrNull()
            if (result != null) ok++
        }
        onProgress(all.size, all.size, "")
        return ok
    }

    /**
     * Ergänzt fehlende matchedFiber (und ggf. Makros) an bestehenden Matches aus der
     * Analyse – überschreibt keine manualFiberG / manualAmountG und löscht nichts.
     */
    private suspend fun softFillMatchesFromAnalysis(
        recipeId: Long,
        analysis: ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.AnalysisResult
    ) {
        val existing = matchDao.getMatchesForRecipeOnce(recipeId)
        if (existing.isEmpty()) return
        fun norm(s: String) = s.trim().lowercase()
        val byName = analysis.ingredients
            .mapNotNull { r -> r.parsed?.let { norm(it.name) to r } }
            .toMap()
        for (m in existing) {
            if (m.isDeleted) continue
            val r = byName[norm(m.ingredientName)] ?: continue
            val fiberAbs = r.micros["fiber"]
            val needsFiber = m.manualFiberG == null && (m.matchedFiber == null || m.matchedFiber == 0f) &&
                fiberAbs != null && fiberAbs > 0f
            val needsMacros = m.matchedCalories == null && r.matched
            if (!needsFiber && !needsMacros) continue
            matchDao.updateMatch(
                m.copy(
                    matchedFiber = if (needsFiber) fiberAbs else m.matchedFiber,
                    matchedCalories = if (needsMacros) r.calories else m.matchedCalories,
                    matchedProtein = if (needsMacros) r.protein else m.matchedProtein,
                    matchedCarbs = if (needsMacros) r.carbs else m.matchedCarbs,
                    matchedFat = if (needsMacros) r.fat else m.matchedFat,
                    matchedFoodName = m.matchedFoodName ?: r.foodItem?.name,
                    matchSource = if (m.matchSource == MatchSource.UNMATCHED && r.matched)
                        MatchSource.DATABASE else m.matchSource
                )
            )
        }
    }

    /**
     * Nachladen des Rezept-Bildes via oEmbed/og:image, ohne neu zu scrapen.
     * @return aktualisiertes Rezept oder null wenn kein Bild gefunden.
     */
    suspend fun refreshRecipeImage(recipe: Recipe): Recipe? {
        val url = recipe.sourceUrl?.trim().orEmpty()
        if (url.isBlank()) return null
        val thumb = scraper.fetchThumbnailUrl(url, recipe.platform) ?: return null
        if (thumb.isBlank()) return null
        val updated = recipe.copy(imageUrl = thumb)
        updateRecipe(updated)
        return updated
    }

    /**
     * Korrigiert gespeicherte „null“-/„undefined“-Titel und -Beschreibungen
     * (Android JSONObject.optString-Artefakt bei LLM-Antworten).
     * @return Anzahl bereinigter Rezepte
     */
    suspend fun repairNullTitleArtifacts(): Int {
        var fixed = 0
        for (r in dao.getAllOnce()) {
            val t = r.title.trim()
            val d = r.description.trim()
            val badTitle = t.isEmpty() || t.equals("null", true) || t.equals("undefined", true) ||
                t.startsWith("<!DOCTYPE", true) || t.startsWith("<html", true) ||
                (t.length > 80 && t.count { it == '<' } >= 3)
            val badDesc = d.equals("null", true) || d.equals("undefined", true) ||
                d.startsWith("<!DOCTYPE", true)
            val badIng = r.ingredients.trimStart().startsWith("<!DOCTYPE", true) ||
                r.ingredients.trimStart().startsWith("<html", true)
            if (!badTitle && !badDesc && !badIng) continue
            val cleaned = r.withoutNullArtifacts().copy(
                title = if (badTitle) "Rezept" else r.displayTitle(),
                description = if (badDesc) "" else r.displayDescription(),
                ingredients = if (badIng) "Tippe ✏️ um Zutaten hinzuzufügen." else r.ingredients
            )
            dao.update(cleaned)
            pushSafely(SyncEntity.RECIPE, SyncOperation.UPSERT, cleaned.id.toString()) { SupabaseSync.upsertRecipe(cleaned) }
            fixed++
        }
        return fixed
    }

    suspend fun deleteRecipe(r: Recipe) {
        // Zugehörige Daten mitlöschen (sonst verwaiste Matches/Komponenten)
        runCatching { componentDao.deleteForRecipe(r.id) }
        runCatching { matchDao.deleteMatchesForRecipe(r.id) }
        dao.delete(r)
        pushSafely(SyncEntity.RECIPE, SyncOperation.DELETE, r.id.toString()) { SupabaseSync.deleteRecipe(r.id) }
    }

    /**
     * Rezept duplizieren inkl. verifizierter Matches und Komponenten.
     * Neuer Titel „… (Kopie)“, ohne sourceUrl, nicht favorisiert.
     * @return gespeicherte Kopie mit neuer id
     */
    suspend fun duplicateRecipe(recipe: Recipe): Recipe {
        val copy = recipe.copy(
            id = 0,
            title = recipe.displayTitle().let { base ->
                if (base.endsWith("(Kopie)")) base else "$base (Kopie)"
            },
            sourceUrl = null,
            savedAt = System.currentTimeMillis(),
            isFavorite = false
        ).withoutNullArtifacts()
        // Fingerprint-Dedup umgehen: Kopie bewusst als neues Rezept
        val newId = dao.insert(copy.withoutNullArtifacts().withGuessedCategoryIfEmpty())
        val saved = copy.copy(id = newId)
        pushSafely(SyncEntity.RECIPE, SyncOperation.UPSERT, saved.id.toString()) { SupabaseSync.upsertRecipe(saved) }

        val matches = matchDao.getMatchesForRecipeOnce(recipe.id)
        if (matches.isNotEmpty()) {
            matchDao.insertMatches(matches.map { m ->
                m.copy(id = 0, recipeId = newId)
            })
        }
        val components = componentDao.getForRecipeOnce(recipe.id)
        if (components.isNotEmpty()) {
            componentDao.insertAll(components.map { c ->
                c.copy(id = 0, recipeId = newId)
            })
        }
        return saved
    }

    /**
     * Merged verifizierte Zutaten als IngredientMatch-Zeilen (kein delete-all).
     * Primär per id, Fallback über normalisierten ingredientName.
     * Bestehende componentGroup / matchedFoodItemId bleiben erhalten, wenn die
     * neue Zeile keinen expliziten neuen Wert mitbringt.
     */
    suspend fun mergeMatchesForRecipe(
        recipeId: Long,
        matches: List<ch.nutrisnap.app.data.model.IngredientMatch>
    ) {
        val existing = matchDao.getMatchesForRecipeOnce(recipeId)
        if (matches.isEmpty()) {
            if (existing.isNotEmpty()) matchDao.deleteMatchesForRecipe(recipeId)
            return
        }
        fun norm(s: String) = s.trim().lowercase()
        val byId = existing.associateBy { it.id }
        val byName = existing
            .filter { it.ingredientName.isNotBlank() }
            .associateBy { norm(it.ingredientName) }
        val usedIds = mutableSetOf<Long>()

        for (m in matches) {
            val old = when {
                m.id > 0L && m.id in byId -> byId[m.id]
                norm(m.ingredientName).isNotBlank() && norm(m.ingredientName) in byName ->
                    byName[norm(m.ingredientName)]
                else -> null
            }
            if (old != null) {
                usedIds += old.id
                val merged = m.copy(
                    id = old.id,
                    recipeId = recipeId,
                    componentGroup = m.componentGroup ?: old.componentGroup,
                    matchedFoodItemId = m.matchedFoodItemId ?: old.matchedFoodItemId,
                    matchedFoodName = m.matchedFoodName ?: old.matchedFoodName,
                    matchedCalories = m.matchedCalories ?: old.matchedCalories,
                    matchedProtein = m.matchedProtein ?: old.matchedProtein,
                    matchedCarbs = m.matchedCarbs ?: old.matchedCarbs,
                    matchedFat = m.matchedFat ?: old.matchedFat,
                    matchedFiber = m.matchedFiber ?: old.matchedFiber,
                    matchSource = if (m.matchSource != ch.nutrisnap.app.data.model.MatchSource.UNMATCHED)
                        m.matchSource else old.matchSource,
                    manualAmountG = m.manualAmountG ?: old.manualAmountG,
                    manualFiberG = m.manualFiberG ?: old.manualFiberG,
                    isDeleted = m.isDeleted
                )
                matchDao.updateMatch(merged)
            } else {
                matchDao.insertMatch(m.copy(id = 0, recipeId = recipeId))
            }
        }
        for (old in existing) {
            if (old.id !in usedIds) matchDao.deleteMatch(old)
        }
    }

    suspend fun getById(id: Long) = dao.getById(id)

    suspend fun getAllOnce(): List<Recipe> = dao.getAllOnce()

    suspend fun findByFingerprint(fp: String): Recipe? =
        dao.getAllOnce().firstOrNull { contentFingerprint(it) == fp }

    /** Liefert ein bestehendes Rezept anhand der normalisierten sourceUrl, oder null. */
    suspend fun findBySourceUrl(url: String): Recipe? {
        val normalized = url.trim().lowercase().trimEnd('/')
        if (normalized.isBlank()) return null
        // Exact match first (häufigste Form), dann normalisierter Vergleich
        return dao.findBySourceUrlExact(url.trim())
            ?: dao.findBySourceUrlExact(normalized)
            ?: dao.getAllOnce().firstOrNull {
                it.sourceUrl?.trim()?.lowercase()?.trimEnd('/') == normalized
            }
    }

    /**
     * Entfernt lokale Rezept-Duplikate (gleicher Fingerprint). Behält den
     * ältesten Eintrag (kleinste id), löscht die restlichen inkl. Supabase-Push.
     * @return Anzahl gelöschter Duplikate
     */
    suspend fun deduplicateRecipes(): Int {
        val all = dao.getAllOnce()
        val keep = linkedMapOf<String, Recipe>()
        val toDelete = mutableListOf<Recipe>()
        for (r in all.sortedBy { it.id }) {
            val key = contentFingerprint(r)
            if (key in keep) toDelete.add(r) else keep[key] = r
        }
        for (r in toDelete) {
            dao.delete(r)
            pushSafely(SyncEntity.RECIPE, SyncOperation.DELETE, r.id.toString()) { SupabaseSync.deleteRecipe(r.id) }
        }
        return toDelete.size
    }

    /**
     * @param highQuality true = Score-Retry + gründlichere Pipeline (langsamer).
     *                    false = einmaliger schneller Versuch (Default).
     * @param allowOverwrite true = bestehendes Rezept unter derselben URL erneut scrapen
     *                       und überschreiben (für „Besser importieren“-Button).
     * onProgress bleibt letzter Parameter, damit Trailing-Lambda an Call-Sites weiter funktioniert.
     */
    suspend fun importFromUrl(
        url: String,
        highQuality: Boolean = false,
        allowOverwrite: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): RecipeScrapeResult {
        // Bereits vorhanden? → kein erneutes Scrapen/Extrahieren (spart API-Kosten,
        // verhindert stilles Überschreiben von Zutaten/Matches/Komponenten).
        if (!allowOverwrite) {
            val existing = findBySourceUrl(url)
            if (existing != null) {
                onProgress("Bereits gespeichert")
                return RecipeScrapeResult(success = true, recipe = existing)
            }
        }

        // Der Standard-Import ist zeitbegrenzt (schnelles Scraping und KI-Parsing);
        // den gründlichen Pfad gibt es über den Button „Gründlicher“ (highQuality).
        // Das war früher je ein Settings-Schalter – beide standen auf „an“, und der
        // langsame Pfad ist über den Button sowieso erreichbar.
        val prefs = runCatching {
            context.notifDataStore.data.first()
        }.getOrNull()
        val videoTranscript = prefs?.get(KEY_RECIPE_VIDEO_TRANSCRIPT) ?: false
        val result = scraper.scrape(
            url,
            onProgress,
            fastScrape = !highQuality,
            fastAi = !highQuality,
            persistentCache = !highQuality,
            videoTranscript = videoTranscript || highQuality,
            highQuality = highQuality
        )
        if (result.success && result.recipe != null) {
            if (allowOverwrite) {
                // Bewusstes Überschreiben: bestehende ID behalten, Inhalt ersetzen.
                val existing = findBySourceUrl(url)
                if (existing != null) {
                    val merged = result.recipe.copy(
                        id = existing.id,
                        isFavorite = existing.isFavorite,
                        mealCategory = existing.mealCategory.ifBlank { result.recipe.mealCategory },
                        // Matches/Komponenten bleiben in eigenen Tabellen; Zutaten-Text neu
                        cookedWeightG = existing.cookedWeightG,
                        totalIngredientWeightG = existing.totalIngredientWeightG
                    )
                    updateRecipe(merged)
                    val saved = dao.getById(existing.id) ?: merged
                    return result.copy(recipe = saved)
                }
            }
            val id = saveRecipe(result.recipe)
            // Falls per Fingerprint ein bestehendes Rezept matchte: DB-Stand zurück
            val saved = dao.getById(id) ?: result.recipe.copy(id = id)
            return result.copy(recipe = saved)
        }
        return result
    }

    companion object {
        private val maintenanceStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        private const val PREF_DESSERT_RECHECKED = "dessert_recheck_done"

        /**
         * Inhalts-Fingerprint: bevorzugt normalisierte sourceUrl, sonst
         * Titel + Zutaten-Anfang + kcal — stabil über Sync-Runden.
         */
        fun contentFingerprint(r: Recipe): String {
            val url = r.sourceUrl?.trim()?.lowercase()?.trimEnd('/')
            if (!url.isNullOrBlank()) return "url|$url"
            return listOf(
                "t",
                r.title.trim().lowercase(),
                r.ingredients.trim().lowercase().take(120),
                r.totalCalories?.let { "%.0f".format(it) } ?: "-",
                r.servings.toString()
            ).joinToString("|")
        }

        fun contentFingerprint(
            title: String,
            sourceUrl: String?,
            ingredients: String,
            totalCalories: Float?,
            servings: Int
        ): String = contentFingerprint(
            Recipe(
                title = title,
                sourceUrl = sourceUrl,
                ingredients = ingredients,
                totalCalories = totalCalories,
                servings = servings
            )
        )
    }
}

/** Wandelt einen importierten Yazio-/Eigenprodukt-Eintrag in ein [FoodItem] fuer
 *  die Suchergebnisliste um. completenessScore = 90: verifizierte eigene Daten,
 *  vertrauenswuerdiger als generische OFF-Treffer (50), aber unter einem exakten
 *  Barcode-Treffer der Swiss-DB (85 fuer SwissFoodApi liegt sogar knapp darunter,
 *  da dies hier explizit selbst gepflegte/gegessene Produkte des Nutzers sind). */
private fun CustomFoodItem.toFoodItem(): FoodItem = FoodItem(
    name = name,
    brand = brand,
    barcode = barcode,
    calories = calories,
    protein = protein,
    carbs = carbs,
    fat = fat,
    fiber = fiber,
    sugar = sugar,
    salt = salt,
    servingSize = portionSizeG,
    source = FoodSource.MANUAL,
    completenessScore = 90
)

class FoodItemRepository(db: NutriDatabase) {
    private val dao = db.foodItemDao()
    private val customFoodDao = db.customFoodDao()

    /**
     * FoodSearchRepository wired with real API clients.
     * API keys are read from BuildConfig; empty strings are safe — both
     * UsdaFoodApi and NutritionixApi catch exceptions gracefully.
     */
    private val remoteRepo = FoodSearchRepository(
        foodItemDao         = dao,
        usdaApi             = UsdaFoodApi(apiKey = ch.nutrisnap.app.data.api.ServerKeys.usda),
        nutritionixApi      = NutritionixApi(
            appId  = ch.nutrisnap.app.data.api.ServerKeys.nutritionixApp,
            apiKey = ch.nutrisnap.app.data.api.ServerKeys.nutritionixKey
        ),
        openFoodFactsSearch = { query -> OpenFoodFactsApi.search(query) }
    )

    fun getCustom(): Flow<List<FoodItem>> = dao.getAllCustom()

    /**
     * Holt fehlende Produktfotos für bereits getrackte Strichcode-Produkte nach.
     * searchByBarcode schreibt das gefundene Bild dauerhaft in food_items, sodass
     * jede weitere Anzeige es lokal hat. Bewusst klein limitiert: läuft im
     * Hintergrund beim Öffnen des Tagebuchs, darf keine Request-Welle auslösen.
     * @return Anzahl ergänzter Bilder
     */
    suspend fun fetchMissingProductImages(limit: Int = 8): Int {
        val candidates = runCatching { dao.getTrackedFoodsMissingImage(limit) }.getOrNull().orEmpty()
        var filled = 0
        for (food in candidates) {
            val code = food.barcode?.takeIf { it.isNotBlank() } ?: continue
            val found = runCatching { remoteRepo.searchByBarcode(code) }.getOrNull()
            if (found?.imageUrl?.isNotBlank() == true) filled++
        }
        return filled
    }


    /**
     * Lokale Kandidaten: erst der normalisierte Suchindex (FoodSearchIndex: Präfix + Teilstring,
     * umlaut-tolerant, Popularität im Ranking), bei leerem Ergebnis/Indexfehler die bisherige
     * FTS-/LIKE-Suche. [allowInfix]=false für Anfrage-Varianten, damit nur die Originalanfrage den
     * (langsameren) Teilstring-Scan auslösen kann.
     */
    private suspend fun localFoodSearch(
        dao: ch.nutrisnap.app.data.db.FoodItemDao,
        q: String,
        allowInfix: Boolean = true
    ): List<FoodItem> {
        val indexed = runCatching { FoodSearchIndex.candidates(dao, q, allowInfix = allowInfix) }
            .getOrDefault(emptyList())
        if (indexed.isNotEmpty()) return indexed
        val fts = SearchUtils.toFtsMatchQuery(q)
        if (fts.isNotBlank()) {
            val hits = runCatching { dao.searchFts(fts) }.getOrDefault(emptyList())
            if (hits.isNotEmpty()) return hits
        }
        return runCatching { dao.search(q) }.getOrDefault(emptyList())
    }

    /**
     * Nur lokale DB + Custom Foods (schnell, offline). Für progressive Suche:
     * UI zeigt diese Treffer sofort, Remote folgt nach.
     *
     * Harte Relevanz-Untergrenze: Einträge ohne Textmatch (Score < WEAK) fliegen raus,
     * auch wenn sie hohe timesUsed haben — sonst landen oft getrackte Zutaten wie
     * „Würstchen“ oder „Zucker“ bei einer Suche nach „french dressing“ oben.
     */
    suspend fun searchLocalOnly(query: String): List<FoodItem> = withContext(Dispatchers.Default) {
        if (query.isBlank()) return@withContext emptyList()
        val variants = SearchUtils.localQueryVariants(query)
        val local = withFuzzyFallback(query, variants.withIndex().flatMap { (i, q) ->
            localFoodSearch(dao, q, allowInfix = i == 0)
        }).distinctBy { it.barcode ?: it.name.lowercase().trim() }
        val custom = variants.flatMap { q ->
            runCatching { customFoodDao.searchOnce(q) }.getOrDefault(emptyList())
        }.map { it.toFoodItem() }
            .distinctBy { it.barcode ?: it.name.lowercase().trim() }
        val combined = local + custom
        combined
            .distinctBy { it.barcode ?: (it.name.lowercase().trim() + "|" + (it.brand?.lowercase()?.trim() ?: "")) }
            .mapNotNull { with(ch.nutrisnap.app.domain.NutritionSanity) { it.sanitized() } }
            .let { FoodSearchRepository.cleanSearchResults(it) }
            // Deckung entscheidet, nicht nur ein Teiltreffer: Varianten-Anfragen
            // (Kompositum-Kopf, Synonyme) liefern Kandidaten, aber bewertet wird
            // immer gegen die Original-Anfrage.
            .let { FoodRanker.searchResults(it, query) }
            .take(20)
    }

    suspend fun searchAll(query: String): List<FoodItem> = withContext(Dispatchers.Default) {
        // Barcode shortcut: pure digit string 8–14 chars
        if (query.all { it.isDigit() } && query.length in 8..14) {
            val barcodeResult = remoteRepo.searchByBarcode(query)
            if (barcodeResult != null) return@withContext listOf(barcodeResult)
        }
        // Lokale Queries mit Varianten (Kompositum-Split, Tokens, Synonyme),
        // damit z.B. "kalbsplätzli" auch "Kalbs Plätzli" in custom_foods findet.
        val variants = SearchUtils.localQueryVariants(query)
        val local = withFuzzyFallback(query, variants.withIndex().flatMap { (i, q) ->
            localFoodSearch(dao, q, allowInfix = i == 0)
        }).distinctBy { it.barcode ?: it.name.lowercase().trim() }
        val custom = variants.flatMap { q ->
            runCatching { customFoodDao.searchOnce(q) }.getOrDefault(emptyList())
        }.map { it.toFoodItem() }
            .distinctBy { it.barcode ?: it.name.lowercase().trim() }
        val remoteList = remoteRepo.search(query)
        val names = (local + custom).map { it.name.lowercase() }.toSet()
        val combined = local + custom + remoteList.filter { it.name.lowercase() !in names }
        combined
            .distinctBy { it.barcode ?: (it.name.lowercase().trim() + "|" + (it.brand?.lowercase()?.trim() ?: "")) }
            .mapNotNull { with(ch.nutrisnap.app.domain.NutritionSanity) { it.sanitized() } }
            .let { FoodSearchRepository.cleanSearchResults(it) }
            // Ohne Deckung raus: timesUsed allein darf keine fremden Zutaten nach oben schieben
            .let { FoodRanker.searchResults(it, query) }
    }

    /** Ergänzt Näherungstreffer, wenn die Varianten zusammen zu wenig gefunden haben. */
    private suspend fun withFuzzyFallback(query: String, hits: List<FoodItem>): List<FoodItem> {
        if (hits.size >= MIN_HITS_BEFORE_FUZZY) return hits
        val fuzzy = runCatching { FoodSearchIndex.fuzzyCandidates(dao, query) }
            .getOrDefault(emptyList())
        return hits + fuzzy
    }

    suspend fun searchBarcode(barcode: String): FoodItem? {
        val bc = ch.nutrisnap.app.utils.BarcodeUtils.normalize(barcode)
        if (bc.isEmpty()) return null
        // 1) Eigene gespeicherte Produkte (z.B. per Etikett-Foto angelegt)
        customFoodDao.getByBarcode(bc)?.let { return it.toFoodItem() }
        // Fallback: falls Alt-Daten mit Leerzeichen gespeichert wurden
        if (bc != barcode) {
            customFoodDao.getByBarcode(barcode.trim())?.let { return it.toFoodItem() }
        }
        // 2) Lokaler food_items-Cache
        dao.searchByBarcode(bc)?.let { return with(ch.nutrisnap.app.domain.NutritionSanity) { it.sanitized() } ?: it }
        if (bc != barcode) {
            dao.searchByBarcode(barcode.trim())?.let { return with(ch.nutrisnap.app.domain.NutritionSanity) { it.sanitized() } ?: it }
        }
        // 3) Mitgelieferter Katalog: sofort da und ohne Netz. Das Bild lädt fetchMissingProductImages nach.
        FoodCatalog.byBarcode(bc)?.let {
            val food = stored(it)
            return with(ch.nutrisnap.app.domain.NutritionSanity) { food.sanitized() } ?: food
        }
        // 4) Remote (OFF / Swiss / …)
        return remoteRepo.searchByBarcode(bc) ?: remoteRepo.searchByBarcode(barcode.trim())
    }

    /**
     * Speichert CustomFood inkl. normalisiertem Barcode und spiegelt es in food_items,
     * damit Barcode-Suche lokal sofort trifft (nicht nur custom_foods).
     */
    suspend fun saveCustomFoodWithBarcode(item: CustomFoodItem): Long {
        val bc = ch.nutrisnap.app.utils.BarcodeUtils.normalize(item.barcode)
        // Vorhandenes eigenes Produkt mit demselben Barcode wird ueberschrieben statt
        // dupliziert (sonst haeuft jede Korrektur desselben Produkts eine neue Zeile an).
        val existingCustom = bc.ifBlank { null }?.let { customFoodDao.getByBarcode(it) }
        val normalized = item.copy(
            id = if (item.id != 0) item.id else (existingCustom?.id ?: 0),
            barcode = bc.ifBlank { null }
        )
        val id = customFoodDao.insert(normalized).toInt()
        // food_items-Spiegel: erneuter Scan findet das Produkt auch im lokalen Cache
        if (!bc.isNullOrBlank()) {
            val existing = dao.searchByBarcode(bc)
            val food = FoodItem(
                id = existing?.id ?: 0,
                name = normalized.name,
                brand = normalized.brand,
                barcode = bc,
                calories = normalized.calories,
                protein = normalized.protein,
                carbs = normalized.carbs,
                fat = normalized.fat,
                fiber = normalized.fiber,
                sugar = normalized.sugar,
                salt = normalized.salt,
                servingSize = normalized.portionSizeG.coerceAtLeast(1f),
                source = FoodSource.MANUAL,
                completenessScore = 95,
                timesUsed = existing?.timesUsed ?: 0
            )
            dao.insert(food)
        }
        customFoodDao.getById(id)?.let { saved ->
            pushSafely(SyncEntity.CUSTOM_FOOD, SyncOperation.UPSERT, saved.id.toString()) { SupabaseSync.upsertCustomFood(saved) }
        }
        return id.toLong()
    }

    /**
     * Treffer aus Katalog oder Netz haben noch keine eigene Zeile. Beim Verwenden bekommen sie eine:
     * Daran hängen später Bild, Mikronährstoffe und «oft verwendet».
     */
    suspend fun stored(food: FoodItem): FoodItem {
        if (food.id != 0 || food.source == FoodSource.MANUAL) return food
        val known = if (food.barcode.isNullOrBlank()) dao.findByName(food.name, food.brand)
        else dao.searchByBarcode(food.barcode)
        return known ?: food.copy(id = dao.insert(food).toInt())
    }

    suspend fun getById(id: Int): FoodItem?                = dao.getById(id)
    suspend fun saveCustomFood(item: FoodItem): Long       = dao.insert(item)
    suspend fun deleteFood(item: FoodItem)                 = dao.delete(item)
}

