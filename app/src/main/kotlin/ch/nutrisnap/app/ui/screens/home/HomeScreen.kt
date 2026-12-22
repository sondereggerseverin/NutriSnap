package ch.nutrisnap.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.domain.ACTIVITY_PRESETS
import ch.nutrisnap.app.domain.ActivityPreset
import ch.nutrisnap.app.domain.estimateKcal
import ch.nutrisnap.app.ui.components.MacroRing
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.launch
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.*
import ch.nutrisnap.app.ui.viewmodel.HealthConnectViewModel

@Composable
fun HomeScreen(
    vm: HomeViewModel = viewModel(),
    hcVm: HealthConnectViewModel = viewModel(),
    onNavigateToDiary: (meal: MealType?, autoOpenAdd: Boolean) -> Unit = { _, _ -> },
    onNavigateToHealth: () -> Unit = {},
    onNavigateToFoodScan: () -> Unit = {},
    onNavigateToBarcode: () -> Unit = {},
    onNavigateToLabelScan: () -> Unit = {},
    onNavigateToCustomFoods: () -> Unit = {},
    onNavigateToMealTemplates: () -> Unit = {},
    onNavigateToNutrientDetail: (String) -> Unit = {},
    onNavigateToCookSuggestions: () -> Unit = {},
    onNavigateToAnalysis: () -> Unit = {}
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val hcState by hcVm.uiState.collectAsStateWithLifecycle()
    val priorityNutrients by vm.priorityNutrients.collectAsStateWithLifecycle()
    val healthScore by vm.healthScore.collectAsStateWithLifecycle()
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }
    var showWeightDialog by remember { mutableStateOf(false) }
    /** true nur beim automatischen Tages-Prompt (Skip-Datum + Titel „für heute“). */
    var weightDialogIsDaily by remember { mutableStateOf(false) }
    var showActivityDialog by remember { mutableStateOf(false) }
    val window = ch.nutrisnap.app.ui.rememberWindowInfo()
    val homeContext = LocalContext.current
    val homePrefs = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current
    val homeCardsRaw = homePrefs?.get(KEY_HOME_CARDS)
    val homeCards = remember(homeCardsRaw) { parseHomeCards(homeCardsRaw) }
    // Aktivitäts- und Gewichtskarte liegen zusammen, solange manuelle Aktivität aktiv ist.
    val mergeActivityCards = state.manualActivityEnabled
    val scope = rememberCoroutineScope()

    // Täglicher Gewichtsdialog: einmal pro Tag beim Öffnen von Home, wenn noch kein Eintrag.
    LaunchedEffect(homePrefs) {
        val prefs = homePrefs ?: return@LaunchedEffect
        val enabled = prefs[KEY_DAILY_WEIGHT_PROMPT] ?: true
        if (!enabled) return@LaunchedEffect
        val today = java.time.LocalDate.now().toString()
        if (prefs[KEY_WEIGHT_PROMPT_SKIPPED_DATE] == today) return@LaunchedEffect
        if (vm.hasWeightForToday()) return@LaunchedEffect
        // Kurze Verzögerung, damit Home erst rendert und HC-Sync nicht kollidiert
        kotlinx.coroutines.delay(400)
        weightDialogIsDaily = true
        showWeightDialog = true
    }

    ch.nutrisnap.app.ui.AdaptiveContent(window = window) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = if (window.isTablet) 16.dp else 0.dp,
                end = if (window.isTablet) 16.dp else 0.dp,
                bottom = 100.dp
            )
        ) {
            item {
                HomeHeader(
                    state = state,
                    onShowYesterday = { vm.showYesterday() },
                    onShowToday = { vm.showToday() },
                    onEditActivity = { showActivityDialog = true }
                )
            }
            item {
                MealOverviewGrid(
                    state.meals,
                    onClick = { meal -> onNavigateToDiary(meal.type, meal.count == 0) },
                    onQuickAdd = { meal -> onNavigateToDiary(meal.type, true) }
                )
            }
            val detailItems: LazyListScope.() -> Unit = {
                val nutrientsWithData = priorityNutrients.count { it.hasData }
                if (healthScore != null || nutrientsWithData > 0) {
                    item {
                        val summary = buildList {
                            healthScore?.let { add("Score ${it.score}") }
                            if (nutrientsWithData > 0) add("$nutrientsWithData Nährstoffe")
                        }.joinToString(" · ")
                        HomeDetailsHeader(
                            summary = summary,
                            expanded = detailsExpanded,
                            onToggle = { detailsExpanded = !detailsExpanded }
                        )
                    }
                    if (detailsExpanded) {
                        if (nutrientsWithData > 0) {
                            item {
                                PriorityNutrientsSection(
                                    allItems = priorityNutrients,
                                    onClick = { status -> onNavigateToNutrientDetail(status.key) }
                                )
                            }
                        }
                        healthScore?.let { score ->
                            item { DailyHealthScoreCard(breakdown = score) }
                        }
                    }
                }
            }
            // Gemeinsame Abschnitte (vorher in beiden Layout-Zweigen dupliziert).
            val activityItems: LazyListScope.() -> Unit = {
                if (mergeActivityCards) {
                    item {
                        ActivityCombinedCard(
                            data = hcState.todayData,
                            hasPermission = hcState.hasPermission,
                            onOpenHealth = onNavigateToHealth,
                            weightKg = state.lastWeightKg,
                            onEditWeight = { showWeightDialog = true },
                            manualTodayKcal = state.manualActivityKcal,
                            manualTotalActive = state.burnedKcal,
                            onOpenManualActivity = { showActivityDialog = true }
                        )
                    }
                } else {
                    item { HealthCard(hcState.todayData, hcState.hasPermission, onNavigateToHealth, state.lastWeightKg) { showWeightDialog = true } }
                    if (state.manualActivityEnabled) {
                        item {
                            ManualActivityCard(
                                todayKcal = state.manualActivityKcal,
                                totalActive = state.burnedKcal,
                                onClick = { showActivityDialog = true }
                            )
                        }
                    }
                }
            }
            // Reihenfolge und Sichtbarkeit: Mehr → Darstellung → Startseite.
            homeCards.filter { it.second }.forEach { (card, _) ->
                when (card) {
                    HomeCard.DETAILS -> detailItems()
                    HomeCard.CALORIES -> item { CalorieBreakdownCard(state) }
                    HomeCard.ACTIVITY -> activityItems()
                    HomeCard.WATER -> if (homePrefs?.get(KEY_WATER_TRACKER_ENABLED) ?: true) item {
                        WaterTrackerCard(
                            waterMl = state.waterMl,
                            goalMl = state.waterGoalMl,
                            onAdd250 = { vm.addWater(250) },
                            onAdd = { vm.addWater(it) }
                        )
                    }
                    HomeCard.SCAN -> item {
                        HomeScanQuickAccess(
                            onFoodScan = onNavigateToFoodScan,
                            onBarcode = onNavigateToBarcode,
                            onLabelScan = onNavigateToLabelScan
                        )
                    }
                    HomeCard.COOK -> if (state.isViewingToday) item {
                        WhatToCookHomeCard(onClick = onNavigateToCookSuggestions)
                    }
                    HomeCard.ANALYSIS -> item { AnalysisHomeCard(onClick = onNavigateToAnalysis) }
                }
            }
        }
    }

    if (showWeightDialog) {
        WeightEntryDialog(
            currentWeight = state.lastWeightKg,
            dailyPrompt = weightDialogIsDaily,
            // Der Tages-Prompt gilt immer für heute; über die Karte zählt der angezeigte Tag.
            forDate = if (weightDialogIsDaily) java.time.LocalDate.now() else state.selectedDate,
            onConfirm = { kg ->
                vm.logWeight(kg, if (weightDialogIsDaily) java.time.LocalDate.now() else state.selectedDate)
                showWeightDialog = false
                weightDialogIsDaily = false
            },
            onDismiss = {
                val wasDaily = weightDialogIsDaily
                showWeightDialog = false
                weightDialogIsDaily = false
                // Täglicher Prompt: heute nicht erneut (nächster Kalendertag wieder)
                if (wasDaily) {
                    scope.launch {
                        homeContext.notifDataStore.edit {
                            it[KEY_WEIGHT_PROMPT_SKIPPED_DATE] =
                                java.time.LocalDate.now().toString()
                        }
                    }
                }
            }
        )
    }
    if (showActivityDialog) {
        val hcBase = (state.burnedKcal - (state.manualActivityKcal ?: 0f))
            .toInt().coerceAtLeast(0)
            .takeIf { state.burnedKcal > 0f || (state.manualActivityKcal ?: 0f) > 0f }
        ManualActivityDialog(
            currentKcal = state.manualActivityKcal,
            weightKg = state.lastWeightKg ?: 75f,
            dayLabel = if (state.isViewingToday) "heute" else "gestern",
            healthConnectKcal = hcBase,
            onConfirm = { kcal ->
                vm.logManualActivity(kcal, state.selectedDate)
                showActivityDialog = false
            },
            onDismiss = { showActivityDialog = false }
        )
    }
}

