package ch.nutrisnap.app.ui.screens.diary

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import java.io.File
import kotlinx.coroutines.launch
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.utils.FoodEmoji
import ch.nutrisnap.app.data.model.*
import ch.nutrisnap.app.data.model.favoriteKey
import ch.nutrisnap.app.ui.components.EmptyState
import ch.nutrisnap.app.ui.components.NutritionFactsProgress
import ch.nutrisnap.app.ui.components.SectionHeader
import ch.nutrisnap.app.domain.EntryPlausibilityChecker
import ch.nutrisnap.app.domain.FoodPortionPresets
import ch.nutrisnap.app.domain.EverydayServingSizes
import ch.nutrisnap.app.ui.screens.barcode.BarcodeScannerScreen
import ch.nutrisnap.app.ui.screens.scan.PhotoCaptureScreen
import android.graphics.Bitmap
import ch.nutrisnap.app.ui.theme.NutriTouchTarget
import androidx.compose.ui.graphics.Color
import ch.nutrisnap.app.ui.theme.NutriColors
import coil.compose.AsyncImage
import ch.nutrisnap.app.ui.theme.NutriElevation
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Pattern-Parsing ist teuer – Formatter einmal pro Datei, nicht pro Rekomposition.
private val MOVED_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.")
private val NAV_DATE_FMT = DateTimeFormatter.ofPattern("EEE, dd. MMM", Locale.GERMAN)

/** Formatiert eine Rezept-Portionsmenge (amountGrams speichert bei Rezepten den
 *  Portionsfaktor, nicht Gramm) als "1 Portion", "2 Portionen", "0.5 Portionen" etc. */
internal fun formatPortionAmount(amount: Float): String {
    val text = if (amount == amount.toInt().toFloat()) amount.toInt().toString() else "%.1f".format(amount)
    return "$text Portion${if (amount == 1f) "" else "en"}"
}

/** Anzeige für Rezept-/Manual-Einträge: Gramm wenn erfasst, sonst Portionen. */
internal fun recipeAmountLabel(entry: DiaryEntry): String {
    // Komponenten / gram-getrackte Rezepte: immer Gramm anzeigen
    val g = entry.recipeGrams
    if (g != null && g >= 1f) {
        return "${g.toInt()} g"
    }
    // Legacy / Onepot-Bug: hohe amountGrams sind Gramm, keine Portionen
    // (UI speicherte 650 g oft als Portionsfaktor → „650 Portionen“)
    if (entry.amountGrams >= 20f && entry.recipeGrams == null) {
        return "${entry.amountGrams.toInt()} g"
    }
    val portions = when {
        entry.amountGrams > 0f -> entry.amountGrams
        else -> 1f
    }
    return formatPortionAmount(portions)
}

/** Kompakte Tagesübersicht: eine Zeile Kalorien + dünner Balken + Makro-Mini-Stats.
 *  Ersetzt die frühere, deutlich höhere MacroBar-Karte auf dem Tagebuch-Screen. */
@Composable
private fun CompactDayOverview(
    calories: Float,
    goal: Float,
    protein: Float,
    carbs: Float,
    fat: Float,
    fiber: Float = 0f,
    waterMl: Int? = null,
    waterGoalMl: Int = ch.nutrisnap.app.ui.theme.DEFAULT_WATER_GOAL_ML,
    onAddWater: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val progress  = (calories / goal.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val remaining = goal - calories

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.md)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${calories.toInt()}",
                        fontWeight = FontWeight.Bold,
                        fontSize = NutriFont.Headline,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        " / ${goal.toInt()} kcal",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 2.dp, start = 2.dp)
                    )
                }
                Text(
                    if (remaining >= 0) "${remaining.toInt()} kcal übrig" else "${-remaining.toInt()} kcal über",
                    fontSize = NutriFont.Small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (remaining >= 0) NutriColors.calories else MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(8.dp))

            LinearProgressIndicator(
                progress   = { progress },
                modifier   = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(NutriRadius.xs)),
                color      = if (progress < 1f) NutriColors.calories else MaterialTheme.colorScheme.error,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap  = androidx.compose.ui.graphics.StrokeCap.Round
            )

            Spacer(Modifier.height(NutriSpacing.sm))

            Row(Modifier.fillMaxWidth()) {
                // Gleich breite Spalten: nebeneinander gesetzt sind dreistellige
                // Gramm-Werte umgebrochen und die Ballaststoffe in die nächste Zeile
                // gerutscht.
                MiniMacroStat("Protein", protein, NutriColors.protein, Modifier.weight(1f))
                MiniMacroStat("Kohlenh.", carbs, NutriColors.carbs, Modifier.weight(1f))
                MiniMacroStat("Fett", fat, NutriColors.fat, Modifier.weight(1f))
                MiniMacroStat("Ballast.", fiber, NutriColors.fiber, Modifier.weight(1f))
            }

            // Wasser als Zeile statt als eigene Karte darüber: dieselbe Information,
            // eine Kartenhöhe weniger über dem Tagebuch.
            if (waterMl != null) {
                Spacer(Modifier.height(NutriSpacing.sm))
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                Spacer(Modifier.height(NutriSpacing.sm))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("💧", fontSize = NutriFont.Body)
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text(
                        "%.1f / %.1f l".format(waterMl / 1000f, waterGoalMl / 1000f),
                        fontSize = NutriFont.Body,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(NutriSpacing.md))
                    LinearProgressIndicator(
                        progress = { (waterMl.toFloat() / waterGoalMl.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(NutriRadius.xs)),
                        color = NutriColors.water,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    Spacer(Modifier.width(NutriSpacing.sm))
                    TextButton(onClick = onAddWater) { Text("+250", fontSize = NutriFont.Small) }
                }
            }
        }
    }
}

