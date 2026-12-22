package ch.nutrisnap.app.ui.screens.diary

import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.components.FoodThumbFallback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.data.model.*
import ch.nutrisnap.app.domain.EntryPlausibilityChecker
import ch.nutrisnap.app.domain.EverydayServingSizes
import ch.nutrisnap.app.domain.FoodPortionPresets
import androidx.compose.ui.platform.LocalContext
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.components.EmptyState
import ch.nutrisnap.app.ui.components.SectionHeader
import ch.nutrisnap.app.ui.components.VoiceInputButton
import ch.nutrisnap.app.ui.components.rememberNutriButtonStyle
import ch.nutrisnap.app.ui.screens.barcode.BarcodeScannerScreen
import ch.nutrisnap.app.ui.theme.NutriColors
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.layout.ContentScale
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import java.time.LocalTime
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import ch.nutrisnap.app.utils.toDecimalOrNull

/** Pattern-Parsing ist teuer – Formatter einmal pro Datei, nicht pro Rekomposition. */

// Aus AddFoodSheet herausgelöst: die Datei war mit rund 1750 Zeilen die grösste
// Oberfläche im Projekt und bei jeder Änderung unübersichtlich.

@Composable
internal fun AiEstimateTab(
    vm: DiaryViewModel,
    initialMeal: MealType? = null,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<FoodItem?>(null) }
    var multiItems by remember {
        mutableStateOf<List<ch.nutrisnap.app.data.api.GroqFoodEstimatorApi.MealParseItem>>(emptyList())
    }
    var sourceLabel by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var amountText by remember { mutableStateOf("100") }
    var selectedMeal by remember { mutableStateOf(initialMeal ?: defaultMealForNow()) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefs = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current
    val dishAiEnabled = prefs?.get(ch.nutrisnap.app.ui.theme.KEY_DISH_NAME_AI_ESTIMATE) ?: true

    fun runEstimate(name: String) {
        val q = name.trim()
        if (q.length < 2) return
        scope.launch {
            isLoading = true
            errorMsg = null
            result = null
            multiItems = emptyList()
            val estimator = ch.nutrisnap.app.data.api.GroqFoodEstimatorApi
            // 0) Multi-Item-Mahlzeit («2 Eier, Latte, 30g Hafer») → Review vor dem Speichern
            if (estimator.looksLikeMultiItemMeal(q)) {
                val parsed = runCatching { estimator.parseMealDescription(q) }.getOrNull()
                if (parsed != null && parsed.items.size >= 2) {
                    multiItems = parsed.items
                    parsed.mealType?.let { selectedMeal = it }
                    sourceLabel = "KI-Mahlzeit (${parsed.items.size} Positionen) – vor dem Speichern prüfen"
                    isLoading = false
                    return@launch
                }
            }
            // 1) Lokale Referenz (USDA-nah) – nichts erfinden
            val local = ch.nutrisnap.app.domain.IngredientNutritionDatabase.lookup(q)
            if (local != null) {
                result = FoodItem(
                    name = q,
                    brand = "Referenzdatenbank",
                    calories = local.calories,
                    protein = local.protein,
                    carbs = local.carbs,
                    fat = local.fat,
                    fiber = local.fiber,
                    servingSize = 100f,
                    servingUnit = "g",
                    source = FoodSource.MANUAL,
                    completenessScore = 80
                )
                sourceLabel = "Lokale Referenz (USDA-nah)"
                amountText = "100"
                isLoading = false
                return@launch
            }
            // 2) Gerichtsname → Portionsschätzung (wenn Toggle an)
            if (dishAiEnabled && estimator.looksLikeDish(q)) {
                val dish = runCatching { estimator.estimateDish(q) }.getOrNull()
                if (dish != null) {
                    result = dish
                    sourceLabel = "KI-Gerichtsschätzung (1 Portion, nicht verifiziert)"
                    amountText = dish.servingSize.toInt().coerceIn(50, 1500).toString()
                    isLoading = false
                    return@launch
                }
            }
            // 3) KI-Schätzung pro 100g (Einzelzutat)
            val estimated = runCatching { estimator.estimate(q) }.getOrNull()
            if (estimated != null) {
                result = estimated
                sourceLabel = "KI-Schätzung (nicht verifiziert)"
                amountText = "100"
            } else {
                errorMsg = if (estimator.looksLikeDish(q)) {
                    "Gericht konnte nicht geschätzt werden – Foto-Scan oder Rezept-Import nutzen."
                } else {
                    "Keine Schätzung möglich – probiere Suche oder Manuell."
                }
            }
            isLoading = false
        }
    }

    // Kein eigenes verticalScroll: Parent-Column in AddFoodSheet scrollt bereits
    // (nested verticalScroll → IllegalStateException: infinity max height).
    Column(
        verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)
    ) {
        Text(
            "Sprechen oder tippen: einzelnes Lebensmittel, Gericht oder ganze Mahlzeit (z.B. «2 Eier und Latte»)",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Was hast du gegessen?") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { runEstimate(query) }
                ),
                trailingIcon = {
                    IconButton(
                        onClick = { runEstimate(query) },
                        enabled = query.trim().length >= 2 && !isLoading
                    ) {
                        if (isLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.AutoAwesome, "Schätzen")
                    }
                }
            )
            VoiceInputButton(
                enabled = !isLoading,
                prompt = "Was hast du gegessen?",
                onResult = { spoken ->
                    query = spoken
                    // Text bleibt editierbar; Schätzung manuell oder sofort bei genug Text
                    if (spoken.trim().length >= 2) runEstimate(spoken)
                }
            )
        }
        Button(
            onClick = { runEstimate(query) },
            enabled = query.trim().length >= 2 && !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (isLoading) "Schätze…" else "Mit KI schätzen")
        }

        errorMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = NutriFont.Body)
        }

        if (multiItems.isNotEmpty()) {
            Text(sourceLabel, fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.primary)
            MealPicker(selected = selectedMeal) { selectedMeal = it }
            val totalKcal = multiItems.sumOf { it.calories.toDouble() }
            val totalP = multiItems.sumOf { it.protein.toDouble() }
            val totalC = multiItems.sumOf { it.carbs.toDouble() }
            val totalF = multiItems.sumOf { it.fat.toDouble() }
            Text(
                "Summe ≈ ${totalKcal.toInt()} kcal · P ${totalP.toInt()}g · K ${totalC.toInt()}g · F ${totalF.toInt()}g",
                fontWeight = FontWeight.SemiBold,
                fontSize = NutriFont.Body
            )
            multiItems.forEachIndexed { idx, item ->
                Card(
                    shape = RoundedCornerShape(NutriRadius.md),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.Medium, fontSize = NutriFont.BodyLarge)
                            Text(
                                "${item.grams.toInt()} g · ${item.calories.toInt()} kcal · P ${item.protein.toInt()} · K ${item.carbs.toInt()} · F ${item.fat.toInt()}",
                                fontSize = NutriFont.Small,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            multiItems = multiItems.filterIndexed { i, _ -> i != idx }
                        }) {
                            Icon(Icons.Default.Close, "Entfernen", Modifier.size(18.dp))
                        }
                    }
                }
            }
            Button(
                onClick = {
                    vm.addParsedMealItems(multiItems, selectedMeal) {
                        onDismiss()
                    }
                },
                enabled = multiItems.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Alle ${multiItems.size} ins Tagebuch")
            }
            TextButton(
                onClick = { multiItems = emptyList() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Verwerfen")
            }
        }

        result?.let { food ->
            Card(
                shape = RoundedCornerShape(NutriRadius.md),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(food.name, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Title)
                    Text(
                        sourceLabel,
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${food.calories?.toInt() ?: "–"} kcal", fontWeight = FontWeight.Bold, color = NutriColors.calories)
                        Text("P ${food.protein?.let { "%.1f".format(it) } ?: "–"} g", fontSize = NutriFont.Body, color = NutriColors.protein)
                        Text("K ${food.carbs?.let { "%.1f".format(it) } ?: "–"} g", fontSize = NutriFont.Body, color = NutriColors.carbs)
                        Text("F ${food.fat?.let { "%.1f".format(it) } ?: "–"} g", fontSize = NutriFont.Body, color = NutriColors.fat)
                        val fiberVal = food.fiber
                        if (fiberVal != null && fiberVal > 0f) {
                            Text("B ${"%.1f".format(fiberVal)} g", fontSize = NutriFont.Body, color = NutriColors.fiber)
                        }
                    }
                    Text("pro 100 g", fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            PortionStepperRow(
                vm = vm,
                food = food,
                rememberedGrams = null,
                grams = amountText.replace(',', '.').toFloatOrNull() ?: 0f,
                onGramsText = { amountText = it }
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text("Menge g") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(NutriRadius.md)
                )
                MealPicker(selected = selectedMeal) { selectedMeal = it }
            }

            val grams = amountText.replace(',', '.').toFloatOrNull() ?: 0f
            val factor = grams / 100f
            if (grams > 0f) {
                val kcal = (food.calories ?: 0f) * factor
                val p = (food.protein ?: 0f) * factor
                val k = (food.carbs ?: 0f) * factor
                val f = (food.fat ?: 0f) * factor
                val b = (food.fiber ?: 0f) * factor
                Text(
                    "→ ${kcal.toInt()} kcal · P ${p.toInt()}g · K ${k.toInt()}g · F ${f.toInt()}g · B ${b.toInt()}g",
                    fontSize = NutriFont.Body,
                    fontWeight = FontWeight.Medium
                )
            }

            Button(
                onClick = {
                    if (grams > 0f) {
                        vm.addEntryWithMemory(food, grams, selectedMeal)
                        onDismiss()
                    }
                },
                enabled = grams > 0f,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Ins Tagebuch")
            }
        }
    }
}

