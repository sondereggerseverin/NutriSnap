package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.isFoodEntry
import ch.nutrisnap.app.data.model.isRecipeEntry
import ch.nutrisnap.app.data.repository.FoodItemRepository
import ch.nutrisnap.app.data.repository.RecipeRepository
import org.json.JSONObject

/**
 * Priority-Mikronährstoffe auf dem Home-Screen (Micron-inspiriert).
 *
 * Nutzer wählt bis zu [MAX_PRIORITY_NUTRIENTS] Nährstoffe, die dauerhaft
 * als Status-Cards sichtbar bleiben. Werte kommen aus denselben Quellen wie
 * [NutrientDeficiencyEngine] (FoodItem pro 100g × Menge, Recipe.microNutrientsJson).
 *
 * Alle Roh-Werte in Gramm; Anzeige über [MICRO_META].factor / [NRV_REFERENCE].
 */

const val MAX_PRIORITY_NUTRIENTS = 6

/**
 * Default-Auswahl: häufige Lücken + Ballaststoffe.
 * Nur Keys mit [NRV_REFERENCE] oder explizitem Ziel (fiber via [FIBER_GOAL_G_DOMAIN]).
 */
val DEFAULT_PRIORITY_NUTRIENT_KEYS: List<String> = listOf(
    "fiber",
    "vitaminD",
    "iron",
    "magnesium",
    "vitaminC",
    "calcium"
)

/** D-A-CH-Richtwert Ballaststoffe ≥30 g/Tag (gleiche Konstante wie HomeViewModel). */
const val FIBER_GOAL_G_DOMAIN = 30f

enum class PriorityNutrientLevel {
    /** Zielnährstoff ≥ 80 % erreicht, bzw. Höchstmenge nicht überschritten */
    OK,
    /** Zielnährstoff 40–79 %, bzw. Höchstmenge bis 130 % */
    LOW,
    /** Zielnährstoff < 40 %, bzw. Höchstmenge über 130 % */
    CRITICAL,
    /** Kein Referenzwert / keine Daten */
    UNKNOWN
}

data class PriorityNutrientStatus(
    val key: String,
    val label: String,
    val unit: String,
    /** Tageszufuhr in Anzeige-Einheit (mg/µg/g). */
    val amountDisplay: Float,
    /** Tagesziel in Anzeige-Einheit, null wenn kein NRV/Ziel. */
    val goalDisplay: Float?,
    /** 0–100+ Prozent des Ziels, null wenn kein Ziel. */
    val pctOfGoal: Int?,
    val level: PriorityNutrientLevel,
    /**
     * true = der Referenzwert ist eine Höchstmenge (Salz, Zucker, gesättigte
     * Fettsäuren). Überschreitung ist dann ein Problem, keine Leistung.
     */
    val isLimit: Boolean = false,
    /**
     * false = für diesen Nährstoff liegt an diesem Tag kein einziger Messwert vor
     * (manuelle Einträge, Lebensmittel/Rezepte ohne Mikro-Daten). Das ist NICHT dasselbe
     * wie "0 mg gegessen" und darf weder rot noch als 0 % angezeigt werden.
     */
    val hasData: Boolean = true
) {
    /**
     * Beitrag zum Tages-Score, 0–100. Bei Zielnährstoffen der Erfüllungsgrad, bei
     * Höchstmengen der Abstand zur Überschreitung: 100 % Salz = 100 Punkte,
     * 150 % = 50, ab 200 % = 0. Vorher floss `pctOfGoal` direkt ein, womit
     * doppelte Salzmenge den Mikro-Score auf 100 gezogen hätte.
     */
    val scoreContribution: Int?
        get() = pctOfGoal?.let { pct ->
            if (isLimit) (200 - pct).coerceIn(0, 100) else pct.coerceIn(0, 100)
        }
}

/**
 * Parst die DataStore-Zeichenkette (kommagetrennt) in gültige Keys.
 * Ungültige Keys werden verworfen; leere Eingabe → Default-Liste.
 */
fun parsePriorityNutrientKeys(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return DEFAULT_PRIORITY_NUTRIENT_KEYS
    val parsed = raw.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() && MICRO_META.containsKey(it) }
        .distinct()
        .take(MAX_PRIORITY_NUTRIENTS)
    return parsed.ifEmpty { DEFAULT_PRIORITY_NUTRIENT_KEYS }
}

fun serializePriorityNutrientKeys(keys: List<String>): String =
    keys.filter { MICRO_META.containsKey(it) }
        .distinct()
        .take(MAX_PRIORITY_NUTRIENTS)
        .joinToString(",")

/**
 * Baut Status-Liste aus bereits aggregierten Tages-Totals (Werte in Gramm).
 */
fun buildPriorityStatuses(
    keys: List<String>,
    totalsGrams: Map<String, Float>,
    fiberGoalG: Float = FIBER_GOAL_G_DOMAIN
): List<PriorityNutrientStatus> {
    return keys.map { key ->
        val meta = MICRO_META[key]
        val label = meta?.first ?: key
        val unit = meta?.second ?: "g"
        val factor = meta?.third ?: 1f
        val hasData = totalsGrams.containsKey(key)
        val grams = totalsGrams[key] ?: 0f
        val amountDisplay = grams * factor

        val goalGrams: Float? = if (key == "fiber") fiberGoalG else referenceFor(key)
        val isLimit = key in MICRO_LIMITS
        val goalDisplay = goalGrams?.let { it * factor }
        // Ohne Messwerte kein Prozentwert: sonst würde "keine Daten" als 0 % gewertet
        // (rote Kachel + Abzug im Tages-Score).
        val pct = if (!hasData) null else goalGrams?.let { g ->
            if (g <= 0f) null else ((grams / g) * 100f).toInt().coerceAtLeast(0)
        }
        val level = when {
            pct == null -> PriorityNutrientLevel.UNKNOWN
            // Höchstmengen: wenig ist gut, Überschreitung ist das Problem
            isLimit && pct <= 100 -> PriorityNutrientLevel.OK
            isLimit && pct <= 130 -> PriorityNutrientLevel.LOW
            isLimit -> PriorityNutrientLevel.CRITICAL
            pct >= 80 -> PriorityNutrientLevel.OK
            pct >= 40 -> PriorityNutrientLevel.LOW
            else -> PriorityNutrientLevel.CRITICAL
        }
        PriorityNutrientStatus(
            key = key,
            label = label,
            unit = unit,
            amountDisplay = amountDisplay,
            goalDisplay = goalDisplay,
            pctOfGoal = pct,
            level = level,
            isLimit = isLimit,
            hasData = hasData
        )
    }
}