@Composable
private fun MiniMacroStat(label: String, grams: Float, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                "${grams.toInt()}g",
                fontSize = NutriFont.Body,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        Text(
            label,
            fontSize = NutriFont.Caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DiaryScreen(
    vm: DiaryViewModel = viewModel(),
    initialMeal: MealType? = null,
    autoOpenAdd: Boolean = false,
    autoOpenScanner: Boolean = false,
    onNavigateToPhotoScan: (MealType?) -> Unit = {},
    onNavigateToLabelScan: (String) -> Unit = {},
    onNavigateToManualProduct: (String) -> Unit = {}
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // Die Navigations-Argumente bleiben am Tab-Eintrag hängen. Ohne diesen Merker ging das
    // Hinzufügen-Blatt bei jeder Rückkehr ins Tagebuch wieder auf.
    var autoOpenHandled by rememberSaveable(autoOpenAdd, autoOpenScanner, initialMeal) { mutableStateOf(false) }
    var scannerPending by remember { mutableStateOf(autoOpenScanner && !autoOpenHandled) }
    var showAddSheet by remember { mutableStateOf((autoOpenAdd || autoOpenScanner) && !autoOpenHandled) }
    // Beim Tippen auf das Plus einer Mahlzeit startet das Hinzufügen direkt in dieser
    // Mahlzeit, statt sie im Blatt umstellen zu müssen.
    var addSheetMeal by remember { mutableStateOf<MealType?>(null) }
    // BUG-FIX: showAddSheet wurde bisher nur beim Erstellen der Compose-Instanz aus
    // autoOpenAdd/autoOpenScanner initialisiert. Da NavHost Tab-Instanzen bei
    // Tab-Wechseln wiederverwendet (restoreState/saveState), blieb bei erneutem
    // Aufruf mit autoOpenAdd=true die alte Instanz (samt showAddSheet=false) aktiv
    // und das Sheet oeffnete sich nicht mehr — deshalb wich MainActivity bislang auf
    // einen "frischen Push" ohne popUpTo aus, was den Back-Stack aufblähte und dazu
    // fuehrte, dass man von Tagebuch nicht mehr sauber zu Start zurückkam.
    LaunchedEffect(autoOpenAdd, autoOpenScanner, initialMeal) {
        if ((autoOpenAdd || autoOpenScanner) && !autoOpenHandled) {
            autoOpenHandled = true
            showAddSheet = true
        }
    }
    var editEntry    by remember { mutableStateOf<DiaryEntry?>(null) }
    var detailEntry  by remember { mutableStateOf<DiaryEntry?>(null) }
    var scheduleEntry by remember { mutableStateOf<DiaryEntry?>(null) }
    var scheduleMeal by remember { mutableStateOf<MealType?>(null) }
    // Direkte Makro-Korrektur (globale Ebene): welches Feld gerade im MacroEditSheet
    // bearbeitet wird. Der zugehörige Eintrag wird bei jeder Rekomposition frisch aus
    // state.entries geholt, damit der Wert nach dem Speichern sofort aktuell ist.
    var macroEditField by remember { mutableStateOf<MacroField?>(null) }
    // Foto zu einem bestehenden Eintrag nachtragen.
    var photoEntry by remember { mutableStateOf<DiaryEntry?>(null) }
    var expandedNutrition by remember { mutableStateOf<MealType?>(null) }
    val mealPrefs = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current
    val mealOrder = remember(mealPrefs) { parseMealOrder(mealPrefs?.get(ch.nutrisnap.app.ui.theme.KEY_MEAL_ORDER)) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun showUndo(message: String, onUndo: () -> Unit) {
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Rückgängig",
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) onUndo()
        }
    }
    fun updateAmountWithUndo(entry: DiaryEntry, newAmount: Float) {
        vm.updateEntryAmount(entry, newAmount)
        showUndo("Menge von \"${entry.foodName}\" geändert") { vm.revertEntry(entry) }
    }
    // Umsortieren per Langdruck: Der Zustand liegt im Screen, weil die Zeilen jetzt
    // einzelne Einträge der Liste sind und dort kein eigener Speicher möglich ist.
    val drag = remember { EntryDragState() }
    val rowHeightPx = with(LocalDensity.current) { DIARY_ROW_HEIGHT_DP.dp.toPx() }
    val quickAddFavorites by vm.favorites.collectAsStateWithLifecycle()
    // Selbst gewählte Aufteilung geht der gelernten vor.
    val mealSplitRaw = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current?.get(ch.nutrisnap.app.ui.theme.KEY_MEAL_SPLIT)
    val ownMealSplit = remember(mealSplitRaw) { ch.nutrisnap.app.data.model.parseMealSplit(mealSplitRaw) }
    val learnedMealSplit by vm.learnedMealSplit.collectAsStateWithLifecycle()
    val autopilotTemplates by vm.autopilotTemplates.collectAsStateWithLifecycle()
    val mealPatterns by vm.mealPatterns.collectAsStateWithLifecycle()
    val recipesVm: ch.nutrisnap.app.ui.screens.recipes.RecipesViewModel = viewModel()
    val recipesState by recipesVm.uiState.collectAsStateWithLifecycle()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // BUG-FIX: Bisher liess sich das Add-Sheet nur ueber den "+" auf der
        // Startseite (Meal-Quick-Add -> Navigation mit autoOpenAdd=true) oeffnen.
        // Wer bereits im Tagebuch war, hatte keine Moeglichkeit, ohne Umweg ueber
        // "Start" einen Eintrag zu erfassen.
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddSheet = true }) {
                Icon(Icons.Default.Add, contentDescription = "Eintrag hinzufügen")
            }
        }
    ) { padding ->
        val window = ch.nutrisnap.app.ui.rememberWindowInfo()
        ch.nutrisnap.app.ui.AdaptiveContent(
            modifier = Modifier.padding(padding),
            window = window
        ) {
        val isWeekday = remember(state.selectedDate) {
            val dow = state.selectedDate.dayOfWeek
            dow != java.time.DayOfWeek.SATURDAY && dow != java.time.DayOfWeek.SUNDAY
        }
        val autopilotSuggestions = remember(isWeekday, autopilotTemplates, state.entries) {
            if (!isWeekday || autopilotTemplates.isEmpty()) emptyList()
            else {
                val presentMeals = state.entries.map { it.mealType }.toSet()
                autopilotTemplates.filter { it.mealType !in presentMeals }
            }
        }
        val openPatternMeals = remember(mealPatterns, state.entries) {
            val present = state.entries.map { it.mealType }.toSet()
            mealPatterns.filter { it.mealType !in present }
        }
        val copyYesterdayAction: () -> Unit = {
            vm.copyYesterday { n ->
                scope.launch {
                    snackbarHostState.showSnackbar(
                        if (n > 0) "$n Einträge von gestern übernommen"
                        else "Gestern war leer – nichts zu kopieren"
                    )
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = if (window.isTablet) 12.dp else 0.dp,
                end = if (window.isTablet) 12.dp else 0.dp,
                bottom = 100.dp
            )
        ) {
            item {
                DateNavigator(
                    state.selectedDate, vm::prevDay, vm::nextDay, vm::setDate,
                    onCopyYesterday = copyYesterdayAction
                )
            }
            item {
                val waterEnabled = mealPrefs?.get(ch.nutrisnap.app.ui.theme.KEY_WATER_TRACKER_ENABLED) ?: true
                CompactDayOverview(
                    calories = state.totalCalories,
                    goal = state.calorieGoal,
                    protein  = state.totalProtein,
                    carbs = state.totalCarbs,
                    fat      = state.totalFat,
                    fiber    = state.totalFiber,
                    waterMl  = if (waterEnabled) state.waterMl else null,
                    waterGoalMl = state.waterGoalMl,
                    onAddWater = { vm.addWater(250) },
                    modifier = Modifier.padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
                )
            }
            if (autopilotSuggestions.isNotEmpty()) {
                item(key = "autopilot_banner") {
                    AutopilotBanner(
                        templates = autopilotSuggestions,
                        onApply = { t ->
                            vm.applyAutopilotTemplate(t) { n ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (n > 0) "${t.name}: $n Einträge übernommen"
                                        else "${t.name} hat noch keine Lebensmittel"
                                    )
                                }
                            }
                        }
                    )
                }
            }
            // 1-Tap-Relog für erkannte wiederkehrende Mahlzeiten
            if (openPatternMeals.isNotEmpty()) {
                item(key = "meal_pattern_banner") {
                    MealPatternBanner(
                        patterns = openPatternMeals,
                        onApply = { p ->
                            vm.applyMealPattern(p) { n ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (n > 0) "${p.label}: $n Einträge übernommen"
                                        else "Lebensmittel nicht gefunden"
                                    )
                                }
                            }
                        }
                    )
                }
            }
            if (state.entries.isEmpty()) {
                item {
                    EmptyState(
                        icon = {
                            Icon(
                                Icons.Default.MenuBook, null,
                                modifier = Modifier.size(32.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        message = "Noch keine Einträge",
                        sub     = "Tippe auf + um Mahlzeiten zu erfassen"
                    )
                }
            } else {
                val grouped = state.entries.groupBy { it.mealType }
                mealOrder.forEach { meal ->
                    val mealEntries = grouped[meal] ?: return@forEach
                    val mealKcal = mealEntries.sumOf { it.calories.toInt() }
                    // Haftende Kopfzeile: beim Scrollen durch lange Mahlzeiten bleibt
                    // sichtbar, in welcher Mahlzeit man gerade ist.
                    stickyHeader(key = "meal_header_${meal.name}") {
                      Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                        SectionHeader(
                            title  = meal.label(),
                            action = {
                                val headerBtnSize = NutriTouchTarget.min
                                val headerIconSize = NutriTouchTarget.icon
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    // Das Ziel je Mahlzeit folgt dem eigenen Essverhalten,
                                    // sobald genug Tage vorliegen – eine feste Aufteilung
                                    // des Tagesziels passte in der Praxis nie.
                                    val splitMap = ownMealSplit
                                        ?: learnedMealSplit
                                        ?: ch.nutrisnap.app.data.model.DEFAULT_MEAL_SPLIT
                                    val mealTarget = ch.nutrisnap.app.data.model.mealKcalTarget(
                                        state.calorieGoal.toInt(), meal, splitMap
                                    )
                                    Text(
                                        if (mealTarget > 0) "$mealKcal / $mealTarget kcal" else "$mealKcal kcal",
                                        fontSize = NutriFont.Body,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    // Kopieren und Vorlage liegen hinter einem Menü: drei
                                    // gleichwertige Icons pro Mahlzeit haben die Kopfzeile
                                    // unruhig gemacht und Platz für die Kalorienzahl gekostet.
                                    var headerMenu by remember { mutableStateOf(false) }
                                    Box {
                                        IconButton(
                                            onClick = { headerMenu = true },
                                            modifier = Modifier.size(headerBtnSize)
                                        ) {
                                            Icon(
                                                Icons.Default.MoreVert,
                                                contentDescription = "Mahlzeit-Aktionen",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(headerIconSize)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = headerMenu,
                                            onDismissRequest = { headerMenu = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        if (expandedNutrition == meal) "Nährwerte ausblenden"
                                                        else "Nährwerte anzeigen"
                                                    )
                                                },
                                                onClick = {
                                                    headerMenu = false
                                                    expandedNutrition = if (expandedNutrition == meal) null else meal
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        if (expandedNutrition == meal) Icons.Default.ExpandLess
                                                        else Icons.Default.ExpandMore,
                                                        null
                                                    )
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Auf mehrere Tage kopieren…") },
                                                onClick = { headerMenu = false; scheduleMeal = meal },
                                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Als Vorlage speichern") },
                                                onClick = {
                                                    headerMenu = false
                                                    val defaultName = "${meal.label()} Vorlage"
                                                    vm.saveMealAsTemplate(meal, defaultName) { id ->
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(
                                                                if (id != null) "Als Vorlage gespeichert"
                                                                else "Keine Einträge – nichts gespeichert"
                                                            )
                                                        }
                                                    }
                                                },
                                                leadingIcon = { Icon(Icons.Default.BookmarkAdd, null) }
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { addSheetMeal = meal; showAddSheet = true },
                                        modifier = Modifier.size(headerBtnSize)
                                    ) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = "Zu ${meal.label()} hinzufügen",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(NutriTouchTarget.icon)
                                        )
                                    }
                                }
                            }
                        )
                      }
                    }
                    if (expandedNutrition == meal) {
                        item(key = "meal_nutrition_${meal.name}") {
                            NutritionFactsProgress(
                                calories = mealEntries.sumOf { it.calories.toDouble() }.toFloat(),
                                caloriesGoal = state.calorieGoal,
                                carbs    = mealEntries.sumOf { it.carbs.toDouble() }.toFloat(),
                                carbsGoal = state.carbsGoal,
                                protein  = mealEntries.sumOf { it.protein.toDouble() }.toFloat(),
                                proteinGoal = state.proteinGoal,
                                fat      = mealEntries.sumOf { it.fat.toDouble() }.toFloat(),
                                fatGoal  = state.fatGoal,
                                modifier = Modifier.padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
                            )
                        }
                    }
                    // Jeder Eintrag ist eine eigene Listenzeile: vorher lagen alle
                    // Einträge einer Mahlzeit in einem Block und wurden beim Öffnen
                    // des Tages komplett aufgebaut, auch weit unterhalb des Bildschirms.
                    val displayEntries =
                        if (drag.mealType == meal && drag.order.size == mealEntries.size)
                            drag.order.mapNotNull { id -> mealEntries.firstOrNull { it.id == id } }
                        else mealEntries
                    items(displayEntries, key = { "entry_${it.id}" }) { entry ->
                        val isDragging = entry.id == drag.entryId
                        DiaryEntryRow(
                            entry    = entry,
                            onEdit   = { detailEntry = entry; vm.loadEntryDetail(entry) },
                            onDelete = {
                                vm.deleteEntry(entry)
                                scope.launch {
                                    val result = snackbarHostState.showSnackbar(
                                        message = "\"${entry.foodName}\" gelöscht",
                                        actionLabel = "Rückgängig",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) vm.restoreEntry(entry)
                                }
                            },
                            onSchedule = { scheduleEntry = entry },
                            onSaveTemplate = {
                                vm.saveEntryAsTemplate(entry) { ok ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (ok) "\"${entry.foodName}\" als Vorlage gespeichert"
                                            else "Vorlage konnte nicht gespeichert werden"
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer { translationY = if (isDragging) drag.offset else 0f },
                            dragHandleModifier = Modifier.pointerInput(entry.id, mealEntries.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { drag.start(meal, entry.id, displayEntries.map { it.id }) },
                                    onDragEnd   = { drag.finish()?.let { ids -> vm.reorderEntries(ids) } },
                                    onDragCancel = { drag.cancel() },
                                    onDrag = { change, delta ->
                                        change.consume()
                                        drag.move(delta.y, rowHeightPx)
                                    }
                                )
                            }
                        )
                    }
                }
            }
            // Schnellzugriffe zum Hinzufügen stehen bewusst unter dem Tagebuch: wer die
            // App öffnet, will primär sehen was schon erfasst ist, nicht erst an
            // Vorschlägen vorbeiscrollen.
            if (quickAddFavorites.isNotEmpty()) {
                item {
                    QuickAddBar(
                        favorites = quickAddFavorites,
                        onQuickAdd = { food ->
                            val grams = FoodPortionPresets.forFood(food).firstOrNull()?.grams
                                ?: food.servingSize.takeIf { it > 0f } ?: 100f
                            val meal = defaultMealForNow()
                            vm.quickAddFavorite(food, grams, meal) { entry ->
                                scope.launch {
                                    val result = snackbarHostState.showSnackbar(
                                        message = "\"${food.name}\" (${grams.toInt()} g) hinzugefügt",
                                        actionLabel = "Rückgängig",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) vm.deleteEntry(entry)
                                }
                            }
                        }
                    )
                }
            }
            if (recipesState.recipes.isNotEmpty()) {
                item {
                    RecipeQuickAddBar(
                        recipes = recipesState.recipes,
                        onQuickAdd = { recipe ->
                            val meal = defaultMealForNow()
                            vm.addRecipeAsMeal(recipe, 1f, meal)
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    message = "\"${recipe.title}\" hinzugefügt",
                                    duration = SnackbarDuration.Short
                                )
                            }
                        }
                    )
                }
            }
        }
        } // AdaptiveContent
    }

    if (showAddSheet) AddFoodSheet(
        vm = vm,
        initialMeal = addSheetMeal ?: initialMeal,
        autoOpenScanner = scannerPending,
        onNavigateToPhotoScan = {
            showAddSheet = false
            onNavigateToPhotoScan(addSheetMeal ?: initialMeal ?: defaultMealForNow())
        },
        onNavigateToLabelScan = { barcode ->
            showAddSheet = false
            onNavigateToLabelScan(barcode)
        },
        onNavigateToManualProduct = { barcode ->
            showAddSheet = false
            onNavigateToManualProduct(barcode)
        },
        onDismiss = { showAddSheet = false; addSheetMeal = null; scannerPending = false }
    )

    detailEntry?.let { entry ->
        // Immer den aktuellen Eintrag aus dem State nehmen (nicht die evtl. veraltete
        // Closure-Referenz), damit ein Makro-Override sofort sichtbar wird.
        val liveEntry = state.entries.firstOrNull { it.id == entry.id } ?: entry
        val foodItem by vm.entryDetailFood.collectAsStateWithLifecycle()
        val detailRecipe by vm.entryDetailRecipe.collectAsStateWithLifecycle()
        EntryDetailSheet(
            entry     = liveEntry,
            foodItem  = foodItem,
            recipe    = detailRecipe,
            onEdit    = { editEntry = liveEntry; detailEntry = null; vm.clearEntryDetail() },
            onEditMacro = { field -> macroEditField = field },
            onSaveAmount = { newAmount ->
                // Blatt schliessen, sonst verdeckt es die «Rückgängig»-Leiste.
                detailEntry = null; vm.clearEntryDetail()
                updateAmountWithUndo(liveEntry, newAmount)
            },
            onCapturePhoto = { photoEntry = liveEntry },
            onDismiss = { detailEntry = null; vm.clearEntryDetail() }
        )
        macroEditField?.let { field ->
            MacroEditSheet(
                entry = liveEntry,
                field = field,
                onSave = { newValue -> vm.setGlobalMacroOverride(liveEntry, field, newValue); macroEditField = null },
                onRemoveOverride = { vm.clearGlobalOverride(liveEntry); macroEditField = null },
                onDismiss = { macroEditField = null }
            )
        }
    }

    photoEntry?.let { target ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { photoEntry = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            PhotoCaptureScreen(
                title = "Foto zum Eintrag",
                instructions = "Essen fotografieren – das Bild bleibt am Eintrag",
                onPhotoCaptured = { bitmap ->
                    vm.attachEntryPhoto(target, bitmap)
                    photoEntry = null
                },
                onNavigateBack = { photoEntry = null }
            )
        }
    }

    scheduleEntry?.let { entry ->
        EntryScheduleSheet(
            entry = entry,
            currentDate = state.selectedDate,
            onDismiss = { scheduleEntry = null },
            onMove = { date, meal ->
                vm.moveEntry(entry, date, meal) {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            "Verschoben auf ${date.format(MOVED_DATE_FMT)} · ${meal.label()}"
                        )
                    }
                }
                scheduleEntry = null
            },
            onCopyDays = { days, start, meal, includeStart ->
                vm.copyEntryToDays(entry, days, start, meal, includeStart) { n ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (n > 0) "$n× „${entry.foodName}“ kopiert" else "Nichts kopiert"
                        )
                    }
                }
                scheduleEntry = null
            }
        )
    }

    scheduleMeal?.let { meal ->
        MealCopySheet(
            meal = meal,
            sourceDate = state.selectedDate,
            onDismiss = { scheduleMeal = null },
            onConfirm = { days ->
                vm.copyMealToDays(meal, state.selectedDate, days, includeStart = false) { n ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (n > 0) "$n Einträge auf $days Tage verteilt" else "Keine Einträge"
                        )
                    }
                }
                scheduleMeal = null
            }
        )
    }

    editEntry?.let { entry ->
        EditEntryDialog(
            entry    = entry,
            vm       = vm,
            onSave   = { newAmount -> editEntry = null; updateAmountWithUndo(entry, newAmount) },
            onDelete = {
                editEntry = null
                vm.deleteEntry(entry)
                showUndo("\"${entry.foodName}\" gelöscht") { vm.restoreEntry(entry) }
            },
            onDismiss = { editEntry = null }
        )
    }
}