@Composable
internal fun ManualEntryTab(
    initialMeal: MealType? = null,
    onSave: (name: String, kcal: Float, protein: Float, carbs: Float, fat: Float, meal: MealType) -> Unit
) {
    var name         by remember { mutableStateOf("") }
    var kcalText     by remember { mutableStateOf("") }
    var proteinText  by remember { mutableStateOf("") }
    var carbsText    by remember { mutableStateOf("") }
    var fatText      by remember { mutableStateOf("") }
    var selectedMeal by remember { mutableStateOf(initialMeal ?: defaultMealForNow()) }
    var manualWarning by remember { mutableStateOf<String?>(null) }

    val kcal    = kcalText.toDecimalOrNull() ?: 0f
    val protein = proteinText.toDecimalOrNull() ?: 0f
    val carbs   = carbsText.toDecimalOrNull() ?: 0f
    val fat     = fatText.toDecimalOrNull() ?: 0f
    val isValid = name.isNotBlank() && kcal > 0f

    Column(verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)) {
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Name (z.B. Müesli mit Früchten)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(NutriRadius.md)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
            OutlinedTextField(
                value = kcalText, onValueChange = { kcalText = it },
                label = { Text("kcal *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md)
            )
            MealPicker(selected = selectedMeal) { selectedMeal = it }
        }

        Text(
            "Makros (optional)",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
            OutlinedTextField(
                value = proteinText, onValueChange = { proteinText = it },
                label = { Text("Protein g") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md)
            )
            OutlinedTextField(
                value = carbsText, onValueChange = { carbsText = it },
                label = { Text("Kohlenhydrate g") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md)
            )
            OutlinedTextField(
                value = fatText, onValueChange = { fatText = it },
                label = { Text("Fett g") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md)
            )
        }

        if (isValid) {
            Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.lg)) {
                Text("${kcal.toInt()} kcal", fontWeight = FontWeight.SemiBold, color = NutriColors.calories)
                if (protein > 0) Text("P ${protein.toInt()}g", fontSize = NutriFont.Small, color = NutriColors.protein)
                if (carbs > 0)   Text("K ${carbs.toInt()}g", fontSize = NutriFont.Small, color = NutriColors.carbs)
                if (fat > 0)     Text("F ${fat.toInt()}g", fontSize = NutriFont.Small, color = NutriColors.fat)
            }
        }

        Button(
            onClick  = {
                if (isValid) {
                    val warning = EntryPlausibilityChecker.checkManualEntry(kcal, protein, carbs, fat)
                    if (warning != null) manualWarning = warning
                    else onSave(name, kcal, protein, carbs, fat, selectedMeal)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled  = isValid
        ) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(NutriSpacing.sm))
            Text("Manuell hinzufügen")
        }
        manualWarning?.let { warning ->
            AlertDialog(
                onDismissRequest = { manualWarning = null },
                title   = { Text("Werte prüfen") },
                text    = { Text(warning) },
                confirmButton = {
                    TextButton(onClick = {
                        onSave(name, kcal, protein, carbs, fat, selectedMeal)
                        manualWarning = null
                    }) { Text("Trotzdem speichern") }
                },
                dismissButton = {
                    TextButton(onClick = { manualWarning = null }) { Text("Anpassen") }
                }
            )
        }
    }
}

