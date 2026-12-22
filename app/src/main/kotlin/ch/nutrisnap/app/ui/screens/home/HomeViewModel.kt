package ch.nutrisnap.app.ui.screens.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.repository.DailyTargetRepository
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.StatsRepository
import ch.nutrisnap.app.data.repository.UserProfileRepository
import ch.nutrisnap.app.data.repository.WeightRepository
import ch.nutrisnap.app.domain.DayTarget
import ch.nutrisnap.app.domain.GoalMode
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_MEAL_ORDER
import ch.nutrisnap.app.ui.theme.KEY_WATER_GOAL_ML
import ch.nutrisnap.app.ui.theme.KEY_MANUAL_ACTIVITY_ENABLED
import ch.nutrisnap.app.ui.theme.KEY_AGGRESSIVE_SPORT_DAY
import ch.nutrisnap.app.ui.theme.KEY_PRIORITY_NUTRIENTS
import ch.nutrisnap.app.data.model.ManualActivityEntry
import ch.nutrisnap.app.data.model.WaterEntry
import ch.nutrisnap.app.data.repository.FoodItemRepository
import ch.nutrisnap.app.data.repository.RecipeRepository
import ch.nutrisnap.app.domain.DailyMicronutrientAggregator
import ch.nutrisnap.app.domain.HealthScoreBreakdown
import ch.nutrisnap.app.domain.HealthScoreCalculator
import ch.nutrisnap.app.domain.HealthScoreInput
import ch.nutrisnap.app.domain.PriorityNutrientStatus
import ch.nutrisnap.app.domain.parsePriorityNutrientKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate

data class MealOverview(
    val type:    MealType,
    val label:   String,
    val icon:    String,
    val kcal:    Float,
    val count:   Int,
    /** Optionaler Mahlzeit-Score 0–100 (null = zu wenig geloggt). */
    val healthScore: Int? = null
)

/**
 * Offene Darlegung der Ziel-Rechnung (Home & ggf. Analyse).
 * Alle Werte nullable/0 wenn die jeweilige Datenquelle fehlt.
 */
data class CalorieBreakdown(
    val formulaBmrKcal: Int? = null,
    val formulaTdeeKcal: Int? = null,
    val trendTdeeKcal: Int? = null,
    val maintenanceKcal: Int = 0,
    val deficitKcal: Int = 0,
    val activityBonusKcal: Int = 0,
    val targetKcal: Int = 0,
    /** Ziel vor Mindestziel; < targetKcal ⇒ Mindestziel wurde angehoben. */
    val rawTargetKcal: Int = 0,
    val isTrendBased: Boolean = false,
    val confidencePercent: Int = 0,
    val weightChangeKg: Float? = null,
    val avgIntakeKcal: Int? = null,
    val avgActiveKcal: Int? = null,
    val todayActiveKcal: Int? = null,
    val trendOverlapDays: Int = 0,
    val trendSpanDays: Int = 0,
    val weeklyTargetLossKg: Float? = null,
    /** Manuelle Aktivitätskcal heute — fließen 1:1 ins Ziel (nicht gedämpft). */
    val manualActivityKcal: Int? = null
)