@Composable
private fun RecipeQuickAddBar(recipes: List<Recipe>, onQuickAdd: (Recipe) -> Unit) {
    Column(Modifier.padding(top = NutriSpacing.xs, bottom = NutriSpacing.xs)) {
        Text(
            "\uD83C\uDF73 Rezepte",
            fontWeight = FontWeight.SemiBold,
            fontSize = NutriFont.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = NutriSpacing.lg)
                .padding(bottom = NutriSpacing.sm)
        )
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = NutriSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
        ) {
            recipes.take(10).forEach { recipe ->
                Column(
                    Modifier
                        .clip(RoundedCornerShape(NutriRadius.md))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f))
                        .clickable { onQuickAdd(recipe) }
                        .padding(horizontal = NutriSpacing.md, vertical = NutriSpacing.sm)
                        .widthIn(max = 110.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        recipe.title,
                        fontSize = NutriFont.Small,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    recipe.totalCalories?.let { total ->
                        val per = (total / recipe.servings.coerceAtLeast(1)).toInt()
                        Text(
                            "$per kcal/Port.",
                            fontSize = NutriFont.Caption,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAddBar(favorites: List<FoodItem>, onQuickAdd: (FoodItem) -> Unit) {
    Column(Modifier.padding(top = NutriSpacing.xs, bottom = NutriSpacing.xs)) {
        Text(
            "\u26A1 Schnell hinzufügen",
            fontWeight = FontWeight.SemiBold,
            fontSize = NutriFont.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = NutriSpacing.lg)
                .padding(bottom = NutriSpacing.sm)
        )
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = NutriSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
        ) {
            favorites.take(10).forEach { food ->
                Column(
                    Modifier
                        .clip(RoundedCornerShape(NutriRadius.md))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f))
                        .clickable { onQuickAdd(food) }
                        .padding(horizontal = NutriSpacing.md, vertical = NutriSpacing.sm)
                        .widthIn(max = 110.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        food.name,
                        fontSize = NutriFont.Small,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        "${food.calories?.toInt() ?: "–"} kcal/100g",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateNavigator(
    date: LocalDate,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPick: (LocalDate) -> Unit = {},
    onCopyYesterday: (() -> Unit)? = null
) {
    var showPicker by remember { mutableStateOf(false) }
    val zone = java.time.ZoneId.systemDefault()

    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.sm, vertical = NutriSpacing.xs)
    ) {
        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically
        ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.Default.ChevronLeft, "Vorheriger Tag")
        }
        val label = when (date) {
            LocalDate.now()              -> "Heute"
            LocalDate.now().minusDays(1) -> "Gestern"
            LocalDate.now().plusDays(1)  -> "Morgen"
            else -> date.format(NAV_DATE_FMT)
        }
        TextButton(onClick = { showPicker = true }) {
            Icon(
                Icons.Default.CalendarMonth,
                contentDescription = "Kalender",
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Title)
        }
        // Planung bis 30 Tage in die Zukunft erlauben
        val maxFuture = LocalDate.now().plusDays(30)
        IconButton(onClick = onNext, enabled = date.isBefore(maxFuture)) {
            Icon(Icons.Default.ChevronRight, "Nächster Tag")
        }
        }
        // "Gestern übernehmen" als Icon-Button
        // im Navigator statt eigener volle Breite einnehmender Zeile darunter.
        if (onCopyYesterday != null) {
            IconButton(
                onClick = onCopyYesterday,
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Gestern übernehmen", modifier = Modifier.size(20.dp))
            }
        }
    }

    if (showPicker) {
        val initialMillis = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialMillis,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val d = java.time.Instant.ofEpochMilli(utcTimeMillis)
                        .atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    val max = LocalDate.now().plusDays(30)
                    val min = LocalDate.now().minusYears(2)
                    return !d.isAfter(max) && !d.isBefore(min)
                }
            }
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms ->
                        val picked = java.time.Instant.ofEpochMilli(ms)
                            .atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        onPick(picked)
                    }
                    showPicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("Abbrechen") }
            }
        ) {
            DatePicker(state = pickerState, title = {
                Text(
                    "Tag wählen",
                    modifier = Modifier.padding(start = 24.dp, top = 16.dp)
                )
            })
        }
    }
}