/**
 * Stück-/Portions-Stepper: Anzahl statt Gramm (z. B. 3 Eier). Das Gramm-Feld des Aufrufers bleibt
 * die einzige Wahrheit; der Stepper rechnet nur Anzahl ↔ Gramm um und meldet Gramm-Text zurück.
 * Das gewählte Gewicht pro Einheit wird pro Lebensmittel dauerhaft gemerkt.
 */
@Composable
internal fun PortionStepperRow(
    vm: DiaryViewModel,
    food: FoodItem,
    rememberedGrams: Float?,
    grams: Float,
    onGramsText: (String) -> Unit
) {
    val units = ch.nutrisnap.app.domain.PortionUnits
    var unitGramsOverride by remember(food) { mutableStateOf<Float?>(null) }
    LaunchedEffect(food) { unitGramsOverride = vm.getUnitWeight(food) }
    var showUnitWeightDialog by remember { mutableStateOf(false) }
    val portionUnit = remember(food, rememberedGrams, unitGramsOverride) {
        val base = units.forFood(food, rememberedGrams)
        unitGramsOverride?.let { base.withGrams(it) } ?: base
    }
    val unitCount = units.countFor(grams, portionUnit)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
    ) {
        OutlinedIconButton(
            onClick = {
                onGramsText(
                    units.gramsText(
                        if (grams <= 0f) portionUnit.gramsPerUnit else units.stepDown(grams, portionUnit)
                    )
                )
            },
            enabled = grams > portionUnit.gramsPerUnit * portionUnit.step + 0.01f,
            modifier = Modifier.size(48.dp)
        ) { Icon(Icons.Default.Remove, "Weniger") }
        Text(
            units.label(unitCount, portionUnit),
            fontWeight = FontWeight.SemiBold,
            fontSize = NutriFont.BodyLarge,
            modifier = Modifier.widthIn(min = 96.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        OutlinedIconButton(
            onClick = {
                onGramsText(
                    units.gramsText(
                        if (grams <= 0f) portionUnit.gramsPerUnit else units.stepUp(grams, portionUnit)
                    )
                )
            },
            modifier = Modifier.size(48.dp)
        ) { Icon(Icons.Default.Add, "Mehr") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { showUnitWeightDialog = true }) {
            Text(
                "1 ${portionUnit.singular} = ${units.gramsText(portionUnit.gramsPerUnit)} g" +
                    if (portionUnit.estimated) " ca." else "",
                fontSize = NutriFont.Small
            )
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.Edit, null, Modifier.size(14.dp))
        }
    }
    if (showUnitWeightDialog) {
        var weightText by remember { mutableStateOf(units.gramsText(portionUnit.gramsPerUnit)) }
        val parsedWeight = parseGramsInput(weightText)
        AlertDialog(
            onDismissRequest = { showUnitWeightDialog = false },
            title = { Text("Gewicht pro ${portionUnit.singular}") },
            text = {
                OutlinedTextField(
                    value = weightText,
                    onValueChange = { weightText = it },
                    label = { Text("Gramm pro ${portionUnit.singular}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = weightText.isNotBlank() && parsedWeight == null
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        parsedWeight?.let { w ->
                            // Anzahl Einheiten bleibt gleich, Gramm werden neu berechnet
                            val oldCount = unitCount
                            unitGramsOverride = w
                            vm.saveUnitWeight(food, w)
                            if (oldCount > 0f) {
                                onGramsText(units.gramsText(units.gramsFor(oldCount, portionUnit.withGrams(w))))
                            }
                        }
                        showUnitWeightDialog = false
                    },
                    enabled = parsedWeight != null
                ) { Text("Übernehmen") }
            },
            dismissButton = {
                TextButton(onClick = { showUnitWeightDialog = false }) { Text("Abbrechen") }
            }
        )
    }
}

/**
 * Visueller Portionsgrössen-Guide: zeigt ~80 Alltagseinheiten (Tasse, Handvoll, Scheibe, ...)
 * mit Emoji-Referenzbild, Objektname und dem für [food] berechneten Kalorienwert, als
 * Alternative zur reinen Gramm-Eingabe. Ergänzt [FoodPortionPresets] um allgemeine,
 * lebensmittelunabhängige Masse.
 */


/**
 * Korrigiert die Nährwerte eines gefundenen Produkts (alle Angaben pro 100 g).
 * Hintergrund: OpenFoodFacts liefert zum Barcode teils eine ältere Rezeptur oder ein
 * fremdes Produkt. Die korrigierten Werte werden als eigenes Produkt mit demselben
 * Barcode gespeichert und gewinnen ab dann gegen die Online-Quelle.
 */
@Composable
internal fun CorrectNutritionDialog(
    food: FoodItem,
    onDismiss: () -> Unit,
    onSave: (FoodItem) -> Unit
) {
    fun show(v: Float?): String = v?.takeIf { it > 0f }?.let {
        if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString()
    } ?: ""
    // Komma-Eingabe (de-CH) muss genauso akzeptiert werden wie der Punkt.
    fun num(t: String): Float? = t.trim().replace(',', '.').toFloatOrNull()

    var name   by remember { mutableStateOf(food.name) }
    var kcal   by remember { mutableStateOf(show(food.calories)) }
    var prot   by remember { mutableStateOf(show(food.protein)) }
    var carbs  by remember { mutableStateOf(show(food.carbs)) }
    var fat    by remember { mutableStateOf(show(food.fat)) }
    // Katalog-Produkte liefern fast nie Ballaststoffe. Statt ein leeres Feld zu zeigen,
    // den Referenzwert zum Produktnamen vorschlagen – korrigierbar wie jeder andere Wert.
    val fiberEstimate: Float? = remember(food.name) {
        if ((food.fiber ?: 0f) > 0f) null
        else ch.nutrisnap.app.domain.IngredientNutritionDatabase
            .lookup(food.name)?.fiber?.takeIf { it > 0f }
    }
    var fiber  by remember {
        mutableStateOf(if (fiberEstimate != null) show(fiberEstimate) else show(food.fiber))
    }
    var sugar  by remember { mutableStateOf(show(food.sugar)) }
    var salt   by remember { mutableStateOf(show(food.salt)) }

    val kcalValue = num(kcal)
    val valid = kcalValue != null && kcalValue >= 0f && name.isNotBlank()
    val inconsistent = kcalValue != null && ch.nutrisnap.app.domain.NutritionSanity
        .isMacroInconsistent(kcalValue, num(prot), num(carbs), num(fat))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nährwerte korrigieren") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(NutriSpacing.sm),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Alle Angaben pro 100 g – am besten direkt von der Packung.",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name", fontSize = NutriFont.Small) },
                    singleLine = true,
                    shape = RoundedCornerShape(NutriRadius.md),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                    NutriNumberField(kcal, { kcal = it }, "kcal", Modifier.weight(1f))
                    NutriNumberField(prot, { prot = it }, "Eiweiss (g)", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                    NutriNumberField(carbs, { carbs = it }, "Kohlenhydrate (g)", Modifier.weight(1f))
                    NutriNumberField(fat, { fat = it }, "Fett (g)", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
                    NutriNumberField(sugar, { sugar = it }, "Zucker (g)", Modifier.weight(1f))
                    NutriNumberField(fiber, { fiber = it }, "Ballaststoffe (g)", Modifier.weight(1f))
                }
                if (fiberEstimate != null) {
                    Text(
                        "Ballaststoffe geschätzt (${show(fiberEstimate)} g aus der Referenzliste) – bitte prüfen.",
                        fontSize = NutriFont.Small,
                        color = NutriColors.warning
                    )
                }
                NutriNumberField(salt, { salt = it }, "Salz (g)", Modifier.fillMaxWidth())
                if (inconsistent) {
                    Text(
                        "Hinweis: kcal passen nicht zu den Makros – bitte nochmals prüfen.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (!food.barcode.isNullOrBlank()) {
                    Text(
                        "Wird als eigenes Produkt zum Barcode ${food.barcode} gespeichert und beim nächsten Scan verwendet.",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        food.copy(
                            name = name.trim(),
                            calories = kcalValue,
                            protein = num(prot),
                            carbs = num(carbs),
                            fat = num(fat),
                            fiber = num(fiber),
                            sugar = num(sugar),
                            salt = num(salt)
                        )
                    )
                }
            ) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

/** Zahlenfeld fuer Naehrwerte (Dezimal-Tastatur, Komma erlaubt). */
@Composable
internal fun NutriNumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = NutriFont.Small) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        singleLine = true,
        shape = RoundedCornerShape(NutriRadius.md),
        modifier = modifier
    )
}
