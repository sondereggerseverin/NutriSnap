package ch.nutrisnap.app.ui.screens.diary

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.*
import ch.nutrisnap.app.data.model.favoriteKey
import ch.nutrisnap.app.domain.FoodRanker
import ch.nutrisnap.app.domain.FoodSearchText
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.FavoriteFoodRepository
import ch.nutrisnap.app.data.repository.FoodItemRepository
import ch.nutrisnap.app.data.repository.RecipeRepository
import ch.nutrisnap.app.data.repository.UserProfileRepository
import ch.nutrisnap.app.data.repository.WeightRepository
import ch.nutrisnap.app.domain.AdaptiveTdeeCalculator
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.edit
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_AGGRESSIVE_SPORT_DAY
import ch.nutrisnap.app.ui.theme.KEY_MANUAL_ACTIVITY_ENABLED
import ch.nutrisnap.app.ui.theme.KEY_WATER_GOAL_ML
import ch.nutrisnap.app.ui.screens.home.DEFAULT_WATER_GOAL_ML
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

data class DiaryUiState(
    val selectedDate:  LocalDate        = LocalDate.now(),
    val entries:       List<DiaryEntry> = emptyList(),
    val totalCalories: Float            = 0f,
    val totalProtein:  Float            = 0f,
    val totalCarbs:    Float            = 0f,
    val totalFat:      Float            = 0f,
    val totalFiber:    Float            = 0f,
    val calorieGoal:   Float            = 2000f,
    val proteinGoal:   Float            = 120f,
    val carbsGoal:     Float            = 220f,
    val fatGoal:       Float            = 65f,
    val waterMl:       Int              = 0,
    val waterGoalMl:   Int              = 2500,
    val isLoading:     Boolean          = false
)

/** Gespeicherte Mahlzeit (Vorlage + Items) mit Summen für die Anzeige im "Hinzufügen"-Sheet. */
data class SavedMealUi(
    val template: MealTemplate,
    val items: List<MealTemplateItem>
) {
    val calories: Float get() = items.sumOf { it.calories.toDouble() }.toFloat()
    val protein: Float get() = items.sumOf { it.protein.toDouble() }.toFloat()
    val carbs: Float get() = items.sumOf { it.carbs.toDouble() }.toFloat()
    val fat: Float get() = items.sumOf { it.fat.toDouble() }.toFloat()
    val imageUrl: String? get() = items.firstNotNullOfOrNull { it.imageUrl?.takeIf { u -> u.isNotBlank() } }
}

class DiaryViewModel(app: Application) : AndroidViewModel(app) {
    private val db          = NutriDatabase.getInstance(app)
    private val repo        = DiaryRepository(db)
    private val foodRepo    = FoodItemRepository(db)
    private val recipeRepo  = RecipeRepository(db, app)
    private val profileRepo = UserProfileRepository(db)
    private val favRepo     = FavoriteFoodRepository(db)
    private val weightRepo  = WeightRepository(db)
    private val hcDao       = db.healthConnectDao()
    private val manualActivityDao = db.manualActivityDao()
    private val waterDao = db.waterDao()
    private val contextRanking = ch.nutrisnap.app.data.repository.ContextualFoodRankingRepository(
        db.foodUsageContextDao(), favRepo
    )

    private val _date = MutableStateFlow(LocalDate.now())
    private val trendWindowDays = 21

    /**
     * Kalorienziel identisch zur Startseite: adaptives TDEE wenn genug Daten,
     * sonst Profilziel + heutige Aktivität.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    /**
     * Nur die Preferences, die dieser Screen auswertet – analog zu HomeViewModel.
     * Vorher hing der combine-Block am gesamten `notifDataStore` und lief bei jedem
     * Preference-Write erneut, inklusive Trend-TDEE und Datums-Parsing.
     */
    private data class DiaryPrefs(
        val manualActivityEnabled: Boolean,
        val aggressiveSportDay: Boolean,
        val waterGoalMl: Int?
    )

    private val diaryPrefs: Flow<DiaryPrefs> = app.notifDataStore.data
        .map { p ->
            DiaryPrefs(
                manualActivityEnabled = p[KEY_MANUAL_ACTIVITY_ENABLED] ?: false,
                aggressiveSportDay = p[KEY_AGGRESSIVE_SPORT_DAY] ?: false,
                waterGoalMl = p[KEY_WATER_GOAL_ML]
            )
        }
        .distinctUntilChanged()