/** Kantenlänge des Vorschaubildes in der Tagebuchliste. Bewusst kleiner als die
 *  48dp-Trefferfläche: die Zeile selbst bleibt über heightIn antippbar, das Bild
 *  bestimmt nur noch die Zeilenhöhe – das war der grösste Platzfresser der Liste. */
private val DIARY_THUMB_SIZE = 38.dp

/** Farbakzent für Einträge ohne Foto: stabil aus dem Namen abgeleitet, damit dasselbe
 *  Produkt immer dieselbe Kachelfarbe hat. */
@Composable
private fun entryAccentColor(name: String): Color {
    val palette = listOf(
        NutriColors.protein, NutriColors.carbs, NutriColors.fat,
        NutriColors.fiber, NutriColors.info, NutriColors.water, NutriColors.activity
    )
    return palette[Math.floorMod(name.hashCode(), palette.size)]
}

/** Erste ein bis zwei Buchstaben als Notnagel, wenn weder Foto noch Emoji passen. */
internal fun entryInitials(name: String): String {
    val words = name.trim().split(' ', '-', '/').filter { it.isNotBlank() }
    if (words.isEmpty()) return "?"
    val first = words[0].first().uppercaseChar()
    val second = words.getOrNull(1)?.firstOrNull()?.uppercaseChar()
    return if (second != null && second.isLetter()) "$first$second" else first.toString()
}