data class HomeUiState(
    val greeting:      String  = "Hallo",
    val totalCalories: Float   = 0f,
    val totalProtein:  Float   = 0f,
    val totalCarbs:    Float   = 0f,
    val totalFat:      Float   = 0f,
    val calorieGoal:   Float   = 2000f,
    val burnedKcal:    Float   = 0f,
    val proteinGoal:   Float   = 120f,
    val carbsGoal:     Float   = 220f,
    val fatGoal:       Float   = 65f,
    val totalFiber:    Float   = 0f,
    val fiberGoal:     Float   = FIBER_GOAL_G,
    val streak:        Int     = 0,
    val lastWeightKg:  Float?  = null,
    val previousWeightKg: Float? = null,
    /** Gewichtstrend in kg/Woche (negativ = Abnahme); null bei zu wenig Daten. */
    val weeklyWeightRateKg: Float? = null,
    val meals:         List<MealOverview> = emptyList(),
    // Wenn true, ist calorieGoal bereits das fertige AdaptiveTdeeCalculator-Ziel
    // (inkl. gedämpftem Aktivitätsbonus) — burnedKcal wird dann nur noch angezeigt,
    // nicht nochmal addiert. Wenn false (z.B. Profil unvollständig, zu wenig
    // Verlaufsdaten), gilt die alte, einfache Logik: statisches Ziel + voller Kalorienverbrauch.
    val isAdaptiveTarget: Boolean = false,
    /** Einstellung „Fix": Profilziel gilt unverändert, Sport wird nicht dazugerechnet. */
    val isFixedTarget: Boolean = false,
    // 0-100, nur relevant wenn isAdaptiveTarget true ist.
    val tdeeConfidence: Int = 0,
    /** Vollständige Rechnung für transparente Anzeige auf dem Home-Screen. */
    val calorieBreakdown: CalorieBreakdown? = null,
    /** Settings: manuelles Aktivitätstracking aktiv. */
    val manualActivityEnabled: Boolean = false,
    /** Heute manuell eingetragene Aktivitätskalorien (null = kein Eintrag). */
    val manualActivityKcal: Float? = null,
    /** true = Aktivitätsabweichung ×100% statt ×75%. */
    val aggressiveSportDay: Boolean = false,
    /** Angezeigter Tag (heute oder gestern). */
    val selectedDate: LocalDate = LocalDate.now(),
    val isViewingToday: Boolean = true,
    /** Getrunkenes Wasser heute in ml. */
    val waterMl: Int = 0,
    /** Tagesziel Wasser in ml. */
    val waterGoalMl: Int = DEFAULT_WATER_GOAL_ML
) {
    /** Budget = Basis-Ziel + verbrannte Aktivitätskalorien (nur wenn nicht schon im adaptiven Ziel enthalten) */
    val adjustedGoal: Float get() = if (isAdaptiveTarget || isFixedTarget) calorieGoal else calorieGoal + burnedKcal
    /** Übrig = Budget - gegessen (nie negativ) */
    val remaining:    Float get() = (adjustedGoal - totalCalories).coerceAtLeast(0f)
    val remainingProtein: Float get() = (proteinGoal - totalProtein).coerceAtLeast(0f)
    val remainingCarbs: Float get() = (carbsGoal - totalCarbs).coerceAtLeast(0f)
    val remainingFat: Float get() = (fatGoal - totalFat).coerceAtLeast(0f)
}

/** D-A-CH-Richtwert Ballaststoffe ≥30 g/Tag. */
const val FIBER_GOAL_G = 30f