/**
 * Aggregiert Mikronährstoffe für eine Liste von Tagebuch-Einträgen (ein Tag).
 * Gleiche Datenquellen-Logik wie [NutrientDeficiencyEngine].
 */
class DailyMicronutrientAggregator(
    private val foodItemRepository: FoodItemRepository,
    private val recipeRepository: RecipeRepository
) {
    suspend fun totalsForEntries(entries: List<DiaryEntry>): Map<String, Float> {
        if (entries.isEmpty()) return emptyMap()
        val foodCache = mutableMapOf<Int, FoodItem?>()
        val recipeCache = mutableMapOf<Long, Map<String, Float>?>()
        val maps = entries.mapNotNull { entry -> microsForEntry(entry, foodCache, recipeCache) }
        return sumMaps(maps)
    }

    data class NutrientContributor(
        val name: String,
        /** Beitrag in Gramm (Rohwert, wie totals). */
        val amountGrams: Float
    )

    /**
     * Top-Lebensmittel/Rezepte des Tages für einen Nährstoff-Key (absteigend).
     * Leere Liste = keine Einträge mit diesem Mikrowert in den geloggten Foods.
     */
    suspend fun topContributors(
        entries: List<DiaryEntry>,
        key: String,
        limit: Int = 8
    ): List<NutrientContributor> {
        if (entries.isEmpty() || key.isBlank()) return emptyList()
        val foodCache = mutableMapOf<Int, FoodItem?>()
        val recipeCache = mutableMapOf<Long, Map<String, Float>?>()
        val byName = linkedMapOf<String, Float>()
        for (entry in entries) {
            val micros = microsForEntry(entry, foodCache, recipeCache) ?: continue
            val grams = micros[key] ?: continue
            if (grams <= 0f) continue
            val name = entry.foodName.ifBlank {
                when {
                    entry.isFoodEntry -> foodCache[entry.foodItemId]?.name ?: "Lebensmittel"
                    entry.isRecipeEntry -> "Rezept"
                    else -> "Eintrag"
                }
            }
            byName[name] = (byName[name] ?: 0f) + grams
        }
        // Fiber oft nur am DiaryEntry
        if (key == "fiber") {
            for (entry in entries) {
                if (entry.fiber > 0f) {
                    val name = entry.foodName.ifBlank { "Eintrag" }
                    // nur addieren wenn noch nicht aus FoodItem-Micros
                    if (name !in byName) {
                        byName[name] = (byName[name] ?: 0f) + entry.fiber
                    }
                }
            }
        }
        return byName.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { NutrientContributor(it.key, it.value) }
    }

    suspend fun priorityStatuses(
        entries: List<DiaryEntry>,
        keys: List<String>,
        fiberGoalG: Float = FIBER_GOAL_G_DOMAIN
    ): List<PriorityNutrientStatus> {
        val totals = totalsForEntries(entries)
        // Fiber steht oft direkt auf dem DiaryEntry (auch ohne FoodItem-Lookup).
        val fiberFromEntries = entries.sumOf { it.fiber.toDouble() }.toFloat()
        val merged = if (fiberFromEntries > 0f && (totals["fiber"] ?: 0f) < fiberFromEntries) {
            totals + ("fiber" to fiberFromEntries)
        } else {
            totals
        }
        return buildPriorityStatuses(keys, merged, fiberGoalG)
    }

    private suspend fun microsForEntry(
        entry: DiaryEntry,
        foodCache: MutableMap<Int, FoodItem?>,
        recipeCache: MutableMap<Long, Map<String, Float>?>
    ): Map<String, Float>? = when {
        entry.isFoodEntry -> {
            val food = foodCache.getOrPut(entry.foodItemId) {
                foodItemRepository.getById(entry.foodItemId)
            }
            food?.let { with(RecipeNutritionAnalyzer) { it.scaledMicros(entry.amountGrams / 100f) } }
        }
        entry.isRecipeEntry -> {
            val recipeId = -(entry.foodItemId).toLong()
            val perServing = recipeCache.getOrPut(recipeId) { loadRecipeMicrosPerServing(recipeId) }
            perServing?.mapValues { (_, v) -> v * entry.amountGrams }
        }
        else -> null
    }

    private suspend fun loadRecipeMicrosPerServing(recipeId: Long): Map<String, Float>? {
        val raw = recipeRepository.getById(recipeId)?.microNutrientsJson ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            buildMap<String, Float> {
                obj.keys().forEach { k -> put(k, obj.getDouble(k).toFloat()) }
            }
        }.getOrNull()
    }

    private fun sumMaps(maps: List<Map<String, Float>>): Map<String, Float> =
        maps.fold(emptyMap()) { acc, m ->
            (acc.keys + m.keys).associateWith { (acc[it] ?: 0f) + (m[it] ?: 0f) }
        }
}
