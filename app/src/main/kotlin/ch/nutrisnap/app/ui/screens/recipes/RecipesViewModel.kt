package ch.nutrisnap.app.ui.screens.recipes

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.RecipeCategory
import ch.nutrisnap.app.data.model.RecipeComponent
import ch.nutrisnap.app.data.model.RecipeScrapeResult
import ch.nutrisnap.app.data.repository.RecipeBudgetScaleResult
import ch.nutrisnap.app.data.repository.RecipeBudgetScaler
import ch.nutrisnap.app.data.repository.RecipeRepository
import ch.nutrisnap.app.domain.RecipeAiParser
import ch.nutrisnap.app.domain.IngredientSections
import ch.nutrisnap.app.domain.RecipeNutritionAnalyzer
import ch.nutrisnap.app.domain.GroqVisionService
import ch.nutrisnap.app.domain.RecipeGermanMetricConverter
import ch.nutrisnap.app.domain.RecipeListFilter
import ch.nutrisnap.app.domain.IngredientMatchSync
import ch.nutrisnap.app.domain.RecipeVerifiedNutrition
import ch.nutrisnap.app.domain.RecipeImageTextExtractor
import ch.nutrisnap.app.domain.RecipeFromImageResult
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_AUTO_GERMAN_METRIC
import kotlinx.coroutines.flow.first
import android.graphics.Bitmap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class RecipesViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val repo = RecipeRepository(db, app)
    private val matchDao = db.ingredientMatchDao()
    private val budgetScaler = RecipeBudgetScaler(app, db)
    private val inventoryRepo = ch.nutrisnap.app.data.repository.InventoryRepository(db)

    /** Normalisierte Inventar-Namen für „Was koche ich?“ / Empfohlen-Sortierung. */
    val inventoryNames: StateFlow<Set<String>> = inventoryRepo.getAll()
        .map { list -> list.map { it.name.trim().lowercase() }.filter { it.length >= 3 }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    init {
        // Feature 2: globales Zutaten-Wörterbuch für RecipeNutritionAnalyzer aktivieren
        // (idempotent, auch von FoodScanViewModel aus aufgerufen).
        ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.initGlobalDictionary(
            ch.nutrisnap.app.data.repository.GlobalIngredientDictionary(NutriDatabase.getInstance(app).globalIngredientMatchDao())
        )
        // Einmalig Duplikate bereinigen (Sync-Pull legte früher Rezepte ohne Fingerprint
        // mehrfach an — z.B. 10× derselbe Pfannkuchen).
        viewModelScope.launch {
            runCatching {
                val n = repo.deduplicateRecipes()
                if (n > 0) android.util.Log.i("Recipes", "Rezept-Dedup: $n Duplikate entfernt")
            }
            runCatching {
                val n = repo.repairNullTitleArtifacts()
                if (n > 0) android.util.Log.i("Recipes", "Null-Titel bereinigt: $n Rezepte")
            }
            runCatching {
                var n = 0
                for (r in repo.getAllOnce()) {
                    val guessed = ch.nutrisnap.app.data.model.RecipeCategory.guess(
                        r.title, r.ingredients, r.description
                    )
                    // Leer ODER fälschlich Dessert bei herzhaftem/Frühstücks-Gericht neu setzen
                    val needs =
                        r.mealCategory.isBlank() ||
                        (r.category() == ch.nutrisnap.app.data.model.RecipeCategory.DESSERT &&
                            (guessed == ch.nutrisnap.app.data.model.RecipeCategory.MAIN ||
                                guessed == ch.nutrisnap.app.data.model.RecipeCategory.BREAKFAST))
                    if (needs && guessed.name != r.mealCategory) {
                        repo.updateRecipe(r.copy(mealCategory = guessed.name))
                        n++
                    }
                }
                if (n > 0) android.util.Log.i("Recipes", "Kategorien korrigiert: $n Rezepte")
            }
        }
    }

    private val _budgetScaleState = MutableStateFlow(BudgetScaleState())
    val budgetScaleState: StateFlow<BudgetScaleState> = _budgetScaleState.asStateFlow()

    /** Optionales kcal-Ziel aus „Was koche ich?“ — wird beim Öffnen eines Rezepts einmalig angewendet. */
    private val _pendingTargetKcal = MutableStateFlow<Float?>(null)
    val pendingTargetKcal: StateFlow<Float?> = _pendingTargetKcal.asStateFlow()

    private val _isTranslating = MutableStateFlow(false)

    /** Feature 1: Rezeptportion auf das heutige Kalorien-Restbudget skalieren. */
    fun scaleToRemainingBudget(recipe: Recipe) {
        viewModelScope.launch {
            _budgetScaleState.value = BudgetScaleState(isLoading = true)
            runCatching { budgetScaler.scaleToRemainingBudget(recipe) }
                .onSuccess { r ->
                    _budgetScaleState.value = if (r != null) BudgetScaleState(result = r)
                        else BudgetScaleState(error = "Für dieses Rezept sind keine Kalorienangaben hinterlegt — erst \"Analysieren\" ausführen.")
                }
                .onFailure { e -> _budgetScaleState.value = BudgetScaleState(error = e.message ?: "Unbekannter Fehler") }
        }
    }

    fun clearBudgetScale() { _budgetScaleState.value = BudgetScaleState() }

    fun clearPendingTargetKcal() { _pendingTargetKcal.value = null }

    /** Portion auf festes kcal-Ziel skalieren (z.B. aus „Was koche ich?“). */
    fun scaleToTargetKcal(recipe: Recipe, targetKcal: Float) {
        viewModelScope.launch {
            _budgetScaleState.value = BudgetScaleState(isLoading = true)
            runCatching { budgetScaler.scaleToTargetKcal(recipe, targetKcal, allowUpscale = true) }
                .onSuccess { r ->
                    _budgetScaleState.value = if (r != null) BudgetScaleState(result = r)
                    else BudgetScaleState(error = "Keine Kalorienangabe — zuerst Nährwerte berechnen.")
                }
                .onFailure { e -> _budgetScaleState.value = BudgetScaleState(error = e.message ?: "Fehler") }
        }
    }

    /** Übersetzt Zutaten + Zubereitung ins Deutsche und rechnet auf metrische Einheiten um. */
    fun translateToGermanMetric(recipe: Recipe) {
        if (_isTranslating.value) return
        viewModelScope.launch {
            _isTranslating.value = true
            runCatching {
                val converted = RecipeGermanMetricConverter.convertWithAi(recipe).getOrThrow()
                val updated = recipe.copy(
                    title = converted.title.ifBlank { recipe.title },
                    description = converted.description.ifBlank { recipe.description },
                    ingredients = converted.ingredients.ifBlank { recipe.ingredients },
                    instructions = converted.instructions.ifBlank { recipe.instructions }
                )
                repo.updateRecipe(updated)
            }
            _isTranslating.value = false
        }
    }

    private val _query          = MutableStateFlow("")
    private val _platformFilter = MutableStateFlow<String?>(null)
    private val _categoryFilter = MutableStateFlow<RecipeCategory?>(null)
    private val _ingredientNeedles = MutableStateFlow<List<String>>(emptyList())
    private val _sort           = MutableStateFlow(RecipeSort.NEWEST)
    private val _cookedFilter   = MutableStateFlow(CookedFilter.ALL)
    private val _importState    = MutableStateFlow(ImportState())
    private val _nutritionState = MutableStateFlow(NutritionState())
    private val _batchState     = MutableStateFlow(BatchImportState())
    val batchState: StateFlow<BatchImportState> = _batchState.asStateFlow()

    // Session-Cache für unbestätigte Verify-Edits (überleben Sheet-Schließen in derselben Session).
    // Persistente Quelle der Wahrheit: IngredientMatch (manualAmountG/manualFiberG/isDeleted/componentGroup).
    private val _sessionOverrides = MutableStateFlow<Map<Long, Map<String, IngredientOverride>>>(emptyMap())
    fun getOverridesFor(recipeId: Long): Map<String, IngredientOverride> =
        _sessionOverrides.value[recipeId] ?: emptyMap()
    fun setOverridesFor(recipeId: Long, overrides: Map<String, IngredientOverride>) {
        _sessionOverrides.update { it + (recipeId to overrides) }
    }
    /** Session + persistente Matches → Overrides-Map für Verify/Recalculate. */
    suspend fun resolveOverrides(recipeId: Long): Map<String, IngredientOverride> {
        val fromDb = matchesToOverrides(matchDao.getMatchesForRecipeOnce(recipeId))
        val session = _sessionOverrides.value[recipeId]
        if (session.isNullOrEmpty()) return fromDb
        // Session gewinnt bei Mengen/Food – componentGroup aus DB nachziehen falls Session null hat
        return (fromDb.keys + session.keys).associateWith { line ->
            val s = session[line]
            val d = fromDb[line]
            when {
                s == null -> d!!
                d == null -> s
                s.componentGroup.isNullOrBlank() && !d.componentGroup.isNullOrBlank() ->
                    s.copy(componentGroup = d.componentGroup)
                else -> s
            }
        }
    }

    private data class FilterMeta(
        val query: String,
        val platformFilter: String?,
        val categoryFilter: RecipeCategory?,
        val needles: List<String>,
        val sort: RecipeSort,
        val cookedFilter: CookedFilter
    )

    private val filterMetaFlow = combine(
        _query, _platformFilter, _categoryFilter, _ingredientNeedles, _sort, _cookedFilter
    ) { arr ->
        FilterMeta(
            query = arr[0] as String,
            platformFilter = arr[1] as String?,
            categoryFilter = arr[2] as RecipeCategory?,
            needles = arr[3] as List<String>,
            sort = arr[4] as RecipeSort,
            cookedFilter = arr[5] as CookedFilter
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val recipeListFlow: Flow<List<Recipe>> = combine(
        _query.flatMapLatest { q ->
            if (q.isBlank()) repo.getAll() else repo.search(q)
        },
        filterMetaFlow,
        inventoryNames
    ) { recipes, meta, invNames ->
        RecipeListFilter.filterAndSort(
            recipes = recipes,
            platformFilter = meta.platformFilter,
            categoryFilter = meta.categoryFilter,
            needles = meta.needles,
            sort = meta.sort,
            cookedFilter = meta.cookedFilter,
            inventoryNames = invNames
        )
    }

    private val importNutFlow = combine(_importState, _nutritionState, _isTranslating) { imp, nut, tr ->
        Triple(imp, nut, tr)
    }

    val uiState: StateFlow<RecipesUiState> = combine(
        recipeListFlow,
        filterMetaFlow,
        importNutFlow
    ) { recipes, meta, triple ->
        val (imp, nut, translating) = triple
        RecipesUiState(
            recipes           = recipes,
            query             = meta.query,
            platformFilter    = meta.platformFilter,
            categoryFilter    = meta.categoryFilter,
            ingredientNeedles = meta.needles,
            sort              = meta.sort,
            cookedFilter      = meta.cookedFilter,
            isImporting       = imp.isImporting,
            importPhase       = imp.importPhase,
            importError       = imp.importError,
            lastImport        = imp.lastImport,
            instagramBlocked  = imp.instagramBlocked,
            needsScreenshot   = imp.needsScreenshot,
            blockedUrl        = imp.blockedUrl,
            canImproveImport  = imp.canImproveImport,
            nutritionState    = nut,
            isTranslating     = translating
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecipesUiState())

    /** Ungefilterte Rezepte für „Was koche ich?“-Vorschläge. */
    val allRecipes: StateFlow<List<Recipe>> = repo.getAll()
        .map { list -> list.filter { !it.isArchived } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())


    fun setQuery(q: String) { _query.value = q }
    fun setPlatformFilter(p: String?) { _platformFilter.value = p }
    fun setCookedFilter(f: CookedFilter) { _cookedFilter.value = f }
    fun setCategoryFilter(c: RecipeCategory?) { _categoryFilter.value = c }
    fun clearCookFilters() {
        _ingredientNeedles.value = emptyList()
        // Kategorie bleibt, User kann separat zurücksetzen
    }

    /**
     * „Was koche ich?“: Zutaten (Komma/Zeilen) müssen im Rezept vorkommen.
     * Optional Kategorie-Filter und Ziel-kcal pro Portion.
     * Query-Feld wird geleert, damit die volle Liste als Basis dient und nur die Needles filtern.
     * [targetKcal] wird beim nächsten Öffnen eines Rezepts einmalig skaliert.
     */
    fun searchByIngredients(raw: String, category: RecipeCategory? = null, targetKcal: Float? = null) {
        val needles = raw.split(Regex("[,;\n]"))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
        _query.value = ""
        _ingredientNeedles.value = needles
        if (category != null) _categoryFilter.value = category
        _pendingTargetKcal.value = targetKcal?.takeIf { it > 0f }
    }

    fun setRecipeCategory(recipe: Recipe, category: RecipeCategory) {
        viewModelScope.launch {
            repo.updateRecipe(recipe.copy(mealCategory = category.name))
        }
    }
    fun setSort(s: RecipeSort) { _sort.value = s }
    fun clearError()        { _importState.update { it.copy(importError = null) } }
    fun clearLastImport()   { _importState.update { it.copy(lastImport = null, canImproveImport = false) } }
    fun clearInstagramBlocked() { _importState.update { it.copy(instagramBlocked = false, blockedUrl = "") } }
    fun clearNutrition()    { _nutritionState.value = NutritionState() }

    fun importFromUrl(url: String) {
        viewModelScope.launch {
            _importState.update {
                it.copy(
                    isImporting = true,
                    importPhase = "Starte…",
                    importError = null,
                    instagramBlocked = false,
                    needsScreenshot = false,
                    canImproveImport = false
                )
            }
            // Bestehendes Rezept unter dieser URL nicht neu scrapen/übersetzen/überschreiben
            val existing = repo.findBySourceUrl(url)
            if (existing != null) {
                _importState.update {
                    it.copy(isImporting = false, importPhase = null, lastImport = existing)
                }
                return@launch
            }
            // Schneller Default-Pfad (kein Score-Retry)
            val result: RecipeScrapeResult = repo.importFromUrl(url, highQuality = false) { phase ->
                _importState.update { s -> s.copy(importPhase = phase) }
            }
            if (result.success && result.recipe != null) {
                val r = result.recipe
                val platform = (r.platform ?: "").lowercase()
                val forceGerman = platform in setOf("instagram", "tiktok", "bild")
                // Ist der Text schon deutsch + metrisch, läuft nur die schnelle Offline-Bereinigung.
                // Braucht es die KI-Übersetzung (englisch/imperial), zeigen wir das Rezept sofort
                // und ziehen die Übersetzung im Hintergrund nach (Rezept ist bereits gespeichert).
                val aiNeeded = (forceGerman || shouldAutoGermanMetric()) &&
                    ch.nutrisnap.app.domain.RecipeGermanMetricConverter.needsAiConversion(r)
                val updated = if (aiNeeded) r else repo.applyGermanMetricIfNeeded(
                    r, enabled = shouldAutoGermanMetric(), force = forceGerman
                )
                if (aiNeeded) {
                    viewModelScope.launch {
                        val converted = repo.applyGermanMetricIfNeeded(
                            r, enabled = shouldAutoGermanMetric(), force = forceGerman
                        )
                        if (converted != r) {
                            _importState.update { st ->
                                if (st.lastImport?.id == r.id) st.copy(lastImport = converted) else st
                            }
                        }
                    }
                }
                val weak = isWeakRecipeContent(updated.ingredients, updated.instructions)
                val social = platform in setOf("instagram", "tiktok") || isSocialRecipeUrl(url)
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        lastImport = updated,
                        // Caption/Scrape zu dünn → Screenshot nachladen anbieten
                        needsScreenshot = weak && social,
                        blockedUrl = if (weak && social) url else it.blockedUrl,
                        // Social-Import war schnell → jederzeit gründlicher nachziehbar
                        canImproveImport = social
                    )
                }
                return@launch
            }
            _importState.update { state ->
                when {
                    result.instagramBlocked ->
                        state.copy(
                            isImporting = false,
                            importPhase = null,
                            instagramBlocked = true,
                            needsScreenshot = true,
                            blockedUrl = url
                        )
                    else ->
                        state.copy(
                            isImporting = false,
                            importPhase = null,
                            importError = result.error ?: "Fehler beim Importieren"
                        )
                }
            }
        }
    }

    /**
     * Gründlicher Re-Import (Score-Retry + 3,5 s Pause).
     * Überschreibt das bestehende Rezept unter derselben URL.
     * Wird vom „Gründlicher importieren“-Button nach dem schnellen Import ausgelöst.
     */
    fun reimportHighQuality(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _importState.update {
                it.copy(
                    isImporting = true,
                    importPhase = "Gründlicher Import…",
                    importError = null,
                    canImproveImport = false,
                    needsScreenshot = false
                )
            }
            val result = repo.importFromUrl(
                url,
                highQuality = true,
                allowOverwrite = true
            ) { phase ->
                _importState.update { s -> s.copy(importPhase = phase) }
            }
            if (result.success && result.recipe != null) {
                val r = result.recipe
                val platform = (r.platform ?: "").lowercase()
                val forceGerman = platform in setOf("instagram", "tiktok", "bild")
                val updated = repo.applyGermanMetricIfNeeded(
                    r, enabled = shouldAutoGermanMetric(), force = forceGerman
                )
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        lastImport = updated,
                        canImproveImport = false
                    )
                }
            } else {
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        importError = result.error ?: "Gründlicher Import fehlgeschlagen",
                        // Button wieder anbieten, falls man es nochmal versuchen will
                        canImproveImport = true
                    )
                }
            }
        }
    }

    /** Zu wenige Zutatenzeilen / zu kurzer Text → Social-Caption oft unbrauchbar. */
    internal fun isWeakRecipeContent(ingredients: String, instructions: String): Boolean {
        val ingLines = ingredients.lines().map { it.trim() }.filter { it.isNotBlank() }
        val qtyHits = ingLines.count { line ->
            Regex(
                """(?i)\d+[.,]?\d*\s*(?:g|kg|ml|l|el|tl|cup|tbsp|tsp|oz)\b"""
            ).containsMatchIn(line)
        }
        if (ingLines.size < 3 || qtyHits < 2) return true
        if (ingredients.length < 50) return true
        if (instructions.length < 30 && ingLines.size < 5) return true
        return false
    }

    private fun isSocialRecipeUrl(url: String): Boolean {
        val u = url.lowercase()
        return "instagram.com" in u || "instagr.am" in u ||
            "tiktok.com" in u || "vm.tiktok.com" in u
    }

    fun clearNeedsScreenshot() {
        _importState.update { it.copy(needsScreenshot = false) }
    }

    /**
     * Importiert ein oder mehrere Rezepte aus einem Foto/Screenshot (Rezeptkarte, Kochbuchseite,
     * Collage, Blog-Screenshot). OCR + optional Vision mit Qualitäts-Merge der Zutaten;
     * bei starkem OCR-Text Vision übersprungen. Speichert mit platform = "bild".
     * [ImportState.lastImport] zeigt das erste gespeicherte Rezept (Navigation/Feedback).
     */
    fun importFromImage(bitmap: Bitmap) = importFromImages(listOf(bitmap))

    /**
     * Ein oder mehrere Screenshots (z.B. TikTok-Caption über 2 Bilder) → ein/mehrere Rezepte.
     * Mehrere Bilder werden gemeinsam an Vision + OCR übergeben und zusammengeführt.
     */
    fun importFromImages(bitmaps: List<Bitmap>) {
        viewModelScope.launch {
            val images = bitmaps.filter { !it.isRecycled && it.width > 0 && it.height > 0 }
            if (images.isEmpty()) {
                _importState.update {
                    it.copy(isImporting = false, importPhase = null, importError = "Kein gültiges Bild")
                }
                return@launch
            }
            _importState.update {
                it.copy(
                    isImporting = true,
                    importPhase = if (images.size > 1)
                        "${images.size} Screenshots analysieren…"
                    else
                        "Rezept(e) aus Bild lesen…",
                    importError = null,
                    instagramBlocked = false,
                    needsScreenshot = false
                )
            }
            try {
                _importState.update { it.copy(importPhase = "Text & Bild analysieren…") }
                val extractedList = RecipeImageTextExtractor.extractWithVisionFallback(images) { ocrHint ->
                    val vision = GroqVisionService()
                    val base64List = images.map { vision.bitmapToBase64JpegForText(it, quality = 85) }
                    vision.extractRecipesFromImages(base64List, ocrHint = ocrHint).getOrElse { e ->
                        throw e
                    }
                }
                if (extractedList.isEmpty()) {
                    _importState.update {
                        it.copy(isImporting = false, importPhase = null, importError = "Kein Rezept im Bild erkannt")
                    }
                    return@launch
                }

                var firstSaved: Recipe? = null
                extractedList.forEachIndexed { index, extracted ->
                    _importState.update {
                        it.copy(
                            importPhase = if (extractedList.size > 1)
                                "Speichere Rezept ${index + 1}/${extractedList.size}…"
                            else
                                "Speichere Rezept…"
                        )
                    }
                    val totalMin = listOfNotNull(extracted.prepTimeMinutes, extracted.cookTimeMinutes)
                        .takeIf { it.isNotEmpty() }?.sum()
                    val multiTag = when {
                        images.size > 1 && extractedList.size == 1 -> "bild,screenshots"
                        extractedList.size > 1 -> "bild,mehrfach"
                        else -> "bild"
                    }
                    val recipe = Recipe(
                        title = extracted.title.ifBlank { "Rezept aus Bild" },
                        description = extracted.description,
                        platform = "bild",
                        ingredients = extracted.ingredients,
                        instructions = extracted.instructions,
                        servings = extracted.servings.coerceAtLeast(1),
                        prepTimeMinutes = totalMin ?: extracted.prepTimeMinutes,
                        totalCalories = extracted.caloriesPerServing?.let { it * extracted.servings.coerceAtLeast(1) },
                        proteinPerServing = extracted.proteinPerServing,
                        carbsPerServing = extracted.carbsPerServing,
                        fatPerServing = extracted.fatPerServing,
                        tags = multiTag
                    )
                    var saved = recipe.copy(id = repo.saveRecipe(recipe))
                    // Gleicher Nachlauf wie URL-/Caption-Import (DE/metrisch + Nährwerte)
                    saved = postProcessImported(saved, forceGerman = true, withNutrition = true)
                    if (firstSaved == null) firstSaved = saved
                }

                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        lastImport = firstSaved,
                        importError = null
                    )
                }
            } catch (e: Exception) {
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        importError = e.message ?: "Fehler beim Bild-Import"
                    )
                }
            }
        }
    }

    /**
     * Hybrid-Import: Social-Link (Instagram/TikTok) + optional ein/mehrere Rezept-Screenshots.
     * Caption leer/schwach → Screenshot liefert Zutaten/Anleitung, Link liefert Meta/Bild.
     */
    fun importHybridFromInstagram(url: String, recipeScreenshot: Bitmap?) =
        importHybridFromSocial(url, recipeScreenshot?.let { listOf(it) }.orEmpty())

    fun importHybridFromSocial(url: String, recipeScreenshots: List<Bitmap>) {
        viewModelScope.launch {
            _importState.update {
                it.copy(
                    isImporting = true,
                    importPhase = "Link laden…",
                    importError = null,
                    instagramBlocked = false,
                    needsScreenshot = false,
                    canImproveImport = false
                )
            }
            try {
                val trimmedUrl = url.trim()
                if (trimmedUrl.isBlank()) {
                    _importState.update {
                        it.copy(isImporting = false, importPhase = null, importError = "Bitte Link einfügen")
                    }
                    return@launch
                }
                val platformGuess = when {
                    "tiktok" in trimmedUrl.lowercase() -> "tiktok"
                    else -> "instagram"
                }
                val shots = recipeScreenshots.filter { !it.isRecycled && it.width > 0 }

                // Bereits gespeichert unter dieser URL? → unverändert öffnen, kein Re-Scrape/Overwrite
                val existingByUrl = repo.findBySourceUrl(trimmedUrl)
                if (existingByUrl != null && shots.isEmpty()) {
                    _importState.update {
                        it.copy(
                            isImporting = false,
                            importPhase = null,
                            lastImport = existingByUrl
                        )
                    }
                    return@launch
                }

                // 1) Link scrapen (Meta: Bild, Titel, ggf. schwache Caption)
                val scrapeResult = repo.importFromUrl(trimmedUrl) { phase ->
                    _importState.update { s -> s.copy(importPhase = phase) }
                }

                if (scrapeResult.instagramBlocked) {
                    if (shots.isEmpty()) {
                        _importState.update {
                            it.copy(
                                isImporting = false,
                                importPhase = null,
                                instagramBlocked = true,
                                needsScreenshot = true,
                                blockedUrl = trimmedUrl
                            )
                        }
                        return@launch
                    }
                    _importState.update { it.copy(importPhase = "Rezept aus Screenshot lesen…") }
                    val extracted = extractRecipeFromScreenshots(shots)
                    if (extracted == null || (extracted.title.isBlank() && extracted.ingredients.isBlank())) {
                        _importState.update {
                            it.copy(
                                isImporting = false,
                                importPhase = null,
                                importError = "Kein Rezept im Screenshot erkannt"
                            )
                        }
                        return@launch
                    }
                    val totalMin = listOfNotNull(extracted.prepTimeMinutes, extracted.cookTimeMinutes)
                        .takeIf { it.isNotEmpty() }?.sum()
                    val recipe = Recipe(
                        title = extracted.title.ifBlank { "$platformGuess Rezept" },
                        description = extracted.description,
                        sourceUrl = trimmedUrl,
                        platform = platformGuess,
                        ingredients = extracted.ingredients,
                        instructions = extracted.instructions,
                        servings = extracted.servings.coerceAtLeast(1),
                        prepTimeMinutes = totalMin ?: extracted.prepTimeMinutes,
                        totalCalories = extracted.caloriesPerServing?.let {
                            it * extracted.servings.coerceAtLeast(1)
                        },
                        proteinPerServing = extracted.proteinPerServing,
                        carbsPerServing = extracted.carbsPerServing,
                        fatPerServing = extracted.fatPerServing,
                        tags = "$platformGuess,hybrid"
                    )
                    var saved = recipe.copy(id = repo.saveRecipe(recipe))
                    saved = postProcessImported(saved, forceGerman = true, withNutrition = true)
                    _importState.update {
                        it.copy(isImporting = false, importPhase = null, lastImport = saved, needsScreenshot = false)
                    }
                    return@launch
                }

                if (!scrapeResult.success || scrapeResult.recipe == null) {
                    if (shots.isEmpty()) {
                        _importState.update {
                            it.copy(
                                isImporting = false,
                                importPhase = null,
                                importError = scrapeResult.error ?: "Link konnte nicht geladen werden",
                                needsScreenshot = isSocialRecipeUrl(trimmedUrl)
                            )
                        }
                        return@launch
                    }
                }

                var base = scrapeResult.recipe
                    ?: Recipe(
                        title = "$platformGuess Rezept",
                        sourceUrl = trimmedUrl,
                        platform = platformGuess,
                        tags = "$platformGuess,hybrid"
                    )

                // 2) Optional: Screenshot(s) → Zutaten/Anleitung priorisieren
                if (shots.isNotEmpty()) {
                    _importState.update {
                        it.copy(
                            importPhase = if (shots.size > 1)
                                "${shots.size} Screenshots lesen…"
                            else
                                "Rezept aus Screenshot lesen…"
                        )
                    }
                    val extracted = extractRecipeFromScreenshots(shots)
                    if (extracted != null &&
                        (extracted.ingredients.isNotBlank() || extracted.instructions.isNotBlank())
                    ) {
                        val totalMin = listOfNotNull(extracted.prepTimeMinutes, extracted.cookTimeMinutes)
                            .takeIf { it.isNotEmpty() }?.sum()
                        base = base.copy(
                            title = extracted.title.ifBlank { base.title }.ifBlank { "$platformGuess Rezept" },
                            description = extracted.description.ifBlank { base.description },
                            ingredients = extracted.ingredients.ifBlank { base.ingredients },
                            instructions = extracted.instructions.ifBlank { base.instructions },
                            servings = if (extracted.servings > 0) extracted.servings else base.servings,
                            prepTimeMinutes = totalMin ?: extracted.prepTimeMinutes ?: base.prepTimeMinutes,
                            totalCalories = extracted.caloriesPerServing?.let {
                                it * extracted.servings.coerceAtLeast(1)
                            } ?: base.totalCalories,
                            proteinPerServing = extracted.proteinPerServing ?: base.proteinPerServing,
                            carbsPerServing = extracted.carbsPerServing ?: base.carbsPerServing,
                            fatPerServing = extracted.fatPerServing ?: base.fatPerServing,
                            sourceUrl = base.sourceUrl ?: trimmedUrl,
                            platform = base.platform ?: platformGuess,
                            tags = listOfNotNull(
                                base.tags.takeIf { it.isNotBlank() },
                                "hybrid"
                            ).joinToString(",").ifBlank { "$platformGuess,hybrid" }
                        )
                        if (base.id > 0) {
                            repo.updateRecipe(base)
                        } else {
                            base = base.copy(id = repo.saveRecipe(base))
                        }
                    }
                }

                // 3) DE/metrisch + Nährwerte
                if (shouldAutoGermanMetric()) {
                    _importState.update { it.copy(importPhase = "Übersetze…") }
                }
                base = postProcessImported(base, forceGerman = true, withNutrition = true)

                val stillWeak = isWeakRecipeContent(base.ingredients, base.instructions)
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        lastImport = base,
                        needsScreenshot = stillWeak && shots.isEmpty(),
                        blockedUrl = if (stillWeak && shots.isEmpty()) trimmedUrl else it.blockedUrl,
                        // Hybrid ohne Screenshot war schneller Pfad → gründlicher anbieten
                        canImproveImport = shots.isEmpty() && isSocialRecipeUrl(trimmedUrl)
                    )
                }
            } catch (e: Exception) {
                _importState.update {
                    it.copy(
                        isImporting = false,
                        importPhase = null,
                        importError = e.message ?: "Fehler beim Hybrid-Import"
                    )
                }
            }
        }
    }

    /**
     * Rezept aus einem oder mehreren Screenshots: OCR + Vision mit Qualitäts-Merge.
     */
    private suspend fun extractRecipeFromScreenshots(bitmaps: List<Bitmap>): RecipeFromImageResult? {
        if (bitmaps.isEmpty()) return null
        val list = RecipeImageTextExtractor.extractWithVisionFallback(bitmaps) { ocrHint ->
            val vision = GroqVisionService()
            val base64List = bitmaps.map { vision.bitmapToBase64JpegForText(it, quality = 85) }
            vision.extractRecipesFromImages(base64List, ocrHint = ocrHint).getOrNull().orEmpty()
        }
        return list.firstOrNull()?.takeIf {
            it.ingredients.isNotBlank() || it.title.isNotBlank() || it.instructions.isNotBlank()
        }
    }

    private suspend fun extractRecipeFromScreenshot(bitmap: Bitmap): RecipeFromImageResult? =
        extractRecipeFromScreenshots(listOf(bitmap))

    private suspend fun shouldAutoGermanMetric(): Boolean {
        return runCatching {
            val prefs = getApplication<Application>().notifDataStore.data.first()
            prefs[KEY_AUTO_GERMAN_METRIC] == true
        }.getOrDefault(false)
    }

    /**
     * Gemeinsamer Nachlauf nach Import:
     * optional DE/metrisch, dann Nährwerte persistieren (wenn Zutaten vorhanden).
     */
    private suspend fun postProcessImported(
        recipe: Recipe,
        forceGerman: Boolean = false,
        withNutrition: Boolean = true
    ): Recipe {
        var r = repo.applyGermanMetricIfNeeded(
            recipe,
            enabled = shouldAutoGermanMetric(),
            force = forceGerman
        )
        if (withNutrition && r.ingredients.isNotBlank()) {
            r = repo.analyzeAndPersistNutrition(r)?.first ?: r
        }
        return r
    }

    /** Fügt neue URLs zur Batch-Queue hinzu (Duplikate werden ignoriert). */
    fun addBatchUrls(urls: List<String>) {
        val existing = _batchState.value.items.map { it.url }.toSet()
        val newItems = urls.distinct().filter { it !in existing }.map { BatchImportItem(url = it) }
        if (newItems.isNotEmpty()) _batchState.update { it.copy(items = it.items + newItems) }
    }

    fun removeBatchItem(url: String) {
        _batchState.update { it.copy(items = it.items.filterNot { i -> i.url == url }) }
    }

    fun clearBatch() { _batchState.value = BatchImportState() }

    /**
     * Importiert offene Items sequenziell. Instagram: längere Pause + ein automatischer
     * Retry bei Block (Rate-Limit / Login-Wall oft nach kurzer Wartezeit weg).
     * Nach Erfolg: derselbe Postprocess wie Einzel-Import (DE/metrisch + Nährwerte).
     */
    fun runBatchImport() {
        if (_batchState.value.isRunning) return
        viewModelScope.launch {
            _batchState.update { it.copy(isRunning = true) }
            val queue = _batchState.value.items.filter { it.status != BatchStatus.DONE }
            for ((index, item) in queue.withIndex()) {
                val urlLower = item.url.lowercase()
                val isIg = "instagram.com" in urlLower || "instagr.am" in urlLower
                val isTikTok = "tiktok.com" in urlLower
                if (index > 0 && isIg) {
                    kotlinx.coroutines.delay(2_800L)
                }
                _batchState.update { st ->
                    st.copy(items = st.items.map { if (it.url == item.url) it.copy(status = BatchStatus.RUNNING) else it })
                }
                var result = repo.importFromUrl(item.url)
                if (!result.success && result.instagramBlocked && isIg) {
                    kotlinx.coroutines.delay(3_500L)
                    result = repo.importFromUrl(item.url)
                }
                var doneTitle: String? = null
                if (result.success && result.recipe != null) {
                    val forceGerman = isIg || isTikTok ||
                        (result.recipe.platform ?: "").lowercase() in setOf("instagram", "tiktok", "bild")
                    val recipe = postProcessImported(
                        result.recipe,
                        forceGerman = forceGerman,
                        withNutrition = true
                    )
                    doneTitle = recipe.title
                }
                _batchState.update { st ->
                    st.copy(items = st.items.map {
                        if (it.url != item.url) it
                        else when {
                            result.success -> it.copy(
                                status = BatchStatus.DONE,
                                resultTitle = doneTitle ?: result.recipe?.title
                            )
                            result.instagramBlocked -> it.copy(
                                status = BatchStatus.ERROR,
                                error = "Instagram blockiert – manuell einfügen nötig"
                            )
                            else -> it.copy(status = BatchStatus.ERROR, error = result.error ?: "Fehler")
                        }
                    })
                }
            }
            _batchState.update { it.copy(isRunning = false) }
        }
    }

    fun deleteRecipe(recipe: Recipe) {
        viewModelScope.launch { repo.deleteRecipe(recipe) }
    }

    /**
     * Kopie zum Anpassen — inkl. Matches & Komponenten (Repository).
     * Als lastImport melden, damit die UI die Kopie öffnen kann.
     */
    fun duplicateRecipe(recipe: Recipe) {
        viewModelScope.launch {
            val saved = repo.duplicateRecipe(recipe)
            _importState.update { it.copy(lastImport = saved) }
        }
    }

    /**
     * "Auswahl übernehmen" — summiert die bereits gematchten/manuell angepassten
     * Zutaten (letztes AnalysisResult + gespeicherte Overrides) neu, OHNE erneut
     * bei OpenFoodFacts/USDA/Groq zu suchen. Gegenstück zu [analyzeNutrition],
     * das immer komplett neu von der Zutatenliste aus sucht.
     */
    fun recalculateFromOverrides(recipe: Recipe) {
        val result = _nutritionState.value.result.takeIf { _nutritionState.value.recipeId == recipe.id } ?: return
        viewModelScope.launch {
            val overrides = resolveOverrides(recipe.id)
            if (overrides.isEmpty()) return@launch
            val states = mergeIngredientOverrides(result.ingredients, overrides)
            val totals = computeVerifiedTotals(states)
            val servDiv = recipe.servings.coerceAtLeast(1)
            val totalWeight = states.sumOf { it.effectiveAmountG.toDouble() }.toFloat().takeIf { it > 0f }
            applyVerifiedNutrition(
                recipe,
                totals.kcal / servDiv, totals.protein / servDiv, totals.carbs / servDiv, totals.fat / servDiv,
                totals.fiber?.div(servDiv), totals.sugar?.div(servDiv), totals.saturatedFat?.div(servDiv),
                totals.salt?.div(servDiv), totals.sodium?.div(servDiv),
                totalIngredientWeightG = totalWeight
            )
        }
    }

    fun updateRecipe(recipe: Recipe) {
        viewModelScope.launch { repo.updateRecipe(recipe) }
    }

    /**
     * Aktualisiert den Zutatentext und markiert Matches, deren Zeile nicht mehr
     * vorkommt, als gelöscht — verhindert, dass nach dem Entfernen einer Zutat
     * (z.B. Seasoning) die Komponenten-Gruppen aus verwaisten Matches
     * durcheinandergeraten.
     */
    fun updateIngredientsAndSyncMatches(recipe: Recipe, newIngredients: String) {
        viewModelScope.launch {
            repo.updateRecipe(recipe.copy(ingredients = newIngredients))
            val existing = matchDao.getMatchesForRecipeOnce(recipe.id)
            if (existing.isEmpty()) return@launch
            val toDelete = IngredientMatchSync.matchIdsToSoftDelete(existing, newIngredients).toSet()
            for (m in existing) {
                if (m.id in toDelete) {
                    matchDao.updateMatch(m.copy(isDeleted = true))
                }
            }
        }
    }

    /**
     * Einmalige Reparatur: Caption-Klumpen in saubere Zutatenzeilen zerlegen
     * und speichern. No-op wenn Text bereits strukturiert ist.
     */
    fun repairMashedIngredientsIfNeeded(recipe: Recipe) {
        if (!RecipeAiParser.looksMashed(recipe.ingredients)) return
        restructureIngredientSections(recipe)
    }

    /**
     * Zutaten neu strukturieren: Abschnitts-Header (Teig/Füllung/…) erkennen,
     * Bullets setzen, offline deutsche Abschnittsnamen nachziehen.
     * Manuell aus der Rezept-Detailansicht aufrufbar.
     */
    fun restructureIngredientSections(recipe: Recipe) {
        viewModelScope.launch {
            var fixed = RecipeAiParser.formatIngredientText(recipe.ingredients)
            if (fixed.isBlank()) return@launch
            // Offline: dough→Teig, cinnamon coffee filling→…, Header-Zeilen behalten
            fixed = RecipeGermanMetricConverter.convertOfflineFull(fixed)
            if (fixed.trim() == recipe.ingredients.trim()) return@launch
            repo.updateRecipe(recipe.copy(ingredients = fixed))
        }
    }

    private val _imageRefreshState = MutableStateFlow<Pair<Long, String?>>(0L to null)
    /** recipeId → Status: null = idle, "loading", "ok", "fail" */
    val imageRefreshState: StateFlow<Pair<Long, String?>> = _imageRefreshState.asStateFlow()

    /** Thumbnail nachladen (oEmbed), wenn imageUrl fehlt. */
    fun refreshRecipeImage(recipe: Recipe) {
        if (recipe.sourceUrl.isNullOrBlank()) {
            _imageRefreshState.value = recipe.id to "fail"
            return
        }
        viewModelScope.launch {
            _imageRefreshState.value = recipe.id to "loading"
            val updated = runCatching { repo.refreshRecipeImage(recipe) }.getOrNull()
            _imageRefreshState.value = recipe.id to if (updated != null) "ok" else "fail"
        }
    }

    /**
     * Freies Rezept ohne Import: Titel + Zutatenzeilen (+ optional Zubereitung).
     * Speichert mit platform=manual; nach dem Speichern als lastImport melden,
     * damit die UI direkt „Ansehen“ anbieten kann.
     */
    fun createManualRecipe(
        title: String,
        ingredients: String,
        instructions: String = "",
        servings: Int = 1,
        mealCategory: String = ""
    ) {
        viewModelScope.launch {
            val cleanTitle = title.trim().ifBlank { "Mein Rezept" }
            val recipe = Recipe(
                title = cleanTitle,
                description = "",
                ingredients = ingredients.trim(),
                instructions = instructions.trim(),
                servings = servings.coerceAtLeast(1),
                platform = "manual",
                tags = "manuell",
                mealCategory = mealCategory,
                sourceUrl = null
            ).withGuessedCategoryIfEmpty().withoutNullArtifacts()
            var saved = recipe.copy(id = repo.saveRecipe(recipe))
            // Manuell oft schon DE – nur Auto-Übersetzung, Nährwerte wenn Zutaten da
            saved = postProcessImported(saved, forceGerman = false, withNutrition = true)
            _importState.update { it.copy(lastImport = saved) }
        }
    }

    /** Favorit umschalten (isFavorite in DB). */
    fun toggleFavorite(recipe: Recipe) {
        viewModelScope.launch {
            repo.updateRecipe(recipe.copy(isFavorite = !recipe.isFavorite))
        }
    }

    // ── Von Claude kuratierte Aufräumung (assets/recipe_cleanup_v1.json) ──────────
    private val cleanupPrefs = app.getSharedPreferences("recipe_cleanup", android.content.Context.MODE_PRIVATE)
    private val cleanupPlan: ch.nutrisnap.app.domain.RecipeCleanupPlan? = runCatching {
        app.assets.open("recipe_cleanup_v1.json").bufferedReader().use { it.readText() }
            .let { ch.nutrisnap.app.domain.RecipeCleanupPlan.parse(it) }
    }.getOrNull()
    private val _cleanupDismissed = MutableStateFlow(
        cleanupPlan == null || cleanupPrefs.getBoolean("done_v${cleanupPlan.version}", false)
    )

    /** Anzahl Rezepte, die die Aufräumung ändern würde; 0 = kein Hinweis anzeigen. */
    val cleanupPendingCount: StateFlow<Int> = combine(repo.getAll(), _cleanupDismissed) { list, dismissed ->
        if (dismissed) 0 else cleanupPlan?.pendingCount(list) ?: 0
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun applyCleanup(onDone: (Int) -> Unit = {}) {
        val plan = cleanupPlan ?: return
        viewModelScope.launch {
            val changed = plan.applyTo(repo.getAll().first())
            changed.forEach { repo.updateRecipe(it) }
            cleanupPrefs.edit().putBoolean("done_v${plan.version}", true).apply()
            _cleanupDismissed.value = true
            onDone(changed.size)
        }
    }

    fun dismissCleanup() {
        val plan = cleanupPlan ?: return
        cleanupPrefs.edit().putBoolean("done_v${plan.version}", true).apply()
        _cleanupDismissed.value = true
    }

    // ── Nährwerte gesammelt nachrechnen (Rezepte ohne kcal) ──────────────────────
    data class BatchNutritionState(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val failed: Int = 0,
        val finished: Boolean = false
    )
    private val _batchNutrition = MutableStateFlow(BatchNutritionState())
    val batchNutrition: StateFlow<BatchNutritionState> = _batchNutrition
    private var batchNutritionJob: kotlinx.coroutines.Job? = null
    private val _nutritionBannerDismissed = MutableStateFlow(
        cleanupPrefs.getBoolean("nutrition_banner_dismissed", false)
    )

    /** Rezepte, die gerechnet werden können: aktiv, ohne kcal, mit Zutaten. */
    private fun missingNutrition(list: List<Recipe>) = list.filter {
        !it.isArchived && it.totalCalories == null &&
            it.ingredients.lines().count { l -> l.isNotBlank() } >= 2
    }

    val missingNutritionCount: StateFlow<Int> = combine(repo.getAll(), _nutritionBannerDismissed) { list, dismissed ->
        if (dismissed) 0 else missingNutrition(list).size
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun startBatchNutrition() {
        if (batchNutritionJob?.isActive == true) return
        batchNutritionJob = viewModelScope.launch {
            val todo = missingNutrition(repo.getAll().first())
            _batchNutrition.value = BatchNutritionState(running = true, total = todo.size)
            var failed = 0
            todo.forEachIndexed { i, r ->
                // Frischen Stand holen – Nutzer könnte parallel bearbeitet haben
                val current = repo.getById(r.id)
                val ok = current != null && current.totalCalories == null &&
                    runCatching { repo.analyzeAndPersistNutrition(current) }.getOrNull() != null
                if (!ok) failed++
                _batchNutrition.value = _batchNutrition.value.copy(done = i + 1, failed = failed)
                kotlinx.coroutines.delay(300) // API-Limits schonen
            }
            _batchNutrition.value = _batchNutrition.value.copy(running = false, finished = true)
        }
    }

    fun stopBatchNutrition() {
        batchNutritionJob?.cancel()
        _batchNutrition.value = _batchNutrition.value.copy(running = false)
    }

    fun dismissNutritionBanner() {
        cleanupPrefs.edit().putBoolean("nutrition_banner_dismissed", true).apply()
        _nutritionBannerDismissed.value = true
        _batchNutrition.value = BatchNutritionState()
    }

    /** Archivieren = aus Liste & Vorschlägen ausblenden, nie löschen. Zählt als gesichtet. */
    fun setArchived(recipe: Recipe, archived: Boolean) {
        viewModelScope.launch {
            repo.updateRecipe(
                recipe.copy(
                    isArchived = archived,
                    reviewedAt = recipe.reviewedAt ?: System.currentTimeMillis()
                )
            )
        }
    }

    /** Im Aufräum-Modus „behalten“: als gesichtet markieren, damit es nicht erneut kommt. */
    fun markReviewed(recipe: Recipe, favorite: Boolean = recipe.isFavorite) {
        viewModelScope.launch {
            repo.updateRecipe(
                recipe.copy(reviewedAt = System.currentTimeMillis(), isFavorite = favorite)
            )
        }
    }

    /** Rückgängig im Aufräum-Modus: ursprünglichen Zustand exakt wiederherstellen. */
    fun restoreRecipeState(original: Recipe) {
        viewModelScope.launch { repo.updateRecipe(original) }
    }

    /** Nach Tagebuch-Eintrag: Koch-Zähler + Zeitstempel erhöhen (auch ohne Bewertung). */
    fun recordRecipeCooked(recipe: Recipe) {
        viewModelScope.launch {
            val current = repo.getById(recipe.id) ?: recipe
            repo.updateRecipe(
                current.copy(
                    timesCooked = current.timesCooked + 1,
                    lastCookedAt = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Sterne + „Nächstes Mal“-Notiz speichern.
     * Zähler wird erhöht, falls [alsoIncrementCook] true (Default nach Tracken).
     */
    fun saveCookFeedback(
        recipe: Recipe,
        stars: Int,
        nextTimeNote: String,
        alsoIncrementCook: Boolean = true
    ) {
        viewModelScope.launch {
            val current = repo.getById(recipe.id) ?: recipe
            val cooked = if (alsoIncrementCook) current.timesCooked + 1 else current.timesCooked
            repo.updateRecipe(
                current.copy(
                    timesCooked = cooked,
                    lastCookedAt = if (alsoIncrementCook) System.currentTimeMillis() else current.lastCookedAt,
                    cookRating = stars.coerceIn(0, 5),
                    nextTimeNote = nextTimeNote
                )
            )
        }
    }

    /** Vorschläge, welche Vorrats-Positionen nach dem Kochen abzubuchen sind (leer = kein Treffer). */
    suspend fun inventoryDeductionsFor(recipe: Recipe): List<ch.nutrisnap.app.domain.InventoryMatcher.Deduction> {
        val lines = recipe.ingredients.lines().filter { it.isNotBlank() }
        val inventory = ch.nutrisnap.app.data.repository.InventoryRepository(db).getAllOnce()
        return ch.nutrisnap.app.domain.InventoryMatcher.match(lines, inventory)
    }

    /** Bestätigte Abbuchungen anwenden: aufgebrauchte Positionen entfernen, sonst Menge setzen. */
    fun applyInventoryDeductions(list: List<ch.nutrisnap.app.domain.InventoryMatcher.Deduction>) {
        viewModelScope.launch {
            val inventoryRepo = ch.nutrisnap.app.data.repository.InventoryRepository(db)
            list.forEach { d ->
                if (d.fullyUsed) inventoryRepo.deleteById(d.inventoryId)
                else inventoryRepo.updateQuantity(d.inventoryId, d.newQty)
            }
        }
    }

    fun getComponents(recipeId: Long): Flow<List<RecipeComponent>> = repo.getComponents(recipeId)

    suspend fun getComponentsOnce(recipeId: Long): List<RecipeComponent> =
        repo.getComponentsOnce(recipeId)

    /**
     * Komponenten eines Rezepts setzen (ersetzt bestehende).
     * Leere Liste = zurück zu One-Pot.
     * Optional: Gesamtnährwerte des Rezepts aus den Komponenten neu berechnen.
     *
     * Heilt kaputte Bestandsdaten: Wenn jede Komponente die vollen Rezept-kcal
     * trägt (Summe ≈ n × Rezept-Total) oder alle kcal leer sind, werden die
     * Nährwerte aus Zutaten-Matches bzw. proportional zum Kochgewicht neu gesetzt.
     */
    fun setComponents(recipeId: Long, components: List<RecipeComponent>, updateRecipeTotals: Boolean = true) {
        viewModelScope.launch { applyComponents(recipeId, components, updateRecipeTotals) }
    }

    /**
     * Speichert die Trennung in einem Rutsch (sequenziell, kein Race):
     * 1. Zutaten-Text (Text = Master der Abschnitte), 2. Match→Abschnitt, 3. Komponenten.
     * Leere [components] = ohne Trennung als Ganzes tracken.
     */
    fun saveComponentSplit(recipeId: Long, newIngredients: String, components: List<RecipeComponent>) {
        viewModelScope.launch {
            val recipe = repo.getById(recipeId) ?: return@launch
            if (newIngredients.trim() != recipe.ingredients.trim()) {
                repo.updateRecipe(recipe.copy(ingredients = newIngredients))
            }
            val matches = matchDao.getMatchesForRecipeOnce(recipeId)
            if (matches.isNotEmpty()) {
                val groups = if (components.isEmpty()) emptyMap()
                else IngredientSections.groupsByMatchIndex(IngredientSections.resolve(newIngredients, matches))
                // Direkt schreiben: der Merge-Pfad würde ein null-Gruppe durch den alten Wert ersetzen.
                matches.forEachIndexed { i, m ->
                    if (!m.isDeleted && m.componentGroup != groups[i]) {
                        matchDao.updateMatch(m.copy(componentGroup = groups[i]))
                    }
                }
                _sessionOverrides.update { it - recipeId }
            }
            applyComponents(recipeId, components, updateRecipeTotals = true)
        }
    }

    private suspend fun applyComponents(recipeId: Long, components: List<RecipeComponent>, updateRecipeTotals: Boolean) {
        run {
            val recipe = repo.getById(recipeId) ?: return
            // Duplikate nach Name zusammenführen (z. B. 2× „Sauce / Fleisch“)
            val deduped = components
                .groupBy { it.name.trim().lowercase() }
                .map { (_, group) ->
                    if (group.size == 1) group.first()
                    else {
                        // Letztes mit Gewicht > 0 bevorzugen, Nährwerte vom besten
                        val best = group.lastOrNull { it.cookedWeightG > 0f && it.totalCalories > 0f }
                            ?: group.lastOrNull { it.cookedWeightG > 0f }
                            ?: group.last()
                        best
                    }
                }
            // Vom Verify-Sheet kommende Werte (unterschiedliche kcal/100g) nicht überschreiben
            val dens = deduped.map { c ->
                if (c.cookedWeightG > 0f && c.totalCalories > 0f) c.totalCalories / c.cookedWeightG else -1f
            }
            val alreadySplit = deduped.size >= 2 &&
                dens.all { it > 0f } &&
                (dens.maxOrNull() ?: 0f).let { mx -> (dens.minOrNull() ?: 0f).let { mn -> mx / mn.coerceAtLeast(0.001f) > 1.08f } }
            var comps = if (alreadySplit) deduped else healComponentNutrition(recipe, deduped)
            repo.setComponents(recipeId, comps)
            if (updateRecipeTotals && comps.isNotEmpty()) {
                val totalKcal = comps.sumOf { it.totalCalories.toDouble() }.toFloat()
                // Nie vorhandene Rezept-Nährwerte mit 0 überschreiben
                if (totalKcal <= 0f) return@run
                val servings = recipe.servings.coerceAtLeast(1).toFloat()
                val totalProtein = comps.sumOf { it.proteinG.toDouble() }.toFloat()
                val totalCarbs = comps.sumOf { it.carbsG.toDouble() }.toFloat()
                val totalFat = comps.sumOf { it.fatG.toDouble() }.toFloat()
                val totalFiber = comps.sumOf { it.fiberG.toDouble() }.toFloat()
                val totalCooked = comps.sumOf { it.cookedWeightG.toDouble() }.toFloat()
                repo.updateRecipe(
                    recipe.copy(
                        totalCalories = totalKcal,
                        proteinPerServing = totalProtein / servings,
                        carbsPerServing = totalCarbs / servings,
                        fatPerServing = totalFat / servings,
                        fiberPerServing = totalFiber / servings,
                        cookedWeightG = totalCooked.takeIf { it > 0f }
                    )
                )
            }
        }
    }

    /**
     * Korrigiert Komponenten-Nährwerte kanonisch über [enrichComponentsFromMatches]
     * (Matches → Ableitung, sonst proportionale Fallback-Heilung).
     */
    suspend fun healComponentNutrition(
        recipe: Recipe,
        components: List<RecipeComponent>
    ): List<RecipeComponent> {
        if (components.isEmpty()) return components
        val matches = matchDao.getMatchesForRecipeOnce(recipe.id)
        return enrichComponentsFromMatches(recipe, components, matches)
    }

    fun analyzeNutrition(recipe: Recipe, persist: Boolean = false) {
        viewModelScope.launch {
            _nutritionState.value = NutritionState(isAnalyzing = true, recipeId = recipe.id)
            if (persist) {
                // Persist-Logik zentral im Repository (auch Import-Pipeline nutzt sie)
                runCatching { repo.analyzeAndPersistNutrition(recipe) }
                    .onSuccess { pair ->
                        if (pair != null) {
                            _nutritionState.value =
                                NutritionState(result = pair.second, recipeId = pair.first.id)
                        } else {
                            _nutritionState.value =
                                NutritionState(error = "Analyse nicht möglich", recipeId = recipe.id)
                        }
                    }
                    .onFailure { e ->
                        _nutritionState.value = NutritionState(error = e.message, recipeId = recipe.id)
                    }
                return@launch
            }
            val result = runCatching { RecipeNutritionAnalyzer.analyze(recipe) }
            result.onSuccess { analysis ->
                _nutritionState.value = NutritionState(result = analysis, recipeId = recipe.id)
            }.onFailure { e ->
                _nutritionState.value = NutritionState(error = e.message, recipeId = recipe.id)
            }
        }
    }

    /**
     * Setzt das Nährwert-Ergebnis direkt aus bereits gespeicherten IngredientMatches
     * (siehe [ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.fromStoredMatches]) — OHNE
     * DB-/Netzwerk-Neuanalyse. Für "Einsehen"/"Verify" bei bereits verifizierten Rezepten,
     * damit nicht bei jedem Öffnen neu (und ggf. mit abweichenden Treffern) gesucht wird.
     */
    fun setNutritionFromStoredMatches(result: ch.nutrisnap.app.domain.RecipeNutritionAnalyzer.AnalysisResult, recipeId: Long) {
        _nutritionState.value = NutritionState(result = result, recipeId = recipeId)
    }

    fun applyVerifiedNutrition(
        recipe: Recipe,
        kcalPerServ: Float,
        protPerServ: Float,
        carbsPerServ: Float,
        fatPerServ: Float,
        fiberPerServ: Float? = null,
        sugarPerServ: Float? = null,
        satFatPerServ: Float? = null,
        saltPerServ: Float? = null,
        sodiumPerServ: Float? = null,
        totalIngredientWeightG: Float? = null,
        /** Verifizierte Zutaten (gescannte Produkte + Mengen) ersetzen den alten Text. */
        ingredientsText: String? = null
    ) {
        viewModelScope.launch {
            val updated = RecipeVerifiedNutrition.applyToRecipe(
                recipe = recipe,
                kcalPerServ = kcalPerServ,
                protPerServ = protPerServ,
                carbsPerServ = carbsPerServ,
                fatPerServ = fatPerServ,
                fiberPerServ = fiberPerServ,
                sugarPerServ = sugarPerServ,
                satFatPerServ = satFatPerServ,
                saltPerServ = saltPerServ,
                sodiumPerServ = sodiumPerServ,
                totalIngredientWeightG = totalIngredientWeightG,
                ingredientsText = ingredientsText
            )
            repo.updateRecipe(updated)
            // Session-Overrides räumen – Persistenz liegt in IngredientMatch
            _sessionOverrides.update { it - recipe.id }
            _nutritionState.value = NutritionState()
        }
    }

    /**
     * Merged verifizierte Zutaten als IngredientMatch-Zeilen (kein delete-all).
     * Primär per id, Fallback über normalisierten ingredientName.
     * Bestehende componentGroup / matchedFoodItemId bleiben erhalten, wenn die
     * neue Zeile keinen expliziten neuen Wert mitbringt.
     */
    fun mergeMatchesForRecipe(recipeId: Long, matches: List<ch.nutrisnap.app.data.model.IngredientMatch>) {
        viewModelScope.launch {
            repo.mergeMatchesForRecipe(recipeId, matches)
            // Session-Overrides mit neuen componentGroup-Werten synchronisieren
            // (sonst gewinnt ein alter Session-Cache ohne Trennung beim nächsten Verify)
            val session = _sessionOverrides.value[recipeId]
            if (!session.isNullOrEmpty()) {
                val byRaw = matches.associateBy { it.ingredientRaw }
                val merged = session.mapValues { (line, ov) ->
                    val m = byRaw[line]
                    if (m?.componentGroup != null) ov.copy(componentGroup = m.componentGroup)
                    else ov
                }
                // Auch neue Zeilen aus Matches übernehmen
                val extra = matchesToOverrides(matches).filterKeys { it !in merged }
                _sessionOverrides.update { it + (recipeId to (merged + extra)) }
            } else {
                // Kein Session-Cache: nächster Verify lädt frisch aus Matches
            }
        }
    }

    /** @deprecated Nutze [mergeMatchesForRecipe] – bleibt als Alias für Call-Sites. */
    fun replaceMatchesForRecipe(recipeId: Long, matches: List<ch.nutrisnap.app.data.model.IngredientMatch>) =
        mergeMatchesForRecipe(recipeId, matches)

    fun getMatches(recipeId: Long): Flow<List<ch.nutrisnap.app.data.model.IngredientMatch>> =
        matchDao.getMatchesForRecipe(recipeId)

    /**
     * Importiert ein von Claude/Grok (Chat) geteiltes Rezept-JSON direkt, ohne Zwischenschritt.
     * Wird still ignoriert, falls der Text kein erkennbares Rezept-JSON ist.
     *
     * Enthält das JSON bereits Makros (totalCalories > 0), werden diese behalten und
     * nicht durch Zutaten-Matching überschrieben – typisch bei Produkt-Rezepten
     * (YourStarter, Fertigbecher etc.), die in OFF falsch oder gar nicht matchen.
     * Matching kann später manuell über „Verify“ nachgezogen werden.
     */
    fun importFromSharedJson(json: String) {
        val recipe = ch.nutrisnap.app.domain.RecipeJsonImport.tryParse(json) ?: return
        viewModelScope.launch {
            var saved = recipe.copy(id = repo.saveRecipe(recipe))
            val hasTrustedMacros = (recipe.totalCalories ?: 0f) > 0f &&
                (recipe.proteinPerServing != null || recipe.carbsPerServing != null)
            // JSON aus Chat oft schon DE/metrisch; Nährwerte nur nachziehen wenn fehlen
            saved = postProcessImported(
                saved,
                forceGerman = false,
                withNutrition = !hasTrustedMacros
            )
            _importState.update { it.copy(lastImport = saved) }
        }
    }

    fun saveManualRecipe(url: String, title: String?, caption: String) {
        viewModelScope.launch {
            val platform = when {
                "instagram.com" in url || "instagr.am" in url -> "instagram"
                "tiktok.com" in url -> "tiktok"
                else -> "web"
            }
            // Gleicher AI-Parser wie beim automatischen Import (statt eigenem Regex-Pfad),
            // damit manuell eingefügte Captions genauso gut geparst werden.
            val apiKey = ch.nutrisnap.app.data.api.GroqApiKey.get()
            val parsed = if (apiKey.isNotBlank()) {
                RecipeAiParser.parse(caption, url.ifBlank { null }, platform, null, apiKey)
            } else {
                RecipeAiParser.fallbackParse(caption, url.ifBlank { null }, platform, null)
            }
            // Optionalen User-Titel priorisieren, sonst Parser-/Fallback-Titel behalten.
            val finalTitle = title?.ifBlank { null } ?: parsed.title.ifBlank {
                RecipeAiParser.extractTitle(caption, "Instagram Rezept")
            }
            val recipe = parsed.copy(
                title     = finalTitle,
                sourceUrl = url.ifBlank { null },
                platform  = platform,
                tags      = listOf(parsed.tags, "manuell").filter { it.isNotBlank() }.joinToString(",")
            )
            var saved = recipe.copy(id = repo.saveRecipe(recipe))
            val forceGerman = platform in setOf("instagram", "tiktok")
            saved = postProcessImported(saved, forceGerman = forceGerman, withNutrition = true)
            _importState.update { it.copy(lastImport = saved) }
        }
    }
}