/**
 * Vorschau eines Eintrags: Foto, sonst Emoji, sonst farbige Initialen-Kachel.
 * Dadurch hat jede Zeile ein Bild – das frühere neutrale Besteck-Icon liess viele
 * Zeilen leer wirken.
 */
@Composable
private fun EntryThumb(entry: DiaryEntry) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = RoundedCornerShape(NutriRadius.sm)
    val imageUrl = entry.snapshotImageUrl
    if (!imageUrl.isNullOrBlank()) {
        val coilModel: Any = when {
            imageUrl.startsWith("file://") ->
                File(imageUrl.removePrefix("file://")).takeIf { it.exists() } ?: imageUrl
            imageUrl.startsWith("/") && !imageUrl.startsWith("http") ->
                File(imageUrl).takeIf { it.exists() } ?: imageUrl
            else -> imageUrl
        }
        AsyncImage(
            model = coil.request.ImageRequest.Builder(context)
                .data(coilModel)
                .size(114) // 38.dp @3x – keine Full-Res-Thumbs in der Liste
                .crossfade(false)
                .build(),
            contentDescription = entry.foodName,
            modifier = Modifier.size(DIARY_THUMB_SIZE).clip(shape),
            contentScale = ContentScale.Crop
        )
        return
    }
    val emoji = remember(entry.foodName) { FoodEmoji.forName(entry.foodName) }
    val accent = entryAccentColor(entry.foodName)
    Box(
        modifier = Modifier
            .size(DIARY_THUMB_SIZE)
            .clip(shape)
            // Nur ein schwacher Farbschleier über der Kartenfläche: die Schrift darauf
            // bleibt onSurface, damit der Kontrast in Hell und Dunkel gesichert ist.
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        if (emoji != null) {
            Text(emoji, fontSize = NutriFont.Title)
        } else {
            Text(
                remember(entry.foodName) { entryInitials(entry.foodName) },
                fontSize = NutriFont.Small,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryEntryRow(
    entry: DiaryEntry,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSchedule: () -> Unit = {},
    onSaveTemplate: () -> Unit = {},
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier? = null
) {
    var showConfirm by remember { mutableStateOf(false) }
    var showActions by remember { mutableStateOf(false) }

    // Menge: recipeGrams hat Vorrang (Komponenten); sonst Portionen bei Rezept/Manual/
    // Portions-Heuristik (deckt auch den foodItemId=1-Bug ab); echtes Food → Gramm.
    val amountLabel = when {
        entry.recipeGrams != null && entry.recipeGrams >= 1f ->
            "${entry.recipeGrams!!.toInt()} g"
        entry.isRecipeEntry || entry.isManualEntry || entry.isPortionTracked ->
            recipeAmountLabel(entry)
        else -> "${entry.amountGrams.toInt()} g"
    }

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> showConfirm = true
                SwipeToDismissBoxValue.StartToEnd -> showActions = true
                else -> Unit
            }
            false
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = 3.dp),
        backgroundContent = {
            // Links wischen = löschen, rechts wischen = Aktionen. Beide Symbole liegen
            // fest im Hintergrund, damit kein Zustand der Wischrichtung nötig ist.
            Row(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = NutriSpacing.lg),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.MoreHoriz, "Aktionen",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    Icons.Default.DeleteOutline, "Löschen",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    ) {
        Card(
            Modifier
                .fillMaxWidth()
                .heightIn(min = NutriTouchTarget.min)
                .then(dragHandleModifier ?: Modifier)
                .clickable { onEdit() },
            shape  = RoundedCornerShape(NutriRadius.md),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(NutriElevation.flat)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = NutriSpacing.sm, vertical = NutriSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EntryThumb(entry)
                Spacer(Modifier.width(NutriSpacing.sm))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.foodName,
                        fontWeight = FontWeight.Medium,
                        fontSize   = NutriFont.Body,
                        maxLines   = 1,
                        overflow   = TextOverflow.Ellipsis
                    )
                    Text(
                        amountLabel,
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(NutriSpacing.sm))
                // Nährwerte stehen im Detail-Sheet; in der Liste zählt die Kalorienzahl.
                Text(
                    "${entry.calories.toInt()} kcal",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = NutriFont.Body,
                    color = NutriColors.calories,
                    maxLines = 1
                )
            }
        }
    }

    if (showActions) {
        EntryActionsSheet(
            entry = entry,
            onEdit = { showActions = false; onEdit() },
            onSchedule = { showActions = false; onSchedule() },
            onSaveTemplate = { showActions = false; onSaveTemplate() },
            onDelete = { showActions = false; showConfirm = true },
            onDismiss = { showActions = false }
        )
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title   = { Text("Eintrag löschen?") },
            text    = { Text(entry.foodName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = { onDelete(); showConfirm = false }) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("Abbrechen") }
            }
        )
    }

    LaunchedEffect(showConfirm, showActions) {
        if (!showConfirm && !showActions) dismissState.reset()
    }
}