/** Standard-Trinkziel (2,5 l), orientiert an D-A-CH-Empfehlungen. */
const val DEFAULT_WATER_GOAL_ML = 2500

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val db          = NutriDatabase.getInstance(app)
    private val diaryRepo   = DiaryRepository(db)
    private val profileRepo = UserProfileRepository(db)
    private val weightRepo  = WeightRepository(db)
    private val statsRepo   = StatsRepository(db)
    private val targetRepo  = DailyTargetRepository(app, db)
    private val manualActivityDao = db.manualActivityDao()
    private val waterDao = db.waterDao()
    private val microAggregator = DailyMicronutrientAggregator(
        FoodItemRepository(db),
        RecipeRepository(db, app)
    )

    private val _streak = MutableStateFlow(0)

    /**
     * Angezeigter Tag (heute/gestern). Kalendertag wird minütlich geprüft:
     * nur wenn man „heute“ anschaut, springt die Ansicht nach Mitternacht mit.
     */
    private val _selectedDate = MutableStateFlow(LocalDate.now())
    private val _calendarToday = MutableStateFlow(LocalDate.now())

    init {
        refreshStreak()
        viewModelScope.launch {
            while (true) {
                val now = LocalDate.now()
                if (_calendarToday.value != now) {
                    val previousToday = _calendarToday.value
                    _calendarToday.value = now
                    if (_selectedDate.value == previousToday) {
                        _selectedDate.value = now
                    }
                    refreshStreak()
                }
                kotlinx.coroutines.delay(60_000)
            }
        }
    }

    fun showYesterday() {
        _selectedDate.value = LocalDate.now().minusDays(1)
    }

    fun showToday() {
        _selectedDate.value = LocalDate.now()
    }

    /**
     * Nur die Preferences, die dieser Screen auswertet.
     *
     * Vorher hing [uiState] am gesamten `notifDataStore`. Jeder Preference-Write –
     * Theme, Rezept-Grid, Wasser-Tracker, Import-Einstellung – liess damit den
     * combine-Block komplett neu laufen: Trend-TDEE-Regression plus rund 200
     * `LocalDate.parse` über Gewichts-, Tages- und Aktivitätsdaten.
     */
    private data class HomePrefs(
        val mealOrderRaw: String?,
        val manualActivityEnabled: Boolean,
        val aggressiveSportDay: Boolean,
        val waterGoalMl: Int?
    )

    private val homePrefs: Flow<HomePrefs> = app.notifDataStore.data
        .map { p ->
            HomePrefs(
                mealOrderRaw = p[KEY_MEAL_ORDER],
                manualActivityEnabled = p[KEY_MANUAL_ACTIVITY_ENABLED] ?: false,
                aggressiveSportDay = p[KEY_AGGRESSIVE_SPORT_DAY] ?: false,
                waterGoalMl = p[KEY_WATER_GOAL_ML]
            )
        }
        .distinctUntilChanged()

    /** Dito für die Priority-Mikros: deren Aggregation liest die Mikro-JSON jedes Eintrags. */
    private val priorityNutrientKeys: Flow<List<String>> = app.notifDataStore.data
        .map { parsePriorityNutrientKeys(it[KEY_PRIORITY_NUTRIENTS]) }
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<HomeUiState> = _selectedDate.flatMapLatest { selected ->
        combine(
            diaryRepo.getEntriesForDate(selected),
            profileRepo.get(),
            _streak,
            targetRepo.observe(selected),
            homePrefs,
            waterDao.getForDate(selected.toString())
        ) { args ->
        val entries       = args[0] as List<ch.nutrisnap.app.data.model.DiaryEntry>
        val viewingToday  = selected == LocalDate.now()
        val profile        = args[1] as ch.nutrisnap.app.data.repository.UserProfile
        val streak         = args[2] as Int
        val target         = args[3] as DayTarget
        val prefs          = args[4] as HomePrefs
        val waterEntry     = args[5] as WaterEntry?

        val mealOrder = ch.nutrisnap.app.data.model.parseMealOrder(prefs.mealOrderRaw)
        val orderedMealMeta = mealOrder.map { type -> MEAL_META.first { it.first == type } }

        val byMeal = entries.groupBy { it.mealType }

        val weightByDate = target.weightByDate
        // Neuestes Gewicht unabhängig von Quelle (manuell oder HC), nicht nur "heute erfasst".
        val sortedWeightDates = weightByDate.keys.sortedDescending()
        val mergedLastWeightKg = sortedWeightDates.getOrNull(0)?.let { weightByDate[it] }
        val mergedPreviousWeightKg = sortedWeightDates.getOrNull(1)?.let { weightByDate[it] }
        val manualEnabled = prefs.manualActivityEnabled
        val manualToday = target.manualActiveKcal
        val aggressiveSport = prefs.aggressiveSportDay
        val weeklyGoalKg = profile.weeklyTargetLossKg?.takeIf { it > 0f }
        val adaptiveTarget = target.adaptive

        val breakdown = adaptiveTarget?.let { t ->
            CalorieBreakdown(
                formulaBmrKcal = t.formulaBmrKcal,
                formulaTdeeKcal = t.formulaTdeeKcal,
                trendTdeeKcal = t.trendTdeeKcal,
                maintenanceKcal = t.maintenanceKcal,
                deficitKcal = t.deficitKcal,
                activityBonusKcal = t.activityBonusKcal,
                targetKcal = target.kcal,
                rawTargetKcal = t.rawTargetKcal,
                isTrendBased = t.isTrendBased,
                confidencePercent = t.confidencePercent,
                weightChangeKg = t.weightChangeKg,
                avgIntakeKcal = t.avgIntakeKcal,
                avgActiveKcal = t.avgActiveKcal,
                todayActiveKcal = t.todayActiveKcal,
                trendOverlapDays = t.trendOverlapDays,
                trendSpanDays = t.trendSpanDays,
                weeklyTargetLossKg = weeklyGoalKg,
                manualActivityKcal = manualToday?.toInt()?.takeIf { it > 0 }
            )
        }

        HomeUiState(
            greeting      = greetingForHour(),
            totalCalories = entries.sumOf { it.calories.toDouble() }.toFloat(),
            totalProtein  = entries.sumOf { it.protein.toDouble() }.toFloat(),
            totalCarbs    = entries.sumOf { it.carbs.toDouble() }.toFloat(),
            totalFat      = entries.sumOf { it.fat.toDouble() }.toFloat(),
            totalFiber    = entries.sumOf { it.fiber.toDouble() }.toFloat(),
            calorieGoal   = if (adaptiveTarget != null) target.kcal.toFloat()
                            else profile.dailyCalorieGoal.toFloat(),
            burnedKcal    = target.activeKcal.toFloat(),
            proteinGoal   = target.proteinG,
            carbsGoal     = target.carbsG,
            fatGoal       = target.fatG,
            streak        = streak,
            lastWeightKg  = mergedLastWeightKg ?: profile.weightKg.takeIf { it > 0f },
            previousWeightKg = mergedPreviousWeightKg,
            weeklyWeightRateKg = ch.nutrisnap.app.domain.WeightTrend.weeklyRateKg(weightByDate, LocalDate.now()),
            isAdaptiveTarget = adaptiveTarget != null,
            isFixedTarget = target.mode == GoalMode.FIXED,
            tdeeConfidence   = adaptiveTarget?.confidencePercent ?: 0,
            calorieBreakdown = breakdown,
            manualActivityEnabled = manualEnabled,
            // Auch ohne Toggle anzeigen, wenn für den Tag ein Eintrag existiert
            manualActivityKcal = manualToday?.toFloat(),
            aggressiveSportDay = aggressiveSport,
            selectedDate = selected,
            isViewingToday = viewingToday,
            fiberGoal = profile.fiberGoalG,
            waterMl = waterEntry?.amountMl ?: 0,
            waterGoalMl = (prefs.waterGoalMl ?: DEFAULT_WATER_GOAL_ML).coerceIn(500, 6000),
            meals         = orderedMealMeta.map { (type, label, icon) ->
                val mealEntries = byMeal[type] ?: emptyList()
                val mealKcal = mealEntries.sumOf { it.calories.toDouble() }.toFloat()
                val mealProtein = mealEntries.sumOf { it.protein.toDouble() }.toFloat()
                val mealCarbs = mealEntries.sumOf { it.carbs.toDouble() }.toFloat()
                val mealFat = mealEntries.sumOf { it.fat.toDouble() }.toFloat()
                val mealFiber = mealEntries.sumOf { it.fiber.toDouble() }.toFloat()
                val share = mealCalorieShare(type)
                val dayGoal = target.kcal.toFloat().coerceAtLeast(1f)
                val mealScore = if (mealKcal >= HealthScoreCalculator.MIN_KCAL_FOR_SCORE) {
                    HealthScoreCalculator.compute(
                        HealthScoreInput(
                            caloriesEaten = mealKcal,
                            calorieGoal = dayGoal * share,
                            proteinEaten = mealProtein,
                            proteinGoal = target.proteinG * share,
                            carbsEaten = mealCarbs,
                            carbsGoal = target.carbsG * share,
                            fatEaten = mealFat,
                            fatGoal = target.fatG * share,
                            fiberEaten = mealFiber,
                            fiberGoal = profile.fiberGoalG * share,
                            priorityNutrientPcts = emptyList()
                        )
                    ).score
                } else null
                MealOverview(
                    type  = type, label = label, icon = icon,
                    kcal  = mealKcal,
                    count = mealEntries.size,
                    healthScore = mealScore
                )
            }
        )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /**
     * Priority-Mikronährstoffe für den angezeigten Tag (bis zu 6 sticky Cards).
     * Keys aus DataStore [KEY_PRIORITY_NUTRIENTS], sonst Default-Liste.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val priorityNutrients: StateFlow<List<PriorityNutrientStatus>> =
        _selectedDate.flatMapLatest { selected ->
            combine(
                diaryRepo.getEntriesForDate(selected),
                priorityNutrientKeys,
                profileRepo.get().map { it.fiberGoalG }.distinctUntilChanged()
            ) { entries, keys, fiberGoal ->
                Triple(entries, keys, fiberGoal)
            }.mapLatest { (entries, keys, fiberGoal) ->
                runCatching { microAggregator.priorityStatuses(entries, keys, fiberGoal) }
                    .getOrDefault(emptyList())
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Tages-Health-Score aus Makros + Priority-Mikros (transparent, 0–100). */
    val healthScore: StateFlow<HealthScoreBreakdown?> =
        combine(uiState, priorityNutrients) { state, micros ->
            if (state.totalCalories < HealthScoreCalculator.MIN_KCAL_FOR_SCORE) return@combine null
            HealthScoreCalculator.compute(
                HealthScoreInput(
                    caloriesEaten = state.totalCalories,
                    calorieGoal = state.adjustedGoal,
                    proteinEaten = state.totalProtein,
                    proteinGoal = state.proteinGoal,
                    carbsEaten = state.totalCarbs,
                    carbsGoal = state.carbsGoal,
                    fatEaten = state.totalFat,
                    fatGoal = state.fatGoal,
                    fiberEaten = state.totalFiber,
                    fiberGoal = state.fiberGoal,
                    priorityNutrientPcts = micros.mapNotNull { it.scoreContribution }
                )
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun logWeight(kg: Float, date: LocalDate = _selectedDate.value) {
        viewModelScope.launch {
            weightRepo.logWeight(date, kg)
            refreshStreak()
        }
    }

    /** true, wenn für heute bereits ein manueller Gewichtseintrag existiert. */
    suspend fun hasWeightForToday(): Boolean = weightRepo.hasWeightForToday()

    fun logManualActivity(kcal: Float, date: LocalDate = _selectedDate.value) {
        viewModelScope.launch {
            val key = date.toString()
            if (kcal <= 0f) {
                manualActivityDao.delete(key)
            } else {
                manualActivityDao.upsert(
                    ManualActivityEntry(
                        dateStr = key,
                        activeCaloriesKcal = kcal
                    )
                )
            }
        }
    }

    /** +[deltaMl] ml Wasser für den angezeigten Tag (Standard +250). */
    fun addWater(deltaMl: Int = 250, date: LocalDate = _selectedDate.value) {
        if (deltaMl == 0) return
        viewModelScope.launch {
            val key = date.toString()
            val current = waterDao.getForDateOnce(key)?.amountMl ?: 0
            val next = (current + deltaMl).coerceAtLeast(0)
            if (next == 0) waterDao.delete(key)
            else waterDao.upsert(WaterEntry(dateStr = key, amountMl = next))
        }
    }

    fun refreshStreak() {
        viewModelScope.launch { _streak.value = statsRepo.calculateStreak() }
    }

    private fun greetingForHour(): String {
        val hour = java.time.LocalTime.now().hour
        return when {
            hour < 12 -> "Guten Morgen"
            hour < 18 -> "Guten Tag"
            else      -> "Guten Abend"
        }
    }

    /** Anteil am Tagesziel für den Mahlzeit-Score (Kalorien/Makros anteilig). */
    private fun mealCalorieShare(type: MealType): Float = when (type) {
        MealType.BREAKFAST -> 0.25f
        MealType.LUNCH -> 0.35f
        MealType.DINNER -> 0.30f
        MealType.SNACK -> 0.10f
    }

    companion object {
        /** Typ, Anzeigename, Icon. Die Akzentfarbe löst die UI über `mealAccent()` auf. */
        val MEAL_META = listOf(
            Triple(MealType.BREAKFAST, "Frühstück",   "☀️"),
            Triple(MealType.LUNCH,     "Mittagessen", "🌤️"),
            Triple(MealType.DINNER,    "Abendessen",  "🌙"),
            Triple(MealType.SNACK,     "Snacks",      "🍎")
        )
    }
}