    val uiState: StateFlow<DiaryUiState> = _date.flatMapLatest { selected ->
        combine(
            repo.getEntriesForDate(selected),
            profileRepo.get(),
            hcDao.getCacheForDate(selected),
            weightRepo.getRecent(trendWindowDays),
            repo.getWeeklySummary(selected.minusDays(trendWindowDays.toLong())),
            hcDao.getLast30Days(),
            diaryPrefs,
            manualActivityDao.getSince(selected.minusDays(29).toString()),
            waterDao.getForDate(selected.toString())
        ) { args ->
            val entries = args[0] as List<DiaryEntry>
            val profile = args[1] as ch.nutrisnap.app.data.repository.UserProfile
            val hcCache = args[2] as HealthConnectCache?
            @Suppress("UNCHECKED_CAST")
            val trendWeights = args[3] as List<WeightEntry>
            @Suppress("UNCHECKED_CAST")
            val dailySummaries = args[4] as List<ch.nutrisnap.app.data.db.DailySummary>
            @Suppress("UNCHECKED_CAST")
            val activityDays = args[5] as List<HealthConnectCache>
            val prefs = args[6] as DiaryPrefs
            @Suppress("UNCHECKED_CAST")
            val manualActivities = args[7] as List<ManualActivityEntry>
            val waterEntry = args[8] as WaterEntry?

            val manualWeightByDate = trendWeights.associate { LocalDate.parse(it.dateStr) to it.weightKg }
            val hcWeightByDate = activityDays
                .mapNotNull { c -> c.weightKg?.let { kg -> c.date to kg.toFloat() } }
                .toMap()
            val weightByDate = AdaptiveTdeeCalculator.mergeWeightByDate(manualWeightByDate, hcWeightByDate)
            val intakeByDate = dailySummaries.associate { LocalDate.parse(it.dateStr) to it.calories }
            val trend = AdaptiveTdeeCalculator.computeTrendTdee(weightByDate, intakeByDate)

            val manualEnabled = prefs.manualActivityEnabled
            // Immer anwenden — Toggle steuert nur die permanente UI, nicht die Rechnung
            val manualByDate = manualActivities.associate {
                LocalDate.parse(it.dateStr) to it.activeCaloriesKcal.toDouble()
            }
            val manualToday = manualByDate[selected]
            val hcToday = hcCache?.activeCaloriesKcal
            val todayActiveCombined = run {
                val sum = (hcToday ?: 0.0) + (manualToday ?: 0.0)
                sum.takeIf { it > 0.0 }
            }
            val avgActiveCombined = run {
                val byDate = linkedMapOf<LocalDate, Double>()
                for (c in activityDays) {
                    c.activeCaloriesKcal?.let { byDate[c.date] = it }
                }
                for ((d, kcal) in manualByDate) {
                    byDate[d] = (byDate[d] ?: 0.0) + kcal
                }
                byDate.values.takeIf { it.isNotEmpty() }?.average()
            }
            val displayActiveKcal = todayActiveCombined ?: 0.0

            // Abzug oder Aufschlag richtet sich nach der gewählten Ziel-Art. Beim Halten
            // bleibt das Tagesziel auf dem Verbrauch – vorher wurden immer 500 kcal
            // abgezogen, auch ohne Abnehmziel, und das Ergebnis landete auf der Untergrenze.
            val weeklyLoss = profile.weeklyTargetLossKg?.takeIf { it > 0f }
            val deficitKcal = profile.fitnessGoal.dailyDeficitKcal(
                weeklyKg = weeklyLoss,
                defaultDeficit = AdaptiveTdeeCalculator.DEFAULT_DEFICIT_KCAL
            )
            val aggressiveSport = prefs.aggressiveSportDay
            val activityFactor = if (aggressiveSport) 1.0 else AdaptiveTdeeCalculator.ACTIVITY_ADJUSTMENT_FACTOR

            val adaptiveTarget = AdaptiveTdeeCalculator.computeDailyTarget(
                trend = trend,
                formulaTdee = profile.computedTdee(),
                todayActiveKcal = todayActiveCombined,
                avgActiveKcal = avgActiveCombined,
                deficitKcal = deficitKcal,
                formulaBmr = profile.computedBmr(),
                activityFactor = activityFactor
            )

            // Gleiche Logik wie HomeUiState.adjustedGoal
            val calorieGoal = if (adaptiveTarget != null) {
                adaptiveTarget.targetKcal.toFloat()
            } else {
                profile.dailyCalorieGoal.toFloat() + displayActiveKcal.toFloat()
            }

            DiaryUiState(
                selectedDate  = selected,
                entries       = entries,
                totalCalories = entries.sumOf { it.calories.toDouble() }.toFloat(),
                totalProtein  = entries.sumOf { it.protein.toDouble() }.toFloat(),
                totalCarbs    = entries.sumOf { it.carbs.toDouble() }.toFloat(),
                totalFat      = entries.sumOf { it.fat.toDouble() }.toFloat(),
                totalFiber    = entries.sumOf { it.fiber.toDouble() }.toFloat(),
                calorieGoal   = calorieGoal,
                proteinGoal   = profile.proteinGoalG,
                carbsGoal     = profile.carbsGoalG,
                fatGoal       = profile.fatGoalG,
                waterMl       = waterEntry?.amountMl ?: 0,
                waterGoalMl   = (prefs.waterGoalMl ?: DEFAULT_WATER_GOAL_ML).coerceIn(500, 6000)
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiaryUiState())

    // Food search state
    private val _searchResults  = MutableStateFlow<List<FoodItem>>(emptyList())
    private val _isSearching    = MutableStateFlow(false)
    private val _barcodeResult  = MutableStateFlow<FoodItem?>(null)
    private val _searchError    = MutableStateFlow<String?>(null)

    val searchResults:  StateFlow<List<FoodItem>> = _searchResults
    val isSearching:    StateFlow<Boolean>        = _isSearching
    val barcodeResult:  StateFlow<FoodItem?>      = _barcodeResult
    val searchError:    StateFlow<String?>        = _searchError

    // Favorites — Reihenfolge tageszeit-bewusst (Feature 7): Foods, die üblicherweise
    // um diese Uhrzeit/an diesem Wochentag geloggt werden, stehen zuerst. Inhalt bleibt
    // unverändert List<FoodItem>, nur die Sortierung wechselt — die UI braucht dafür
    // keine Anpassung.
    val favorites: StateFlow<List<FoodItem>> = favRepo.getAll()
        .map { list ->
            val ranked = runCatching { contextRanking.getRankedFavoritesForNow() }.getOrDefault(emptyList())
            if (ranked.isEmpty()) return@map list
            val rankIndex = ranked.mapIndexed { idx, r -> r.foodId to idx }.toMap()
            list.sortedBy { rankIndex[it.id.toString()] ?: Int.MAX_VALUE }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun isFavorite(food: FoodItem): Flow<Boolean> = favRepo.isFavorite(food)
    fun toggleFavorite(food: FoodItem) = viewModelScope.launch { favRepo.toggle(food) }

    fun setDate(date: LocalDate) { _date.value = date }
    fun prevDay()                { _date.value = _date.value.minusDays(1) }
    fun nextDay()                { _date.value = _date.value.plusDays(1) }

    private var searchJob: Job? = null

    fun searchFood(query: String) {
        searchJob?.cancel()
        _searchError.value = null
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        // Debounce + progressive: lokale Treffer sofort, Remote danach nachladen.
        // Favoriten und oft getrackte Lebensmittel werden nach oben sortiert.
        searchJob = viewModelScope.launch {
            delay(280)
            _isSearching.value = true
            val favKeys = favorites.value.map { it.favoriteKey() }.toSet()
            val queryTokens = FoodSearchText.tokens(query)
            val favMatches = favorites.value.filter { FoodRanker.isWeakOrBetter(it, queryTokens) }
            // searchResults statt rank: Favoriten stehen oben, müssen die Anfrage aber
            // genauso decken wie alles andere.
            fun prioritize(list: List<FoodItem>): List<FoodItem> {
                val merged = (favMatches + list).distinctBy {
                    it.barcode ?: it.favoriteKey()
                }
                return FoodRanker.searchResults(merged, query, favKeys)
            }
            val local = runCatching { foodRepo.searchLocalOnly(query) }.getOrDefault(emptyList())
            if (local.isNotEmpty() || favMatches.isNotEmpty()) {
                _searchResults.value = prioritize(local)
            }
            // Fehler der Online-Suche sichtbar machen: "keine Treffer" und "nicht
            // erreichbar" sahen vorher identisch aus.
            val remote = runCatching { foodRepo.searchAll(query) }
            _searchError.value = if (remote.isFailure)
                "Online-Suche nicht erreichbar – nur lokale Treffer."
            else null
            _searchResults.value = prioritize(remote.getOrDefault(local))
            _isSearching.value = false
        }
    }

    /**
     * Barcode nachschlagen. Ohne Verbindung wird der Code gemerkt und spaeter
     * nachgeladen – im Laden ist der Empfang oft weg, und ein verlorener Scan
     * bedeutet, dass man das Produkt zu Hause von Hand sucht.
     *
     * [onResult] meldet zusaetzlich, ob der Code wegen fehlendem Netz gemerkt wurde.
     */
    fun searchBarcode(barcode: String, onResult: (FoodItem?, queuedOffline: Boolean) -> Unit) {
        viewModelScope.launch {
            _isSearching.value = true
            val food = foodRepo.searchBarcode(barcode)
            _isSearching.value = false
            val offline = food == null &&
                !ch.nutrisnap.app.utils.NetworkMonitor(getApplication()).isCurrentlyOnline()
            if (offline) {
                ch.nutrisnap.app.data.repository.PendingBarcodeStore
                    .add(getApplication(), barcode)
            }
            onResult(food, offline)
        }
    }

    /** Gemerkte Barcodes nachladen, sobald wieder Verbindung besteht. */
    private fun resolvePendingBarcodes() {
        val app = getApplication<Application>()
        val pending = ch.nutrisnap.app.data.repository.PendingBarcodeStore.all(app)
        if (pending.isEmpty()) return
        viewModelScope.launch {
            if (!ch.nutrisnap.app.utils.NetworkMonitor(app).isCurrentlyOnline()) return@launch
            pending.forEach { code ->
                val found = runCatching { foodRepo.searchBarcode(code) }.getOrNull()
                // Nur entfernen, wenn das Produkt jetzt lokal liegt – sonst beim
                // naechsten Mal erneut versuchen.
                if (found != null) {
                    ch.nutrisnap.app.data.repository.PendingBarcodeStore.remove(app, code)
                }
            }
        }
    }

    fun setBarcodeResult(food: FoodItem) { _barcodeResult.value = food }
    fun clearBarcodeResult()             { _barcodeResult.value = null }

    /**
     * Vom Nutzer korrigierte Nährwerte (pro 100 g) eines gefundenen Produkts übernehmen.
     * Nötig, weil OFF-Datensätze zum selben Barcode veraltet oder schlicht falsch sein können.
     * Gespeichert wird als eigenes Produkt mit demselben Barcode – [FoodItemRepository.searchBarcode]
     * fragt custom_foods zuerst ab, der nächste Scan liefert also die korrigierten Werte.
     */
    fun saveCorrectedFood(corrected: FoodItem, onDone: (FoodItem) -> Unit = {}) {
        viewModelScope.launch {
            val bc = ch.nutrisnap.app.utils.BarcodeUtils.normalize(corrected.barcode).ifBlank { null }
            val fixed = corrected.copy(
                barcode = bc,
                source = FoodSource.MANUAL,
                completenessScore = 95
            )
            // Bestehende food_items-Zeile korrigieren, damit auch die Namenssuche
            // (ohne Barcode) nicht weiter die falschen Werte liefert.
            if (fixed.id != 0) runCatching { foodRepo.saveCustomFood(fixed) }
            runCatching {
                foodRepo.saveCustomFoodWithBarcode(
                    CustomFoodItem(
                        name = fixed.name,
                        brand = fixed.brand,
                        barcode = bc,
                        calories = fixed.calories ?: 0f,
                        protein = fixed.protein ?: 0f,
                        carbs = fixed.carbs ?: 0f,
                        fat = fixed.fat ?: 0f,
                        fiber = fixed.fiber ?: 0f,
                        sugar = fixed.sugar ?: 0f,
                        salt = fixed.salt ?: 0f,
                        portionSizeG = fixed.servingSize.coerceAtLeast(1f),
                        source = "manual_correction",
                        verified = true
                    )
                )
            }
            onDone(fixed)
        }
    }

    /**
     * Unbekanntes Produkt: Nährwert-Foto(s) auslesen, als CustomFood mit Barcode speichern
     * und optional sofort ins Tagebuch eintragen.
     */
    /** Kopiert alle Einträge von gestern auf das aktuell gewählte Datum. */
    fun addWater(deltaMl: Int = 250, date: LocalDate = _date.value) {
        if (deltaMl == 0) return
        viewModelScope.launch {
            val key = date.toString()
            val current = waterDao.getForDateOnce(key)?.amountMl ?: 0
            val next = (current + deltaMl).coerceAtLeast(0)
            if (next == 0) waterDao.delete(key)
            else waterDao.upsert(WaterEntry(dateStr = key, amountMl = next))
        }
    }

    fun copyYesterday(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val target = _date.value
            val source = target.minusDays(1)
            val entries = repo.getEntriesForDateOnce(source)
            var n = 0
            for (e in entries) {
                repo.duplicateEntryToDate(e, target)
                n++
            }
            onDone(n)
        }
    }

    /** Eintrag auf anderes Datum/Mahlzeit verschieben (z.B. falsch heute statt gestern Abend). */
    fun moveEntry(entry: DiaryEntry, date: java.time.LocalDate, meal: MealType, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repo.updateEntry(entry.copy(dateStr = date.toString(), mealType = meal))
            syncEntryToHealthConnect(entry.id)
            onDone()
        }
    }

    /**
     * Eintrag auf mehrere Tage kopieren (Meal-Prep).
     * @param dayCount Anzahl Tage inklusive Starttag
     * @param startDate erster Tag (meist Eintragsdatum oder heute)
     * @param meal optional andere Mahlzeit auf allen Kopien
     * @param includeStart wenn false, wird der Starttag übersprungen (nur Folgetage)
     */
    fun copyEntryToDays(
        entry: DiaryEntry,
        dayCount: Int,
        startDate: java.time.LocalDate,
        meal: MealType? = null,
        includeStart: Boolean = true,
        onDone: (Int) -> Unit = {}
    ) {
        viewModelScope.launch {
            val count = dayCount.coerceIn(1, 14)
            var n = 0
            for (i in 0 until count) {
                if (!includeStart && i == 0) continue
                val d = startDate.plusDays(i.toLong())
                // Am Starttag mit gleichem Datum+Meal nicht duplizieren
                if (d.toString() == entry.dateStr && (meal == null || meal == entry.mealType) && i == 0) {
                    continue
                }
                val base = if (meal != null) entry.copy(mealType = meal) else entry
                repo.duplicateEntryToDate(base, d)
                n++
            }
            onDone(n)
        }
    }

    /** Ganze Mahlzeit eines Tages auf N Folgetage kopieren. */
    fun copyMealToDays(
        meal: MealType,
        sourceDate: java.time.LocalDate,
        dayCount: Int,
        includeStart: Boolean = false,
        onDone: (Int) -> Unit = {}
    ) {
        viewModelScope.launch {
            val entries = repo.getEntriesForDateOnce(sourceDate).filter { it.mealType == meal }
            val count = dayCount.coerceIn(1, 14)
            var n = 0
            for (i in 0 until count) {
                if (!includeStart && i == 0) continue
                val d = sourceDate.plusDays(i.toLong())
                if (d == sourceDate) continue
                for (e in entries) {
                    repo.duplicateEntryToDate(e, d)
                    n++
                }
            }
            onDone(n)
        }
    }

    /** Stabiler Speicher-Key: Barcode bevorzugt (gleiches Produkt), sonst Name. */
    private fun amountMemoryKey(food: FoodItem): String {
        val barcode = food.barcode?.trim().orEmpty()
        return if (barcode.isNotEmpty()) {
            "last_amount_bc_$barcode"
        } else {
            "last_amount_" + food.name.lowercase().trim().take(80).hashCode()
        }
    }

    fun rememberLastAmount(food: FoodItem, grams: Float) {
        if (grams <= 0f) return
        viewModelScope.launch {
            val key = floatPreferencesKey(amountMemoryKey(food))
            getApplication<Application>().notifDataStore.edit { it[key] = grams }
            // Zusätzlich unter Namen speichern (Fallback ohne Barcode beim nächsten Mal)
            val nameKey = floatPreferencesKey(
                "last_amount_" + food.name.lowercase().trim().take(80).hashCode()
            )
            getApplication<Application>().notifDataStore.edit { it[nameKey] = grams }
        }
    }

    suspend fun getLastAmount(food: FoodItem): Float? {
        val prefs = getApplication<Application>().notifDataStore.data.first()
        // 1) Barcode-Key
        food.barcode?.trim()?.takeIf { it.isNotEmpty() }?.let { bc ->
            prefs[floatPreferencesKey("last_amount_bc_$bc")]?.let { if (it > 0f) return it }
        }
        // 2) Name-Key (Legacy + Produkte ohne Barcode)
        return prefs[floatPreferencesKey(
            "last_amount_" + food.name.lowercase().trim().take(80).hashCode()
        )]?.takeIf { it > 0f }
    }

    private fun unitWeightKeys(food: FoodItem): List<String> {
        val nameKey = "unit_grams_" + food.name.lowercase().trim().take(80).hashCode()
        val barcode = food.barcode?.trim().orEmpty()
        return if (barcode.isNotEmpty()) listOf("unit_grams_bc_$barcode", nameKey) else listOf(nameKey)
    }

    /** Speichert das vom Nutzer angepasste Gewicht einer Stück-/Portions-Einheit (g) pro Lebensmittel. */
    fun saveUnitWeight(food: FoodItem, gramsPerUnit: Float) {
        if (gramsPerUnit <= 0f) return
        viewModelScope.launch {
            getApplication<Application>().notifDataStore.edit { prefs ->
                unitWeightKeys(food).forEach { prefs[floatPreferencesKey(it)] = gramsPerUnit }
            }
        }
    }

    suspend fun getUnitWeight(food: FoodItem): Float? {
        val prefs = getApplication<Application>().notifDataStore.data.first()
        return unitWeightKeys(food).firstNotNullOfOrNull { k ->
            prefs[floatPreferencesKey(k)]?.takeIf { it > 0f }
        }
    }

    fun addEntryWithMemory(food: FoodItem, grams: Float, meal: MealType) {
        addEntry(food, grams, meal)
        rememberLastAmount(food, grams)
    }

    fun addEntry(food: FoodItem, grams: Float, meal: MealType, date: java.time.LocalDate? = null) {
        viewModelScope.launch {
            val id = repo.addEntry(food, grams, meal, date ?: _date.value)
            contextRanking.recordFoodUsage(food.id.toString(), food.name)
            repo.getById(id)?.let { entry ->
                ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
            }
        }
    }

    /**
     * Ein-Tap-Hinzufuegen aus der Quick-Add-Leiste (Favoriten). Meal wird per
     * Tageszeit vorgeschlagen, Menge ist die Standard-Portion des Foods.
     * Liefert den gespeicherten Eintrag zurueck, damit die UI eine Undo-Snackbar
     * anzeigen kann (analog zum bestehenden Loeschen-Undo).
     */
    fun quickAddFavorite(food: FoodItem, grams: Float, meal: MealType, onAdded: (DiaryEntry) -> Unit) {
        viewModelScope.launch {
            val id = repo.addEntry(food, grams, meal, _date.value)
            contextRanking.recordFoodUsage(food.id.toString(), food.name)
            repo.getById(id)?.let { entry ->
                onAdded(entry)
                ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
            }
        }
    }

    /**
     * Legt das Lebensmittel im Inventar an (oder erhöht die Menge, wenn Barcode
     * schon vorhanden). Ohne Ablaufdatum – nur Name/Menge/Barcode.
     */
    fun addToInventory(food: FoodItem, quantity: Float = 1f, unit: String = "Stk", onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            val inv = ch.nutrisnap.app.data.repository.InventoryRepository(db)
            val barcode = food.barcode?.takeIf { it.isNotBlank() }
            val existing = barcode?.let { inv.getByBarcode(it) }
            if (existing != null) {
                inv.updateQuantity(existing.id, existing.quantity + quantity)
            } else {
                inv.upsert(
                    ch.nutrisnap.app.data.model.InventoryItem(
                        name = food.name,
                        quantity = quantity.coerceAtLeast(0.1f),
                        unit = unit,
                        barcode = barcode,
                        foodItemId = food.id.toLong(),
                        notes = food.brand.orEmpty()
                    )
                )
            }
            onDone?.invoke()
        }
    }

