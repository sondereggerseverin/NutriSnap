package ch.nutrisnap.app.ui.screens.settings

import ch.nutrisnap.app.ui.components.NutriCard
import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.data.api.GroqApiKey
import ch.nutrisnap.app.data.repository.FitnessGoal
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.domain.FudCalorieCalculator
import ch.nutrisnap.app.data.repository.UserProfile
import ch.nutrisnap.app.health.HealthConnectManager
import ch.nutrisnap.app.health.HealthConnectStatus
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import kotlinx.coroutines.launch
import androidx.datastore.preferences.core.edit
import ch.nutrisnap.app.ui.theme.AppTheme
import ch.nutrisnap.app.ui.theme.KEY_APP_THEME
import ch.nutrisnap.app.ui.theme.KEY_WATER_GOAL_ML
import ch.nutrisnap.app.ui.theme.KEY_WATER_TRACKER_ENABLED
import ch.nutrisnap.app.ui.theme.KEY_DAILY_WEIGHT_PROMPT
import ch.nutrisnap.app.ui.theme.KEY_INVENTORY_TAB_ENABLED
import ch.nutrisnap.app.ui.theme.KEY_AUTO_GERMAN_METRIC
import ch.nutrisnap.app.ui.theme.KEY_MANUAL_ACTIVITY_ENABLED
import ch.nutrisnap.app.ui.theme.KEY_AGGRESSIVE_SPORT_DAY
import ch.nutrisnap.app.ui.theme.KEY_RECIPE_GRID_DENSITY
import ch.nutrisnap.app.ui.theme.KEY_RECIPE_GRID_COLUMNS
import ch.nutrisnap.app.ui.theme.KEY_RECIPE_VIDEO_TRANSCRIPT
import ch.nutrisnap.app.ui.theme.KEY_MEAL_PHOTO_SUMMARY
import ch.nutrisnap.app.ui.theme.KEY_DISH_NAME_AI_ESTIMATE
import ch.nutrisnap.app.ui.theme.KEY_MICRO_NUTRIENT_FILL
import ch.nutrisnap.app.ui.theme.KEY_PRIORITY_NUTRIENTS
import ch.nutrisnap.app.domain.DEFAULT_PRIORITY_NUTRIENT_KEYS
import ch.nutrisnap.app.domain.DailyTargetCalculator
import ch.nutrisnap.app.domain.GoalMode
import ch.nutrisnap.app.domain.MAX_PRIORITY_NUTRIENTS
import ch.nutrisnap.app.ui.theme.KEY_GOAL_MODE
import ch.nutrisnap.app.ui.theme.KEY_MIN_TARGET_KCAL
import ch.nutrisnap.app.domain.MICRO_META
import ch.nutrisnap.app.domain.NRV_REFERENCE
import ch.nutrisnap.app.domain.parsePriorityNutrientKeys
import ch.nutrisnap.app.domain.serializePriorityNutrientKeys
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import ch.nutrisnap.app.utils.toDecimalOrNull
import ch.nutrisnap.app.utils.toInputText


/**
 * Ziele nach Fud AI (Mifflin/Katch, 6 Aktivitätsstufen, 7700 kcal/kg, Fett 0,8 g/kg).
 * @return kcal, proteinG, fatG, carbsG
 */
private fun computeGoals(
    weightKg: Float, heightCm: Int, ageYears: Int,
    activityFactor: Float, goal: FitnessGoal, sex: Sex,
    weeklyTargetLossKg: Float? = null
): Quadruple {
    val weekly = when (goal) {
        FitnessGoal.LOSE_WEIGHT -> -(weeklyTargetLossKg?.takeIf { it > 0f } ?: 0.5f)
        FitnessGoal.GAIN_WEIGHT -> (weeklyTargetLossKg?.takeIf { it > 0f } ?: 0.5f)
        FitnessGoal.BUILD_MUSCLE -> (weeklyTargetLossKg?.takeIf { it > 0f } ?: 0.25f)
        FitnessGoal.MAINTAIN, FitnessGoal.SPORT -> 0f
    }
    val g = FudCalorieCalculator.compute(
        weightKg = weightKg,
        heightCm = heightCm,
        ageYears = ageYears,
        sex = sex,
        activityFactor = activityFactor,
        weeklyChangeKg = weekly,
        bodyFatPercent = null
    )
    return Quadruple(g.calories, g.proteinG, g.fatG, g.carbsG)
}

/** Zulässiges Wasserziel, gleiche Grenzen wie auf Start und im Tagebuch. */
private val WATER_GOAL_RANGE_ML = 500..6000

/** Zulässige Untergrenze für das adaptive Tagesziel. */
private val MIN_TARGET_RANGE_KCAL =
    DailyTargetCalculator.MIN_TARGET_LOWER..DailyTargetCalculator.MIN_TARGET_UPPER

/** Einfaches 4-Tupel ohne Extra-Dependency. */
private data class Quadruple(
    val first: Int,
    val second: Float,
    val third: Float,
    val fourth: Float
)

/** Unterseiten im Mehr-Tab – Hub statt endloser Scroll-Liste. */
private enum class SettingsHubSection(
    val title: String,
    val subtitle: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Profile("Profil & Ziele", "Körper, Kalorien, Zielgewicht", Icons.Default.Person),
    Appearance("Darstellung", "Farben, Startseite, Rezepte", Icons.Default.Palette),
    AiImport("KI & Import", "Schätzung, Rezept-Import, Gerät", Icons.Default.AutoAwesome),
    Reminders("Erinnerungen", "Mahlzeiten, Rückblick, Vorrat", Icons.Default.Notifications),
    Health("Gesundheit", "Health Connect & Sport", Icons.Default.Favorite),
    Data("Daten & Sicherheit", "Listen, Backup, Sperre, Konto", Icons.Default.Storage),
}

