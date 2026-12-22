package ch.nutrisnap.app.domain

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.isFoodEntry
import ch.nutrisnap.app.data.model.isRecipeEntry
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.FoodItemRepository
import ch.nutrisnap.app.data.repository.RecipeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate

// ============================================================
// Holt die Mikronährstoffe der letzten Tage aus dem Tagebuch; die Auswertung steht in
// NutrientTrends.kt.
//
// Datenquellen pro Tagebuch-Eintrag:
//  - FOOD:   FoodItem (Werte pro 100g) * amountGrams/100
//  - RECIPE: Recipe.microNutrientsJson (Werte pro Portion, seit Migration 36->37
//            persistiert) * amountGrams (= Portionsfaktor bei Rezept-Einträgen)
//  - MANUAL: keine Mikronährstoff-Basis vorhanden, gilt als unbekannt
// ============================================================

class NutrientDeficiencyEngine(
    private val diaryRepository: DiaryRepository,
    private val foodItemRepository: FoodItemRepository,
    private val recipeRepository: RecipeRepository
) {
    suspend fun analyzeTrend(daysBack: Int = 14): NutrientDeficiencyResult {
        // Der laufende Tag ist erst halb gegessen und zählt nicht.
        val today = LocalDate.now().toString()
        val entries = diaryRepository.getDiaryEntriesLastNDays(daysBack + 1).filter { it.dateStr < today }

        // Caches, damit wiederkehrende Zutaten/Rezepte nicht mehrfach aus der DB
        // geladen werden (typischerweise wenige distinkte Foods/Rezepte über 14 Tage).
        val foodCache = mutableMapOf<Int, FoodItem?>()
        val recipeMicrosCache = mutableMapOf<Long, Map<String, Float>?>()
        val days = entries.groupBy { it.dateStr }.values.map { dayEntries ->
            dayEntries.map { MicroIntake(it.calories, microsForEntry(it, foodCache, recipeMicrosCache).orEmpty()) }
        }
        return NutrientTrends.analyze(days)
    }

    /** Mikronährstoffe (in Gramm, absolut für diesen Eintrag) oder null falls nicht ermittelbar. */
    private suspend fun microsForEntry(
        entry: DiaryEntry,
        foodCache: MutableMap<Int, FoodItem?>,
        recipeMicrosCache: MutableMap<Long, Map<String, Float>?>
    ): Map<String, Float>? = when {
        entry.isFoodEntry -> {
            val food = foodCache.getOrPut(entry.foodItemId) { foodItemRepository.getById(entry.foodItemId) }
            food?.let { with(RecipeNutritionAnalyzer) { it.scaledMicros(entry.amountGrams / 100f) } }
        }
        entry.isRecipeEntry -> {
            val recipeId = -(entry.foodItemId).toLong()
            val perServing = recipeMicrosCache.getOrPut(recipeId) { loadRecipeMicrosPerServing(recipeId) }
            // amountGrams speichert bei Rezept-Einträgen den Portionsfaktor, nicht Gramm
            // (siehe DiaryEntry-Dokumentation in Models.kt) — direkt als Multiplikator nutzbar.
            perServing?.mapValues { (_, v) -> v * entry.amountGrams }
        }
        else -> null // MANUAL: keine Mikronährstoff-Basis vorhanden
    }

    private suspend fun loadRecipeMicrosPerServing(recipeId: Long): Map<String, Float>? {
        val raw = recipeRepository.getById(recipeId)?.microNutrientsJson ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            buildMap<String, Float> { obj.keys().forEach { k -> put(k, obj.getDouble(k).toFloat()) } }
        }.getOrNull()
    }
}

// ============================================================
// ViewModel — manuell instanziiert wie InsightsViewModel (kein Hilt im Projekt)
// ============================================================

class NutrientDeficiencyViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val engine = NutrientDeficiencyEngine(
        DiaryRepository(db),
        FoodItemRepository(db),
        RecipeRepository(db, app)
    )

    private val _result = MutableStateFlow(NutrientDeficiencyResult(0, NutrientTrends.MIN_TRACKED_DAYS, emptyList()))
    val result: StateFlow<NutrientDeficiencyResult> = _result.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    init { load() }

    fun load(daysBack: Int = 14) {
        viewModelScope.launch {
            _isLoading.value = true
            _result.value = engine.analyzeTrend(daysBack)
            _isLoading.value = false
        }
    }
}