    /**
     * Manueller Eintrag: Name + kcal + optionale Makros, keine FoodItem-Referenz.
     * foodItemId = -999 markiert manuelle Einträge.
     */
    fun addManualEntry(
        name: String,
        kcal: Float,
        protein: Float,
        carbs: Float,
        fat: Float,
        meal: MealType,
        fiber: Float = 0f,
        amountGrams: Float = 0f
    ) {
        viewModelScope.launch {
            val id = repo.addManualEntry(
                name = name,
                kcal = kcal,
                protein = protein,
                carbs = carbs,
                fat = fat,
                mealType = meal,
                date = _date.value,
                fiber = fiber,
                amountGrams = amountGrams
            )
            repo.getById(id)?.let { entry ->
                ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
            }
        }
    }

    /** Mehrere KI-geparste Positionen auf einmal ins Tagebuch (nach Review). */
    fun addParsedMealItems(
        items: List<ch.nutrisnap.app.data.api.GroqFoodEstimatorApi.MealParseItem>,
        meal: MealType,
        onDone: (Int) -> Unit = {}
    ) {
        viewModelScope.launch {
            var n = 0
            for (item in items) {
                if (item.calories <= 0f || item.grams < 1f) continue
                val id = repo.addManualEntry(
                    name = item.name,
                    kcal = item.calories,
                    protein = item.protein,
                    carbs = item.carbs,
                    fat = item.fat,
                    mealType = meal,
                    date = _date.value,
                    fiber = item.fiber,
                    amountGrams = item.grams
                )
                repo.getById(id)?.let { entry ->
                    ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
                }
                n++
            }
            onDone(n)
        }
    }