@Composable
fun SettingsScreen(
    vm: SettingsViewModel = viewModel(),
    onNavigateToNotifSettings: () -> Unit = {},
    onNavigateToAnalysis: () -> Unit = {},
    onNavigateToExport: () -> Unit = {},
    onNavigateToCustomFoods: () -> Unit = {},
    onNavigateToIngredientDefaults: () -> Unit = {},
    onNavigateToMealTemplates: () -> Unit = {},
    onNavigateToYazioImport: () -> Unit = {},
    onNavigateToScan: () -> Unit = {},
    onNavigateToMealOrder: () -> Unit = {},
    onNavigateToShoppingList: () -> Unit = {},
    onNavigateToSupplements: () -> Unit = {},
    onNavigateToCrashLog: () -> Unit = {},
    onNavigateToWeightLog: () -> Unit = {},
    onLogout: () -> Unit = {}
) {
    val state   by vm.uiState.collectAsStateWithLifecycle()
    val reanalyze by vm.reanalyze.collectAsStateWithLifecycle()
    val profile  = state.profile

    var weightText  by remember(profile.weightKg)         { mutableStateOf(if (profile.weightKg > 0f) profile.weightKg.toInputText() else "") }
    var heightText  by remember(profile.heightCm)         { mutableStateOf(if (profile.heightCm > 0) profile.heightCm.toString() else "") }
    var ageText     by remember(profile.effectiveAgeYears)         { mutableStateOf(if (profile.effectiveAgeYears > 0) profile.effectiveAgeYears.toString() else "") }
    var calorieText by remember(profile.dailyCalorieGoal) { mutableStateOf(profile.dailyCalorieGoal.toString()) }
    var proteinText by remember(profile.proteinGoalG)     { mutableStateOf(profile.proteinGoalG.toInt().toString()) }
    var carbsText   by remember(profile.carbsGoalG)       { mutableStateOf(profile.carbsGoalG.toInt().toString()) }
    var fatText     by remember(profile.fatGoalG)         { mutableStateOf(profile.fatGoalG.toInt().toString()) }
    var activity    by remember(profile.activityFactor)   { mutableStateOf(profile.activityFactor) }
    var sex         by remember(profile.sex)               { mutableStateOf(profile.sex) }
    var applianceModelText by remember(profile.applianceModel) { mutableStateOf(profile.applianceModel) }
    var targetWeightText by remember(profile.targetWeightKg) { mutableStateOf(profile.targetWeightKg?.toInputText() ?: "") }
    var weeklyTargetLossText by remember(profile.weeklyTargetLossKg) { mutableStateOf(profile.weeklyTargetLossKg?.toInputText() ?: "") }
    // Die Ziel-Auswahl kommt jetzt aus dem Profil, statt bei jedem Öffnen auf "Halten"
    // zurückzufallen – vorher rechnete das Tagesziel deshalb immer mit Defizit.
    var selectedGoal by remember(profile.fitnessGoal) { mutableStateOf(profile.fitnessGoal) }
    var birthDateText by remember(profile.birthDateStr) {
        mutableStateOf(profile.birthDateStr?.let { formatBirthDateForInput(it) } ?: "")
    }
    var confirmReanalyze by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var pendingSync by remember { mutableStateOf(0) }
    var showSaved   by remember { mutableStateOf(false) }
    // Saveable: beim Zurückkommen aus einem Unterscreen (z. B. Gewichtsverlauf) offen bleiben.
    var section     by rememberSaveable { mutableStateOf<SettingsHubSection?>(null) }
    androidx.activity.compose.BackHandler(enabled = section != null) { section = null }

    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val weightRepo = remember { ch.nutrisnap.app.data.repository.WeightRepository(ch.nutrisnap.app.data.db.NutriDatabase.getInstance(context)) }
    var showWeightDialog by remember { mutableStateOf(false) }
    var latestWeightKg by remember { mutableStateOf<Float?>(null) }
    val prefs = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current
    val waterGoalPref = prefs?.get(KEY_WATER_GOAL_ML) ?: ch.nutrisnap.app.ui.theme.DEFAULT_WATER_GOAL_ML
    // null = unbearbeitet. Kein remember(waterGoalPref): der verzögert zurückkommende
    // gespeicherte Wert würde sonst beim Tippen die Eingabe überschreiben.
    var waterGoalInput by remember { mutableStateOf<String?>(null) }
    var minTargetInput by remember { mutableStateOf<String?>(null) }
    val minTargetPref = prefs?.get(KEY_MIN_TARGET_KCAL)
        ?: ch.nutrisnap.app.domain.AdaptiveTdeeCalculator.SAFETY_FLOOR_KCAL.toInt()
    val fixedGoal = prefs?.get(KEY_GOAL_MODE) == GoalMode.FIXED.name
    val currentThemeName = prefs?.get(ch.nutrisnap.app.ui.theme.KEY_APP_THEME) ?: AppTheme.HEALTH_TEAL.name
    val currentTheme = runCatching { AppTheme.valueOf(currentThemeName) }.getOrDefault(AppTheme.HEALTH_TEAL)

    fun applyGoal() {
        val w = weightText.toDecimalOrNull() ?: return
        val h = heightText.toIntOrNull()   ?: return
        val a = ageText.toIntOrNull()      ?: return
        val q = computeGoals(w, h, a, activity, selectedGoal, sex, weeklyTargetLossText.toDecimalOrNull())
        calorieText = q.first.toString()
        proteinText = q.second.toInt().toString()
        fatText     = q.third.toInt().toString()
        carbsText   = q.fourth.toInt().toString()
    }

    if (confirmReanalyze) {
        AlertDialog(
            onDismissRequest = { confirmReanalyze = false },
            title = { Text("Alle Rezepte neu analysieren?") },
            text = { Text("Die Nährwerte aller Rezepte werden neu berechnet. Das dauert einige Minuten und nutzt dein KI-Kontingent.") },
            confirmButton = {
                TextButton(onClick = { confirmReanalyze = false; vm.reanalyzeAllRecipes() }) { Text("Starten") }
            },
            dismissButton = { TextButton(onClick = { confirmReanalyze = false }) { Text("Abbrechen") } }
        )
    }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Abmelden?") },
            text = {
                Text(
                    "Deine Daten bleiben auf diesem Gerät." +
                        if (pendingSync > 0) " $pendingSync Änderungen sind noch nicht in der Cloud. Sie werden nach der nächsten Anmeldung gesendet." else ""
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; onLogout() }) { Text("Abmelden") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Abbrechen") } }
        )
    }

    val window = ch.nutrisnap.app.ui.rememberWindowInfo()
    ch.nutrisnap.app.ui.AdaptiveContent(window = window) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)
    ) {
        // ── Header ──────────────────────────────────────────────────────────
        if (section == null) {
            Text(
                "Mehr",
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.Display
            )
            Text(
                "Einstellungen & Shortcuts",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.xs)
            ) {
                IconButton(onClick = { section = null }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
                }
                Column {
                    Text(section!!.title, fontWeight = FontWeight.Bold, fontSize = NutriFont.Headline)
                    Text(
                        section!!.subtitle,
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        when (section) {
            null -> {
                // ── Hub: 2 Spalten Phone, 3 auf Tablet ───────────────────────
                val hubCols = window.settingsHubColumns
                SettingsHubSection.entries.chunked(hubCols).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(NutriSpacing.md)
                    ) {
                        row.forEach { s ->
                            SettingsHubTile(
                                section = s,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    // Erinnerungen sind ein eigener Screen mit Zeitauswahl.
                                    if (s == SettingsHubSection.Reminders) onNavigateToNotifSettings()
                                    else section = s
                                }
                            )
                        }
                        repeat(hubCols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // Schnellzugriff unten
                Text(
                    "Schnellzugriff",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = NutriFont.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = NutriSpacing.sm)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                    OutlinedButton(onClick = onNavigateToScan, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PhotoCamera, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan", fontSize = NutriFont.Small)
                    }
                    OutlinedButton(onClick = onNavigateToShoppingList, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.ShoppingCart, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Einkauf", fontSize = NutriFont.Small)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                    OutlinedButton(onClick = onNavigateToAnalysis, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Insights, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auswertung", fontSize = NutriFont.Small)
                    }
                    OutlinedButton(onClick = onNavigateToSupplements, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Medication, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Supplements", fontSize = NutriFont.Small)
                    }
                }
            }

            SettingsHubSection.Appearance -> {
                SettingsCard(title = "App-Design", icon = Icons.Default.Palette) {
                    val themeMode = prefs?.get(ch.nutrisnap.app.ui.theme.KEY_THEME_MODE)
                        ?: ch.nutrisnap.app.ui.theme.ThemeMode.SYSTEM.name
                    Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                        ch.nutrisnap.app.ui.theme.ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode.name,
                                onClick = {
                                    scope.launch {
                                        context.notifDataStore.edit {
                                            it[ch.nutrisnap.app.ui.theme.KEY_THEME_MODE] = mode.name
                                        }
                                    }
                                },
                                label = { Text(mode.label, fontSize = NutriFont.Small) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    ThemePickerSection(
                        currentTheme = currentTheme,
                        onThemeSelected = { theme ->
                            scope.launch {
                                context.notifDataStore.edit { prefs ->
                                    prefs[ch.nutrisnap.app.ui.theme.KEY_APP_THEME] = theme.name
                                }
                            }
                        }
                    )
                }
                HomeCardsSettingsCard(
                    raw = prefs?.get(ch.nutrisnap.app.ui.theme.KEY_HOME_CARDS),
                    onChange = { value ->
                        scope.launch {
                            context.notifDataStore.edit { it[ch.nutrisnap.app.ui.theme.KEY_HOME_CARDS] = value }
                        }
                    }
                )
                SettingsCard(title = "Rezept-Übersicht", icon = Icons.Default.RestaurantMenu) {
                    val density4 = (prefs?.get(KEY_RECIPE_GRID_DENSITY) ?: 6) == 4
                    val cols3 = (prefs?.get(KEY_RECIPE_GRID_COLUMNS) ?: 2) >= 3
                    Text(
                        "Standard: 2 Spalten, Foto im 4:3-Format mit Titel und kcal pro Portion darunter. Optional 3 Spalten oder größere Kacheln.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    SettingsSwitchRow(
                        title = "3 Spalten",
                        subtitle = if (cols3) "Schmalere Kacheln, mehr pro Zeile" else "2 Spalten (Standard)",
                        checked = cols3,
                        onCheckedChange = { checked ->
                            scope.launch {
                                context.notifDataStore.edit {
                                    it[KEY_RECIPE_GRID_COLUMNS] = if (checked) 3 else 2
                                }
                            }
                        }
                    )
                    SettingsSwitchRow(
                        title = "Größere Kacheln",
                        subtitle = if (density4) "Größere Schrift, mehr Abstand" else "Kompakt (Standard)",
                        checked = density4,
                        onCheckedChange = { checked ->
                            scope.launch {
                                context.notifDataStore.edit {
                                    it[KEY_RECIPE_GRID_DENSITY] = if (checked) 4 else 6
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    val inventoryTabEnabled = prefs?.get(KEY_INVENTORY_TAB_ENABLED) ?: true
                    SettingsSwitchRow(
                        title = "Inventar-Tab",
                        subtitle = "Vorrat im Rezepte-Bereich oben anzeigen",
                        checked = inventoryTabEnabled,
                        onCheckedChange = { checked ->
                            scope.launch {
                                context.notifDataStore.edit { it[KEY_INVENTORY_TAB_ENABLED] = checked }
                            }
                        }
                    )
                }


                SettingsCard(title = "Tagebuch", icon = Icons.Default.MenuBook) {
                    OutlinedButton(onClick = onNavigateToMealOrder, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.DragHandle, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(NutriSpacing.xs)); Text("Reihenfolge der Mahlzeiten")
                    }
                }

                // ── Priority-Mikronährstoffe (Home) ──────────────────────────
                PriorityNutrientsSettingsCard(prefs = prefs, scope = scope, context = context)
            }

            SettingsHubSection.AiImport -> {
                SettingsCard(title = "Rezept-Import", icon = Icons.Default.Bolt) {
                    Text(
                        "Der Import läuft zeitbegrenzt. Reicht das Ergebnis nicht, gibt es danach den Button „Gründlicher“ – der nimmt sich die volle Zeit.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    val videoTranscript = prefs?.get(KEY_RECIPE_VIDEO_TRANSCRIPT) ?: false
                    SettingsSwitchRow(
                        title = "Video-Transkript (Whisper)",
                        subtitle = "Bei dünner Caption Audio/Video transkribieren (langsamer, Groq)",
                        checked = videoTranscript,
                        onCheckedChange = { checked ->
                            scope.launch {
                                context.notifDataStore.edit { it[KEY_RECIPE_VIDEO_TRANSCRIPT] = checked }
                            }
                        }
                    )
                }
                SettingsCard(title = "Übersetzung", icon = Icons.Default.Translate) {
                    val autoGerman = prefs?.get(KEY_AUTO_GERMAN_METRIC) ?: false
                    SettingsSwitchRow(
                        title = "Import: Deutsch + metrisch",
                        subtitle = "Neue Rezepte übersetzen und auf ml/g umrechnen",
                        checked = autoGerman,
                        onCheckedChange = { checked ->
                            scope.launch {
                                context.notifDataStore.edit { it[KEY_AUTO_GERMAN_METRIC] = checked }
                            }
                        }
                    )
                }
                // ── KI-Funktionen ──────────
                SettingsCard(title = "KI-Funktionen", icon = Icons.Default.AutoFixHigh) {
                    Text(
                        "Standardmässig an und einzeln abschaltbar. Die Werte sind Schätzungen.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    DesignToggleRow(
                        title = "Gericht aus Foto schätzen",
                        subtitle = "Name und Makros aus dem Tellerfoto",
                        key = KEY_MEAL_PHOTO_SUMMARY,
                        defaultOn = true,
                        prefs = prefs,
                        scope = scope,
                        context = context
                    )
                    DesignToggleRow(
                        title = "Gericht aus Namen schätzen",
                        subtitle = "z. B. „Tagliatelle mit …“ als ganzes Gericht",
                        key = KEY_DISH_NAME_AI_ESTIMATE,
                        defaultOn = true,
                        prefs = prefs,
                        scope = scope,
                        context = context
                    )
                    DesignToggleRow(
                        title = "Mikronährstoffe ergänzen",
                        subtitle = "Ballaststoffe und Vitamine bei Etikett-Scan und Referenz",
                        key = KEY_MICRO_NUTRIENT_FILL,
                        defaultOn = true,
                        prefs = prefs,
                        scope = scope,
                        context = context
                    )
                }
                // ── BYOK: eigener Groq-API-Key ───────────────────────────────
                SettingsCard(title = "Eigener Groq-API-Key (BYOK)", icon = Icons.Default.VpnKey) {
                    Text(
                        "Optional: eigenen Key von console.groq.com hinterlegen. Leer = App-Standard. " +
                            "Gilt für KI-Schätzung, Vision, Rezept-Parsing und Transkripte.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    var byokDraft by remember {
                        mutableStateOf("")
                    }
                    var byokStatus by remember { mutableStateOf<String?>(null) }
                    val userKeyPref = prefs?.get(GroqApiKey.KEY_USER_GROQ_API_KEY)?.trim().orEmpty()
                    val hasUserKey = userKeyPref.isNotBlank()
                    if (hasUserKey) {
                        Text(
                            "Aktiv: ${userKeyPref.take(4)}…${userKeyPref.takeLast(4)}",
                            fontSize = NutriFont.Small,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    OutlinedTextField(
                        value = byokDraft,
                        onValueChange = { byokDraft = it; byokStatus = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Groq API Key") },
                        placeholder = { Text("gsk_…") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    GroqApiKey.setUserKey(byokDraft)
                                    byokDraft = ""
                                    byokStatus = if (GroqApiKey.hasUserKey()) "Gespeichert" else "Leer – Standard aktiv"
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Speichern") }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    GroqApiKey.clearUserKey()
                                    byokDraft = ""
                                    byokStatus = "Standard-Key aktiv"
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = hasUserKey || byokDraft.isNotBlank()
                        ) { Text("Zurücksetzen") }
                    }
                    byokStatus?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.primary)
                    }
                }
                SettingsCard(title = "Backofen / Dampfgarer", icon = Icons.Default.Kitchen) {
                    Text(
                        "Optional: Modell hinterlegen, damit KI-Rezepte für Ofen/Dampfgarer echte Programme, Temperaturen und Zeiten deines Geräts nutzen.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.xs))
                    GoalField(
                        "Gerätemodell (z.B. V-ZUG Combi-Steam SL CSTSLc)",
                        applianceModelText,
                        KeyboardType.Text
                    ) { applianceModelText = it }
                    Spacer(Modifier.height(NutriSpacing.sm))
                    Button(
                        onClick = {
                            vm.save(profile.copy(applianceModel = applianceModelText.trim()))
                            showSaved = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(NutriRadius.md)
                    ) {
                        Icon(Icons.Default.Save, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm))
                        Text("Speichern")
                    }
                    if (showSaved) {
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(2000); showSaved = false }
                        Text(
                            "\u2713 Gespeichert",
                            color = NutriColors.calories,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                }
            }

            SettingsHubSection.Profile -> {
                SettingsCard(title = "Mein Ziel", icon = Icons.Default.Flag) {
                    Text(
                        "Was möchtest du erreichen?",
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                    Column(verticalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                        FitnessGoal.entries.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                                row.forEach { goal ->
                                    val selected = goal == selectedGoal
                                    FilterChip(
                                        selected = selected,
                                        onClick  = { selectedGoal = goal; applyGoal() },
                                        label = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.xs)
                                            ) {
                                                Text(goal.emoji, fontSize = NutriFont.BodyLarge)
                                                Text(goal.label, fontSize = NutriFont.Small)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor     = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    Text(
                        selectedGoal.desc,
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = NutriSpacing.xs)
                    )
                }

                SettingsCard(title = "Körperdaten", icon = Icons.Default.Person) {
                    Text(
                        "Geschlecht",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.xs))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val sexOptions = listOf(Sex.FEMALE to "Weiblich", Sex.MALE to "Männlich", Sex.UNSPECIFIED to "Keine Angabe")
                        sexOptions.forEach { (option, label) ->
                            FilterChip(
                                selected = sex == option,
                                onClick = { sex = option; applyGoal() },
                                label = { Text(label, fontSize = NutriFont.Small) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(Modifier.height(NutriSpacing.sm))
                    GoalField("Gewicht (kg)",  weightText, KeyboardType.Decimal) {
                        weightText = it; applyGoal()
                    }
                    GoalField("Grösse (cm)",   heightText, KeyboardType.Number) {
                        heightText = it; applyGoal()
                    }
                    GoalField("Geburtsdatum (TT.MM.JJJJ)", birthDateText, KeyboardType.Number) {
                        birthDateText = it
                        parseBirthDateInput(it)?.let { iso ->
                            ageText = java.time.Period.between(
                                java.time.LocalDate.parse(iso), java.time.LocalDate.now()
                            ).years.toString()
                            applyGoal()
                        }
                    }
                    if (parseBirthDateInput(birthDateText) == null) {
                        // Kein Geburtsdatum hinterlegt: Alter bleibt von Hand pflegbar.
                        GoalField("Alter (Jahre)", ageText, KeyboardType.Number) {
                            ageText = it; applyGoal()
                        }
                    } else {
                        Text(
                            "Alter: $ageText Jahre – zählt ab jetzt von selbst weiter.",
                            fontSize = NutriFont.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                SettingsCard(title = "Ernährungsziele", icon = Icons.Default.TrackChanges) {
                    Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                        listOf(GoalMode.ADAPTIVE to "Adaptiv", GoalMode.FIXED to "Fix").forEach { (mode, label) ->
                            FilterChip(
                                selected = fixedGoal == (mode == GoalMode.FIXED),
                                onClick = {
                                    scope.launch {
                                        context.notifDataStore.edit { it[KEY_GOAL_MODE] = mode.name }
                                    }
                                },
                                label = { Text(label, fontSize = NutriFont.Small) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        if (fixedGoal) "Dein Kalorienziel unten gilt jeden Tag gleich. Sport wird nicht dazugerechnet."
                        else "Das Ziel folgt deinem echten Verbrauch und deiner Aktivität. Kohlenhydrate und Fett ziehen mit, Protein bleibt gleich.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!fixedGoal) {
                        val minTargetText = minTargetInput ?: minTargetPref.toString()
                        GoalField("Mindestziel (kcal)", minTargetText, KeyboardType.Number) { input ->
                            minTargetInput = input
                            input.trim().toIntOrNull()?.takeIf { it in MIN_TARGET_RANGE_KCAL }?.let { kcal ->
                                scope.launch { context.notifDataStore.edit { it[KEY_MIN_TARGET_KCAL] = kcal } }
                            }
                        }
                        if (minTargetText.trim().toIntOrNull()?.let { it in MIN_TARGET_RANGE_KCAL } != true) {
                            Text(
                                "Bitte ${MIN_TARGET_RANGE_KCAL.first}–${MIN_TARGET_RANGE_KCAL.last} kcal eingeben. Bis dahin gelten $minTargetPref kcal.",
                                fontSize = NutriFont.Caption,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Text(
                        if (fixedGoal) "Vorschlag aus deinen Körperdaten – frei anpassbar."
                        else "Ausgangswerte aus deinen Körperdaten – Basis für die Makro-Verteilung.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.xs))
                    GoalField("Kalorienziel (kcal)",  calorieText, KeyboardType.Number) { calorieText = it }
                    GoalField("Proteinziel (g)",      proteinText, KeyboardType.Number) { proteinText = it }
                    Text(
                        "Fud-Formel: Protein nach Aktivität (0,8–2,2 g/kg, +0,2 bei Abnehmen), "
                            + "Fett 0,8 g/kg (mind. 20 % der Kalorien), KH = Rest. Mifflin-St Jeor + 6 Aktivitätsstufen.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    GoalField("Kohlenhydratziel (g)", carbsText,   KeyboardType.Number) { carbsText   = it }
                    GoalField("Fettziel (g)",         fatText,     KeyboardType.Number) { fatText     = it }
                    Text(
                        "Ballaststoffe: ${profile.fiberGoalG.toInt()} g/Tag (D-A-CH-Richtwert)",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    val waterGoalText = waterGoalInput ?: waterGoalPref.toString()
                    GoalField("Wasserziel (ml)", waterGoalText, KeyboardType.Number) { input ->
                        waterGoalInput = input
                        // Wie die Schalter darunter: gültige Werte gelten sofort.
                        input.trim().toIntOrNull()?.takeIf { it in WATER_GOAL_RANGE_ML }?.let { ml ->
                            scope.launch { context.notifDataStore.edit { it[KEY_WATER_GOAL_ML] = ml } }
                        }
                    }
                    if (waterGoalText.trim().toIntOrNull()?.let { it in WATER_GOAL_RANGE_ML } != true) {
                        Text(
                            "Bitte ${WATER_GOAL_RANGE_ML.first}–${WATER_GOAL_RANGE_ML.last} ml eingeben. Bis dahin gelten $waterGoalPref ml.",
                            fontSize = NutriFont.Caption,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    val waterEnabled = prefs?.get(KEY_WATER_TRACKER_ENABLED) ?: true
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Wasser-Anzeige", fontWeight = FontWeight.Medium, fontSize = NutriFont.BodyLarge)
                            Text(
                                "Tracker auf Start & Tagebuch",
                                fontSize = NutriFont.Small,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = waterEnabled,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    context.notifDataStore.edit { it[KEY_WATER_TRACKER_ENABLED] = checked }
                                }
                            }
                        )
                    }
                    val dailyWeightPrompt = prefs?.get(KEY_DAILY_WEIGHT_PROMPT) ?: true
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Tägliche Gewichtsabfrage", fontWeight = FontWeight.Medium, fontSize = NutriFont.BodyLarge)
                            Text(
                                "Beim Öffnen der App, wenn heute noch kein Gewicht",
                                fontSize = NutriFont.Small,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dailyWeightPrompt,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    context.notifDataStore.edit { it[KEY_DAILY_WEIGHT_PROMPT] = checked }
                                }
                            }
                        )
                    }
                }

                SettingsCard(title = "Aktivitätslevel", icon = Icons.Default.DirectionsRun) {
                    ActivitySlider(value = activity) { activity = it; applyGoal() }
                }

                SettingsCard(title = "Zielgewicht & Prognose", icon = Icons.Default.Flag) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            scope.launch {
                                latestWeightKg = weightRepo.getLatest()?.weightKg
                                showWeightDialog = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Gewicht eintragen") }
                    Spacer(Modifier.height(NutriSpacing.xs))
                    androidx.compose.material3.OutlinedButton(
                        onClick = onNavigateToWeightLog,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Gewichtsverlauf (korrigieren / löschen)") }
                    Spacer(Modifier.height(NutriSpacing.xs))
                    if (showWeightDialog) {
                        ch.nutrisnap.app.ui.screens.home.WeightEntryDialog(
                            currentWeight = latestWeightKg,
                            onConfirm = { kg ->
                                scope.launch { weightRepo.logWeight(java.time.LocalDate.now(), kg) }
                                showWeightDialog = false
                            },
                            onDismiss = { showWeightDialog = false }
                        )
                    }
                    Text(
                        "Optional: Zielgewicht setzen, um zu sehen, wann du es bei deinem aktuellen Tempo erreichst.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.xs))
                    GoalField("Zielgewicht (kg)", targetWeightText, KeyboardType.Decimal) { targetWeightText = it }
                    Spacer(Modifier.height(NutriSpacing.xs))
                    GoalField("Wochenziel (kg/Woche, z.B. 0.5)", weeklyTargetLossText, KeyboardType.Decimal) {
                        weeklyTargetLossText = it; applyGoal()
                    }
                    Spacer(Modifier.height(NutriSpacing.xs))
                    GoalPrognosisPreview()
                }

                val previewProfile = profile.copy(
                    weightKg       = weightText.toDecimalOrNull() ?: profile.weightKg,
                    heightCm       = heightText.toIntOrNull()   ?: profile.heightCm,
                    ageYears       = ageText.toIntOrNull()      ?: profile.ageYears,
                    activityFactor = activity,
                    sex            = sex
                )
                previewProfile.computedTdee()?.let { tdee ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = RoundedCornerShape(NutriRadius.lg)
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(NutriSpacing.lg),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "Dein Gesamtumsatz (TDEE)",
                                    fontSize = NutriFont.Small,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "Basis für die Zielberechnung",
                                    fontSize = NutriFont.Caption,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                )
                            }
                            Text(
                                "${tdee.toInt()} kcal",
                                fontWeight = FontWeight.Bold,
                                fontSize = NutriFont.Title,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                val problems = ch.nutrisnap.app.domain.InputLimits.profileProblems(
                    weightText, heightText, ageText, calorieText, proteinText, carbsText, fatText
                ) + if (birthDateText.isNotBlank() && parseBirthDateInput(birthDateText) == null)
                    listOf("Geburtsdatum (TT.MM.JJJJ)") else emptyList()
                if (problems.isNotEmpty()) {
                    Text(
                        "Bitte prüfen: " + problems.joinToString(", "),
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    ch.nutrisnap.app.domain.InputLimits.macroKcalMismatch(
                        goalKcal = calorieText.trim().toIntOrNull() ?: 0,
                        proteinG = proteinText.toDecimalOrNull() ?: 0f,
                        carbsG = carbsText.toDecimalOrNull() ?: 0f,
                        fatG = fatText.toDecimalOrNull() ?: 0f
                    )?.let { macroKcal ->
                        Text(
                            "Hinweis: Deine Makroziele ergeben zusammen $macroKcal kcal, dein Kalorienziel ist $calorieText kcal.",
                            fontSize = NutriFont.Small,
                            color = NutriColors.warning
                        )
                    }
                }

                Button(
                    enabled = problems.isEmpty(),
                    onClick = {
                        // copy statt Neuaufbau: Felder ohne Eingabe hier (Körperfett, Ballaststoffziel …) bleiben.
                        vm.save(profile.copy(
                            // Ungültige Eingaben behalten den bisherigen Wert, statt ihn mit 0 zu überschreiben.
                            weightKg         = weightText.toDecimalOrNull()?.takeIf { it > 0f } ?: profile.weightKg,
                            heightCm         = heightText.toIntOrNull()?.takeIf { it > 0 } ?: profile.heightCm,
                            ageYears         = ageText.toIntOrNull()?.takeIf { it > 0 } ?: profile.ageYears,
                            dailyCalorieGoal = calorieText.toIntOrNull()?.takeIf { it > 0 } ?: profile.dailyCalorieGoal,
                            proteinGoalG     = proteinText.toDecimalOrNull() ?: profile.proteinGoalG,
                            carbsGoalG       = carbsText.toDecimalOrNull()   ?: profile.carbsGoalG,
                            fatGoalG         = fatText.toDecimalOrNull()     ?: profile.fatGoalG,
                            activityFactor   = activity,
                            sex              = sex,
                            applianceModel   = applianceModelText.trim(),
                            targetWeightKg     = if (targetWeightText.isBlank()) null
                                else targetWeightText.toDecimalOrNull() ?: profile.targetWeightKg,
                            weeklyTargetLossKg = if (weeklyTargetLossText.isBlank()) null
                                else weeklyTargetLossText.toDecimalOrNull() ?: profile.weeklyTargetLossKg,
                            birthDateStr       = parseBirthDateInput(birthDateText),
                            fitnessGoal        = selectedGoal
                        ))
                        showSaved = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(NutriRadius.md)
                ) {
                    Icon(Icons.Default.Save, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text("Speichern")
                }

                if (showSaved) {
                    LaunchedEffect(Unit) { kotlinx.coroutines.delay(2000); showSaved = false }
                    Text(
                        "\u2713 Gespeichert",
                        color = NutriColors.calories,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }

            // Öffnet direkt den eigenen Screen, siehe Hub-Kachel.
            SettingsHubSection.Reminders -> Unit

            SettingsHubSection.Health -> {
                HealthConnectCard()
                ManualActivitySettingsCard()
                AggressiveSportDayCard()
            }

            SettingsHubSection.Data -> {
                SettingsCard(title = "Deine Listen", icon = Icons.Default.Bookmark) {
                    Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                        OutlinedButton(onClick = onNavigateToCustomFoods, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Restaurant, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(NutriSpacing.xs)); Text("Lebensmittel", fontSize = NutriFont.Small)
                        }
                        OutlinedButton(onClick = onNavigateToMealTemplates, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Bookmark, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(NutriSpacing.xs)); Text("Vorlagen", fontSize = NutriFont.Small)
                        }
                    }
                    Spacer(Modifier.height(NutriSpacing.sm))
                    OutlinedButton(onClick = onNavigateToIngredientDefaults, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.QrCodeScanner, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(NutriSpacing.xs)); Text("Zutaten-Standards (Barcode)")
                    }
                    OutlinedButton(onClick = onNavigateToSupplements, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Medication, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(NutriSpacing.xs)); Text("Supplements")
                    }
                }
                SettingsCard(title = "Backup & Import", icon = Icons.Default.Storage) {
                    Button(onClick = onNavigateToExport, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm)); Text("Backup & Export")
                    }
                    OutlinedButton(onClick = onNavigateToYazioImport, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.UploadFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm)); Text("Yazio-Daten importieren")
                    }
                }
                DataCleanupSection()
                SettingsCard(title = "Wartung", icon = Icons.Default.Build) {
                    OutlinedButton(
                        onClick = { if (!reanalyze.running) confirmReanalyze = true },
                        enabled = !reanalyze.running,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AutoFixHigh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm))
                        Text(
                            if (reanalyze.running) {
                                val t = reanalyze.total.coerceAtLeast(1)
                                "Analysiere ${reanalyze.done}/$t …"
                            } else {
                                "Alle Rezepte neu analysieren"
                            }
                        )
                    }
                    if (reanalyze.running && reanalyze.currentTitle.isNotBlank()) {
                        Text(
                            reanalyze.currentTitle,
                            fontSize = NutriFont.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    reanalyze.finishedOk?.let { n ->
                        Text(
                            "✓ $n Rezepte aktualisiert (Standards, Fiber, KI)",
                            fontSize = NutriFont.Small,
                            color = NutriColors.calories,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { vm.clearReanalyzeMessage() }
                                .padding(top = 4.dp)
                        )
                    }
                    reanalyze.error?.let { err ->
                        Text(
                            "Fehler: $err",
                            fontSize = NutriFont.Small,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .clickable { vm.clearReanalyzeMessage() }
                                .padding(top = 4.dp)
                        )
                    }
                    OutlinedButton(onClick = onNavigateToCrashLog, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.BugReport, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm)); Text("Absturzprotokoll")
                    }
                SettingsCard(title = "Sicherheit & Konto", icon = Icons.Default.Lock) {
                    SettingsSwitchRow(
                        title = "Biometrie-Sperre",
                        subtitle = "App mit Fingerabdruck oder Geräte-PIN entsperren",
                        checked = prefs?.get(KEY_BIOMETRIC_LOCK) ?: false,
                        onCheckedChange = { checked ->
                            scope.launch { context.notifDataStore.edit { it[KEY_BIOMETRIC_LOCK] = checked } }
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                pendingSync = ch.nutrisnap.app.data.db.NutriDatabase.getInstance(context)
                                    .syncQueueDao().pendingCountOnce()
                                confirmLogout = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Logout, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(NutriSpacing.sm)); Text("Abmelden")
                    }
                }
                }
            }
        }

        Spacer(Modifier.height(NutriSpacing.xxxl))
    }
    } // AdaptiveContent
}

@Composable
private fun SettingsHubTile(
    section: SettingsHubSection,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = 96.dp),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(NutriSpacing.md),
            verticalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    section.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(section.title, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge)
            Text(
                section.subtitle,
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 14.sp
            )
        }
    }
}

/** Karten der Startseite ein-/ausblenden und sortieren. */
@Composable
private fun HomeCardsSettingsCard(raw: String?, onChange: (String) -> Unit) {
    // Lokaler Stand, damit schnelles Tippen nicht auf den gespeicherten Wert warten muss.
    var cards by remember { mutableStateOf(ch.nutrisnap.app.ui.theme.parseHomeCards(raw)) }
    LaunchedEffect(raw) { cards = ch.nutrisnap.app.ui.theme.parseHomeCards(raw) }
    fun update(next: List<Pair<ch.nutrisnap.app.ui.theme.HomeCard, Boolean>>) {
        cards = next
        onChange(ch.nutrisnap.app.ui.theme.serializeHomeCards(next))
    }
    fun swap(a: Int, b: Int) = update(cards.toMutableList().apply { val x = this[a]; this[a] = this[b]; this[b] = x })

    SettingsCard(title = "Startseite", icon = Icons.Default.Home) {
        Text(
            "Tagesring und Mahlzeiten stehen immer oben. Den Rest ordnest du selbst.",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column {
            cards.forEachIndexed { index, (card, visible) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(card.label, fontSize = NutriFont.Body, modifier = Modifier.weight(1f))
                    IconButton(onClick = { swap(index, index - 1) }, enabled = index > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, "${card.label} nach oben")
                    }
                    IconButton(onClick = { swap(index, index + 1) }, enabled = index < cards.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, "${card.label} nach unten")
                    }
                    Switch(
                        checked = visible,
                        onCheckedChange = { on -> update(cards.map { if (it.first == card) card to on else it }) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = NutriFont.BodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Design-Backlog-Toggle: liest/schreibt Boolean-Preference mit explizitem Default.
 *
 * Optimistischer UI-State: DataStore-Writes sind asynchron; ohne lokalen State
 * sprang der Switch oft zurück, bis der Flow neu emittierte.
 */
@Composable
private fun DesignToggleRow(
    title: String,
    subtitle: String,
    key: androidx.datastore.preferences.core.Preferences.Key<Boolean>,
    defaultOn: Boolean,
    prefs: androidx.datastore.preferences.core.Preferences?,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context
) {
    val stored = prefs?.get(key) ?: defaultOn
    var checked by remember(key.name) { mutableStateOf(stored) }
    LaunchedEffect(stored) { checked = stored }
    SettingsSwitchRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = { newValue ->
            checked = newValue
            scope.launch {
                context.notifDataStore.edit { it[key] = newValue }
            }
        }
    )
}

@Composable
fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    NutriCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(NutriSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
            ) {
                Icon(
                    icon, null,
                    Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
            }
            content()
        }
    }
}

/** "13.12.2006" → "2006-12-13"; alles andere ergibt null. */
internal fun parseBirthDateInput(input: String): String? {
    val cleaned = input.trim().replace('/', '.').replace('-', '.')
    val parts = cleaned.split('.').filter { it.isNotBlank() }
    if (parts.size != 3) return null
    val day = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val year = parts[2].toIntOrNull() ?: return null
    if (year < 1900 || year > java.time.LocalDate.now().year) return null
    val date = runCatching { java.time.LocalDate.of(year, month, day) }.getOrNull() ?: return null
    if (date.isAfter(java.time.LocalDate.now())) return null
    return date.toString()
}

/** Umgekehrter Weg für das Eingabefeld. */
internal fun formatBirthDateForInput(iso: String): String =
    runCatching {
        val d = java.time.LocalDate.parse(iso)
        "%02d.%02d.%04d".format(d.dayOfMonth, d.monthValue, d.year)
    }.getOrDefault("")

@Composable
fun GoalField(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Number,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(NutriRadius.md)
    )
}

@Composable
fun ActivitySlider(value: Float, onValueChange: (Float) -> Unit) {
    // Fud AI: 1.2 / 1.375 / 1.465 / 1.55 / 1.725 / 1.9
    val levels = FudCalorieCalculator.ACTIVITY_LEVELS.map { it.multiplier to it.labelDe }
    val snapped = FudCalorieCalculator.nearestActivity(value).multiplier
    val currentLabel = levels.minByOrNull { kotlin.math.abs(it.first - value) }?.second ?: ""
    Column(verticalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
        Text(
            "$currentLabel · Faktor ${"%.3f".format(snapped).trimEnd('0').trimEnd('.')}",
            fontSize = NutriFont.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Slider(
            value = value.coerceIn(1.2f, 1.9f),
            onValueChange = { raw ->
                onValueChange(FudCalorieCalculator.nearestActivity(raw).multiplier)
            },
            valueRange = 1.2f..1.9f,
            steps = 4, // 6 Stufen → 5 Intervalle → 4 steps
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Sitzend", fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Extrem", fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


/** Auswahlkandidaten: Fiber + alle NRV-Nährstoffe mit Meta-Label. */
private val PRIORITY_NUTRIENT_CANDIDATES: List<String> =
    (listOf("fiber") + NRV_REFERENCE.keys.toList())
        .filter { MICRO_META.containsKey(it) }
        .distinct()
        .sortedBy { MICRO_META[it]?.first ?: it }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PriorityNutrientsSettingsCard(
    prefs: androidx.datastore.preferences.core.Preferences?,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context
) {
    val selected = remember(prefs) {
        parsePriorityNutrientKeys(prefs?.get(KEY_PRIORITY_NUTRIENTS)).toMutableStateList()
    }
    // Sync when DataStore updates from outside
    LaunchedEffect(prefs?.get(KEY_PRIORITY_NUTRIENTS)) {
        val parsed = parsePriorityNutrientKeys(prefs?.get(KEY_PRIORITY_NUTRIENTS))
        if (selected.toList() != parsed) {
            selected.clear()
            selected.addAll(parsed)
        }
    }

    fun persist(keys: List<String>) {
        scope.launch {
            context.notifDataStore.edit {
                it[KEY_PRIORITY_NUTRIENTS] = serializePriorityNutrientKeys(keys)
            }
        }
    }

    SettingsCard(title = "Nährstoffe im Blick", icon = Icons.Default.Visibility) {
        Text(
            "Bis zu $MAX_PRIORITY_NUTRIENTS Nährstoffe auf dem Home-Screen. Ampel zeigt den Tagesfortschritt.",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "${selected.size} / $MAX_PRIORITY_NUTRIENTS ausgewählt",
            fontSize = NutriFont.Small,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PRIORITY_NUTRIENT_CANDIDATES.forEach { key ->
                val label = MICRO_META[key]?.first?.substringBefore(" (") ?: key
                val isOn = key in selected
                FilterChip(
                    selected = isOn,
                    onClick = {
                        if (isOn) {
                            if (selected.size <= 1) return@FilterChip // mindestens einer
                            selected.remove(key)
                            persist(selected.toList())
                        } else {
                            if (selected.size >= MAX_PRIORITY_NUTRIENTS) return@FilterChip
                            selected.add(key)
                            persist(selected.toList())
                        }
                    },
                    label = { Text(label, fontSize = NutriFont.Small) },
                    enabled = isOn || selected.size < MAX_PRIORITY_NUTRIENTS
                )
            }
        }
        TextButton(
            onClick = {
                selected.clear()
                selected.addAll(DEFAULT_PRIORITY_NUTRIENT_KEYS)
                persist(DEFAULT_PRIORITY_NUTRIENT_KEYS)
            }
        ) {
            Text("Standard wiederherstellen", fontSize = NutriFont.Small)
        }
    }
}