/** Aktionen zu einem Eintrag – ersetzt das frühere Drei-Punkte-Menü in jeder Zeile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryActionsSheet(
    entry: DiaryEntry,
    onEdit: () -> Unit,
    onSchedule: () -> Unit,
    onSaveTemplate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = NutriSpacing.lg)
        ) {
            Text(
                entry.foodName,
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.Title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.sm)
            )
            EntryActionRow(Icons.Default.Edit, "Menge bearbeiten", onEdit)
            EntryActionRow(Icons.Default.Event, "Verschieben / kopieren…", onSchedule)
            EntryActionRow(Icons.Default.BookmarkAdd, "Als Vorlage speichern", onSaveTemplate)
            EntryActionRow(
                Icons.Default.DeleteOutline, "Löschen", onDelete,
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun EntryActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = NutriTouchTarget.min)
            .clickable(onClick = onClick)
            .padding(horizontal = NutriSpacing.lg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(NutriTouchTarget.icon))
        Spacer(Modifier.width(NutriSpacing.md))
        Text(label, fontSize = NutriFont.Body, color = tint)
    }
}

// Zeilenhöhe = 38dp Bild + 2×4dp Innenabstand + 2×3dp Aussenabstand.
private const val DIARY_ROW_HEIGHT_DP = 54

/**
 * Laufende Umsortierung einer Mahlzeit. Hält die Reihenfolge nur während des
 * Ziehens; gespeichert wird erst beim Loslassen.
 */