    fun addRecipeAsMeal(
        recipe: Recipe,
        servingsFactor: Float,
        meal: MealType,
        gramsAmount: Float? = null,
        date: java.time.LocalDate? = null
    ) {
        viewModelScope.launch {
            val id = repo.addRecipeAsMeal(recipe, servingsFactor, meal, date ?: _date.value, gramsAmount)
            syncEntryToHealthConnect(id)
        }
    }

    /**
     * Multi-Komponenten-Rezept: pro Komponente ein Tagebucheintrag mit eigenem Gewicht.
     */
    fun addRecipeComponentsAsMeal(
        recipe: Recipe,
        components: List<RecipeComponent>,
        gramsByComponentId: Map<Long, Float>,
        meal: MealType,
        date: java.time.LocalDate? = null
    ) {
        viewModelScope.launch {
            repo.addRecipeComponentsAsMeal(
                recipe, components, gramsByComponentId, meal, date ?: _date.value
            ).forEach { syncEntryToHealthConnect(it) }
        }
    }

    /**
     * Mengenänderung. [newValue] ist immer in derselben Einheit wie die Anzeige:
     * Gramm bei Lebensmitteln, Portionsfaktor bei Rezepten/Manuell, bzw. der
     * aus Gramm zurückgerechnete Portionsfaktor bei gram-getrackten Rezepten
     * (siehe EditEntryDialog).
     *
     * Manuelle Einträge (amountGrams == 0): newValue = Portionsmultiplikator
     * relativ zur aktuellen „1 Portion“-Basis der gespeicherten Makros — nicht kcal.
     */
    fun updateEntryAmount(entry: DiaryEntry, newValue: Float) {
        if (newValue <= 0f) return
        viewModelScope.launch {
            when {
                // Manuell / Legacy ohne Menge: Portionsfaktor relativ zu 1.0
                entry.amountGrams <= 0f -> {
                    val factor = newValue.coerceAtLeast(0.01f)
                    repo.updateEntry(
                        entry.scaledBy(factor).copy(amountGrams = factor)
                    )
                }
                else -> {
                    val factor = newValue / entry.amountGrams
                    repo.updateEntry(
                        entry.scaledBy(factor).copy(
                            amountGrams = newValue,
                            recipeGrams = entry.recipeGrams?.let { it * factor }
                        )
                    )
                }
            }
            syncEntryToHealthConnect(entry.id)
        }
    }

    /**
     * Foto zu einem bestehenden Eintrag: im App-Speicher ablegen und am Eintrag
     * merken. Bisher blieb nur das Foto aus der KI-Schaetzung erhalten – bei allen
     * anderen Eintraegen war spaeter nicht mehr nachvollziehbar, was gegessen wurde.
     */
    fun attachEntryPhoto(entry: DiaryEntry, bitmap: android.graphics.Bitmap) {
        viewModelScope.launch {
            val path = runCatching {
                val dir = java.io.File(getApplication<Application>().filesDir, "diary_photos")
                    .apply { mkdirs() }
                val out = java.io.File(dir, "entry_${entry.id}_${System.currentTimeMillis()}.jpg")
                java.io.FileOutputStream(out).use { fos ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, fos)
                }
                out.absolutePath
            }.getOrNull() ?: return@launch
            repo.updateEntry(entry.copy(snapshotImageUrl = path))
        }
    }

    /**
     * Direkte Makro-Korrektur (globale Korrekturebene): überschreibt genau EIN
     * Feld der Endsumme, ohne die zugrunde liegenden Zutaten anzufassen. Vor dem
     * allerersten Override wird der automatisch berechnete Wert je Feld als
     * "original" gesichert, damit ein späteres "Override entfernen" (clearGlobalOverride)
     * die Werte wiederherstellen kann.
     */
    fun setGlobalMacroOverride(entry: DiaryEntry, field: MacroField, newValue: Float) {
        viewModelScope.launch {
            val withSnapshot = entry.copy(
                isGloballyOverridden = true,
                originalCalories = entry.originalCalories ?: entry.calories,
                originalProtein  = entry.originalProtein  ?: entry.protein,
                originalCarbs    = entry.originalCarbs    ?: entry.carbs,
                originalFat      = entry.originalFat      ?: entry.fat,
                originalFiber    = entry.originalFiber    ?: entry.fiber
            )
            val updated = when (field) {
                MacroField.CALORIES -> withSnapshot.copy(calories = newValue)
                MacroField.PROTEIN  -> withSnapshot.copy(protein = newValue)
                MacroField.CARBS    -> withSnapshot.copy(carbs = newValue)
                MacroField.FAT      -> withSnapshot.copy(fat = newValue)
                MacroField.FIBER    -> withSnapshot.copy(fiber = newValue)
            }
            repo.updateEntry(updated)
            syncEntryToHealthConnect(entry.id)
        }
    }

    /** Entfernt den globalen Override und stellt die automatisch berechneten
     *  (Original-)Werte wieder her. */
    fun clearGlobalOverride(entry: DiaryEntry) {
        if (!entry.isGloballyOverridden) return
        viewModelScope.launch {
            repo.updateEntry(entry.copy(
                isGloballyOverridden = false,
                calories = entry.originalCalories ?: entry.calories,
                protein  = entry.originalProtein  ?: entry.protein,
                carbs    = entry.originalCarbs    ?: entry.carbs,
                fat      = entry.originalFat      ?: entry.fat,
                fiber    = entry.originalFiber    ?: entry.fiber,
                originalCalories = null,
                originalProtein  = null,
                originalCarbs    = null,
                originalFat      = null,
                originalFiber    = null
            ))
            syncEntryToHealthConnect(entry.id)
        }
    }

    /**
     * Spiegelt den aktuellen Stand eines Eintrags nach Health Connect. Dank stabiler
     * clientRecordId ersetzt HC den vorhandenen Datensatz statt einen zweiten anzulegen –
     * vorher blieben geaenderte Mengen dort als Altbestand liegen.
     */
    private fun syncEntryToHealthConnect(entryId: Long) {
        viewModelScope.launch {
            repo.getById(entryId)?.let { saved ->
                ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), saved)
            }
        }
    }

    fun deleteEntry(entry: DiaryEntry) = viewModelScope.launch {
        repo.deleteEntry(entry)
        ch.nutrisnap.app.health.HealthConnectNutritionSync.deleteEntry(getApplication(), entry)
    }

    fun restoreEntry(entry: DiaryEntry) = viewModelScope.launch {
        repo.restoreEntry(entry)
        syncEntryToHealthConnect(entry.id)
    }

    /** Reihenfolge innerhalb einer Mahlzeit nach Drag-Reorder persistieren. */
    fun reorderEntries(orderedIds: List<Long>) = viewModelScope.launch { repo.updateSortOrder(orderedIds) }

    // Eintrag-Detail (Mikronaehrstoffe), analog Yazio: Antippen eines Tagebuch-
    // Eintrags laedt das zugehoerige FoodItem fuer die volle Naehrwerttabelle.
    // Bei Rezepten wird zusaetzlich das Recipe fuer die Zutatenliste geladen.
    private val _entryDetailFood = MutableStateFlow<FoodItem?>(null)
    val entryDetailFood: StateFlow<FoodItem?> = _entryDetailFood

    private val _entryDetailRecipe = MutableStateFlow<ch.nutrisnap.app.data.model.Recipe?>(null)
    val entryDetailRecipe: StateFlow<ch.nutrisnap.app.data.model.Recipe?> = _entryDetailRecipe

    fun loadEntryDetail(entry: DiaryEntry) {
        _entryDetailFood.value = null
        _entryDetailRecipe.value = null
        viewModelScope.launch {
            when {
                entry.isFoodEntry ->
                    _entryDetailFood.value = foodRepo.getById(entry.foodItemId)
                entry.isRecipeEntry -> {
                    val recipeId = (-entry.foodItemId).toLong()
                    _entryDetailRecipe.value = recipeRepo.getById(recipeId)
                }
            }
        }
    }
    /** Verknüpftes FoodItem eines Lebensmittel-Eintrags (für Stück-/Portions-Einheit beim Bearbeiten). */
    suspend fun getFoodForEntry(entry: DiaryEntry): FoodItem? =
        if (entry.isFoodEntry) foodRepo.getById(entry.foodItemId) else null

    fun clearEntryDetail() {
        _entryDetailFood.value = null
        _entryDetailRecipe.value = null
    }

    fun saveCustomFood(item: FoodItem) = viewModelScope.launch { foodRepo.saveCustomFood(item) }

    // ── Wochen-Autopilot (Mo–Fr Vorlagen) ─────────────────────────────────────
    private val templateRepo = ch.nutrisnap.app.data.repository.MealTemplateRepository(db.mealTemplateDao())

    val autopilotTemplates: StateFlow<List<MealTemplate>> = combine(
        templateRepo.getAll(),
        getApplication<Application>().notifDataStore.data
            .map { prefs ->
                prefs[ch.nutrisnap.app.ui.screens.mealtemplate.KEY_AUTOPILOT_TEMPLATE_IDS]
                    .orEmpty()
                    .mapNotNull { it.toIntOrNull() }
                    .toSet()
            }
            .distinctUntilChanged()
    ) { templates, ids ->
        templates.filter { it.id in ids }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Alle Items einer Autopilot-Vorlage als manuelle Tagebuch-Einträge anlegen. */
    fun applyAutopilotTemplate(template: MealTemplate, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val items = templateRepo.getItems(template.id)
            if (items.isEmpty()) {
                onDone(0)
                return@launch
            }
            for (item in items) {
                val id = repo.addManualEntry(
                    name = item.foodName,
                    kcal = item.calories,
                    protein = item.protein,
                    carbs = item.carbs,
                    fat = item.fat,
                    mealType = template.mealType,
                    date = _date.value,
                    fiber = item.fiber,
                    snapshotImageUrl = item.imageUrl
                )
                repo.getById(id)?.let { entry ->
                    ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
                }
            }
            onDone(items.size)
        }
    }

    /**
     * Speichert alle Einträge einer Mahlzeit am aktuellen Tag als MealTemplate.
     * @return Template-ID oder null bei leerer Mahlzeit / Fehler
     */
    fun saveMealAsTemplate(
        mealType: MealType,
        name: String,
        onDone: (Long?) -> Unit = {}
    ) {
        viewModelScope.launch {
            val entries = repo.getEntriesForDateOnce(_date.value)
                .filter { it.mealType == mealType }
            if (entries.isEmpty()) {
                onDone(null)
                return@launch
            }
            val items = entries.map { e ->
                ch.nutrisnap.app.data.model.MealTemplateItem(
                    templateId = 0,
                    foodName = e.foodName,
                    calories = e.calories,
                    protein = e.protein,
                    carbs = e.carbs,
                    fat = e.fat,
                    quantityGrams = e.amountGrams,
                    fiber = e.fiber,
                    imageUrl = e.snapshotImageUrl
                )
            }
            val fallbackName = when (mealType) {
                MealType.BREAKFAST -> "Frühstück Vorlage"
                MealType.LUNCH -> "Mittag Vorlage"
                MealType.DINNER -> "Abend Vorlage"
                MealType.SNACK -> "Snack Vorlage"
            }
            val id = runCatching {
                templateRepo.saveTemplate(name.trim().ifBlank { fallbackName }, mealType, items)
            }.getOrNull()
            onDone(id)
        }
    }

    // ── Gespeicherte Mahlzeiten (Vorlagen) für Schnell-Logging ───────────────
    private fun savedMealsFlow(): Flow<List<SavedMealUi>> = combine(
        templateRepo.getAll(),
        templateRepo.getAllItems()
    ) { templates, items ->
        val byTemplate = items.groupBy { it.templateId }
        templates
            .map { SavedMealUi(it, byTemplate[it.id].orEmpty()) }
            .filter { it.items.isNotEmpty() }
    }

    /** Alle Vorlagen mit Einträgen (leere "+"-Vorlagen werden ausgeblendet), neueste zuerst. */
    val savedMeals: StateFlow<List<SavedMealUi>> = savedMealsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Einzelnen Tagebuch-Eintrag (z. B. ein gescanntes Gericht) als Ein-Item-Vorlage speichern.
     * Gleicher Name + gleiche Kalorien (±1 kcal) wird nicht doppelt angelegt.
     * @param onDone true, wenn die Vorlage jetzt existiert (neu oder bereits vorhanden)
     */
    fun saveEntryAsTemplate(entry: DiaryEntry, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val name = entry.foodName.trim().ifBlank { "Mahlzeit" }
            val ok = runCatching {
                val exists = savedMealsFlow().first().any { m ->
                    m.template.name.equals(name, ignoreCase = true) &&
                        m.items.size == 1 &&
                        kotlin.math.abs(m.calories - entry.calories) < 1f
                }
                if (!exists) {
                    templateRepo.saveTemplate(
                        name, entry.mealType,
                        listOf(
                            ch.nutrisnap.app.data.model.MealTemplateItem(
                                templateId = 0,
                                foodName = entry.foodName,
                                calories = entry.calories,
                                protein = entry.protein,
                                carbs = entry.carbs,
                                fat = entry.fat,
                                quantityGrams = entry.amountGrams,
                                fiber = entry.fiber,
                                imageUrl = entry.snapshotImageUrl
                            )
                        )
                    )
                }
                true
            }.getOrDefault(false)
            onDone(ok)
        }
    }

    /** Vorlage mit einem Tipp in [meal] am aktuell gewählten Tag loggen. */
    fun addSavedMeal(saved: SavedMealUi, meal: MealType, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            for (item in saved.items) {
                val id = repo.addManualEntry(
                    name = item.foodName,
                    kcal = item.calories,
                    protein = item.protein,
                    carbs = item.carbs,
                    fat = item.fat,
                    mealType = meal,
                    date = _date.value,
                    fiber = item.fiber,
                    snapshotImageUrl = item.imageUrl
                )
                repo.getById(id)?.let { entry ->
                    ch.nutrisnap.app.health.HealthConnectNutritionSync.pushEntry(getApplication(), entry)
                }
            }
            onDone(saved.items.size)
        }
    }

    fun deleteSavedMeal(saved: SavedMealUi) {
        viewModelScope.launch { runCatching { templateRepo.delete(saved.template) } }
    }

    // ── Automatisch erkannte Mahlzeit-Muster (1-Tap-Relog) ───────────────────
    private val patternDetector = ch.nutrisnap.app.domain.MealPatternDetector(
        diaryRepository = repo,
        mealPatternRepository = ch.nutrisnap.app.data.repository.MealPatternRepository(
            db.detectedMealPatternDao()
        )
    )

    private val _mealPatterns = MutableStateFlow<List<ch.nutrisnap.app.domain.DetectedMealPattern>>(emptyList())
    val mealPatterns: StateFlow<List<ch.nutrisnap.app.domain.DetectedMealPattern>> = _mealPatterns

    /** Aus dem bisherigen Essverhalten abgeleitete Aufteilung des Tagesziels auf die
     *  Mahlzeiten; null, solange zu wenige vollständige Tage vorliegen. */
    private val _learnedMealSplit = MutableStateFlow<Map<MealType, Float>?>(null)
    val learnedMealSplit: StateFlow<Map<MealType, Float>?> = _learnedMealSplit

    init {
        // Ältere Einträge ohne Foto: Rezept-/Produktbild nachziehen (günstiges UPDATE, idempotent)
        viewModelScope.launch { runCatching { repo.backfillEntryImages() } }
        // Strichcode-Produkte, für die lokal noch kein Bild existiert: einmal pro
        // Prozessstart ein kleines Kontingent online nachladen und dauerhaft speichern.
        // Danach greift der lokale Backfill oben und die Einträge zeigen das Bild.
        if (productImageFetchStarted.compareAndSet(false, true)) {
            viewModelScope.launch {
                runCatching {
                    if (foodRepo.fetchMissingProductImages() > 0) repo.backfillEntryImages()
                }
            }
        }
        resolvePendingBarcodes()
        viewModelScope.launch {
            runCatching {
                patternDetector.detectAndSavePatterns()
                _mealPatterns.value = patternDetector.getSuggestionsForNow()
            }
        }
        viewModelScope.launch {
            runCatching {
                _learnedMealSplit.value = repo.learnedMealSplit(
                    from = LocalDate.now().minusDays(LEARNED_SPLIT_DAYS),
                    minDayKcal = AdaptiveTdeeCalculator.MIN_COMPLETE_DAY_KCAL,
                    minCompleteDays = LEARNED_SPLIT_MIN_DAYS
                )
            }
        }
    }

    private companion object {
        /** Verhindert, dass jeder neue DiaryViewModel-Aufbau erneut Bilder online sucht. */
        private val productImageFetchStarted = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Vier Wochen: lang genug für ein stabiles Muster, kurz genug um Umstellungen
         *  der Essgewohnheiten nachzuvollziehen. */
        private const val LEARNED_SPLIT_DAYS = 27L
        /** Darunter ist die Verteilung Zufall und die eingestellte Aufteilung besser. */
        private const val LEARNED_SPLIT_MIN_DAYS = 7
    }

    /** 1-Tap: erkanntes Muster als heutige Mahlzeit loggen (pro FoodItem eine Standardportion). */
    fun applyMealPattern(pattern: ch.nutrisnap.app.domain.DetectedMealPattern, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            var n = 0
            for (foodId in pattern.foodItemIds) {
                val food = foodRepo.getById(foodId) ?: continue
                val grams = food.servingSize.takeIf { it > 0f } ?: 100f
                repo.addEntry(food, grams, pattern.mealType, _date.value)
                n++
            }
            onDone(n)
        }
    }
}