@Stable
private class EntryDragState {
    var mealType by mutableStateOf<MealType?>(null)
        private set
    var entryId by mutableStateOf<Long?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    var order by mutableStateOf<List<Long>>(emptyList())
        private set

    fun start(meal: MealType, id: Long, ids: List<Long>) {
        mealType = meal
        entryId = id
        offset = 0f
        order = ids
    }

    fun move(deltaY: Float, rowHeightPx: Float) {
        val id = entryId ?: return
        offset += deltaY
        val from = order.indexOf(id)
        if (from < 0 || rowHeightPx <= 0f) return
        val to = (from + (offset / rowHeightPx).roundToInt()).coerceIn(0, order.lastIndex)
        if (to != from) {
            order = order.toMutableList().apply { add(to, removeAt(from)) }
            offset -= (to - from) * rowHeightPx
        }
    }

    /** @return die neue Reihenfolge, falls wirklich gezogen wurde */
    fun finish(): List<Long>? {
        val result = order.takeIf { entryId != null && it.isNotEmpty() }
        reset()
        return result
    }

    fun cancel() = reset()

    private fun reset() {
        mealType = null
        entryId = null
        offset = 0f
        order = emptyList()
    }
}

/**
 * Kurzanzeige für Makros pro Eintrag: ab 10 g gerundet, darunter eine Nachkommastelle.
 * Vorher wurde mit toInt() abgeschnitten – 0.8 g Ballaststoffe in 20 g Maiswaffeln wurden
 * so als "0" angezeigt, obwohl sie getrackt waren.
 */
internal fun fmtMacroShort(v: Float): String = when {
    v <= 0f -> "0"
    v >= 10f -> Math.round(v).toString()
    else -> "%.1f".format(v)
}
