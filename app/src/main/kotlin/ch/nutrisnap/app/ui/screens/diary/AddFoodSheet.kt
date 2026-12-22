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
private val ACTIVE_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val CHIP_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.")

internal fun defaultMealForNow(): MealType = when (LocalTime.now().hour) {
    in 5..10  -> MealType.BREAKFAST
    in 11..14 -> MealType.LUNCH
    in 17..21 -> MealType.DINNER
    else      -> MealType.SNACK
}


/** Parst Mengeneingaben wie "100", "100g", "100 g", "1,5", "100ml". */
internal fun parseGramsInput(text: String): Float? {
    val cleaned = text.trim()
        .replace(',', '.')
        .replace(Regex("""(?i)\s*(g|gramm|grams?|ml|milliliter)\s*$"""), "")
        .trim()
    return cleaned.toFloatOrNull()?.takeIf { it > 0f }
}

enum class AddFoodTab { SEARCH, AI, MANUAL, SAVED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFoodSheet(
    vm: DiaryViewModel,
    initialMeal: MealType? = null,
    autoOpenScanner: Boolean = false,
    onNavigateToPhotoScan: () -> Unit = {},
    /** Unbekannter Barcode: Etikett scannen, Werte prüfen, dann speichern. */
    onNavigateToLabelScan: (String) -> Unit = {},
    /** Unbekannter Barcode, Etikett unlesbar: Produkt von Hand anlegen. */
    onNavigateToManualProduct: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    var activeTab    by remember { mutableStateOf(AddFoodTab.SEARCH) }
    var showScanner  by remember { mutableStateOf(autoOpenScanner) }
    var barcodeStatus by remember { mutableStateOf("") }

    var pendingUnknownBarcode by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    // Unterscheidet "gibt es nicht" von "gerade kein Empfang".
    var unknownBarcodeOffline by remember { mutableStateOf(false) }

    if (showScanner) {
        BarcodeScannerScreen(
            onBarcodeDetected = { raw ->
                showScanner = false
                val barcode = ch.nutrisnap.app.utils.BarcodeUtils.normalize(raw).ifBlank { raw.trim() }
                barcodeStatus = "Suche Barcode $barcode..."
                vm.searchBarcode(barcode) { food, queuedOffline ->
                    if (food != null) {
                        activeTab = AddFoodTab.SEARCH
                        barcodeStatus = ""
                        vm.setBarcodeResult(food)
                    } else {
                        barcodeStatus = if (queuedOffline)
                            "Kein Netz – Barcode $barcode gemerkt"
                        else "Barcode $barcode nicht gefunden"
                        unknownBarcodeOffline = queuedOffline
                        pendingUnknownBarcode = barcode
                    }
                }
            },
            onNavigateBack = { showScanner = false }
        )
        return
    }

    val density = LocalDensity.current
    // rememberUpdatedState: confirmValueChange-Lambda hält sonst stale imeVisible
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val imeVisibleState = rememberUpdatedState(imeVisible)
    // Swipe-to-dismiss aus (wie Verify/Komponenten): Sheet bleibt „angepinnt“,
    // schliesst nur über X / explizites Speichern – und nie bei offener Tastatur.
    var allowSheetDismiss by remember { mutableStateOf(false) }
    val addSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { newValue ->
            if (newValue == SheetValue.Hidden) {
                if (imeVisibleState.value) false else allowSheetDismiss
            } else true
        }
    )
    fun requestDismiss() {
        allowSheetDismiss = true
        onDismiss()
    }
    if (showDatePicker) {
        val diaryState by vm.uiState.collectAsStateWithLifecycle()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = diaryState.selectedDate
                .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        vm.setDate(
                            java.time.Instant.ofEpochMilli(millis)
                                .atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        )
                    }
                    showDatePicker = false
                }) { Text("Übernehmen") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Abbrechen") }
            }
        ) { DatePicker(state = pickerState) }
    }

    ModalBottomSheet(
        onDismissRequest = { requestDismiss() },
        sheetState = addSheetState,
        // Insets selbst handhaben (imePadding unten), sonst doppelte/kämpfende Resize-Logik
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = NutriSpacing.lg)
                .padding(bottom = NutriSpacing.xl)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = NutriSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Eintrag hinzufügen",
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.TitleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { requestDismiss() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Schliessen")
                }
            }
            // Nachträglich tracken: Tag wählen (nutzt dieselbe Datums-Navigation wie das Tagebuch)
            val diaryDate by vm.uiState.collectAsStateWithLifecycle()
            val activeDate = diaryDate.selectedDate
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = NutriSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Tag",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 2.dp)
                )

                val today = java.time.LocalDate.now()
                val quickDays = listOf(
                    today to "Heute",
                    today.plusDays(1) to "Morgen",
                    today.plusDays(2) to "+2 Tage",
                    today.minusDays(1) to "Gestern"
                )
                quickDays.forEach { (d, label) ->
                    FilterChip(
                        selected = activeDate == d,
                        onClick = { vm.setDate(d) },
                        label = { Text(label, fontSize = NutriFont.Small) }
                    )
                }
                // Freie Tageswahl: vorher liess sich nur +/- 2 Tage nachtragen.
                val isOtherDay = quickDays.none { it.first == activeDate }
                FilterChip(
                    selected = isOtherDay,
                    onClick = { showDatePicker = true },
                    label = {
                        Text(
                            if (isOtherDay) activeDate.format(CHIP_DATE_FMT) else "Anderer Tag…",
                            fontSize = NutriFont.Small
                        )
                    }
                )
            }
            if (activeDate != java.time.LocalDate.now()) {
                Text(
                    "Wird für ${activeDate.format(ACTIVE_DATE_FMT)} gespeichert",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = NutriSpacing.sm)
                )
            }

            // Suche ist der Hauptweg (wie Yazio/MFP). Foto & Barcode sitzen in der Suchzeile.
            // KI / Manuell / Vorlagen sind Nebeneinstiege – keine gleichwertigen Tabs mehr.
            if (activeTab == AddFoodTab.SEARCH) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = NutriSpacing.sm)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(NutriSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Weitere Wege",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    AssistChip(
                        onClick = { activeTab = AddFoodTab.AI },
                        label = { Text("KI schätzen", fontSize = NutriFont.Small) },
                        leadingIcon = {
                            Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp))
                        }
                    )
                    AssistChip(
                        onClick = { activeTab = AddFoodTab.MANUAL },
                        label = { Text("Manuell", fontSize = NutriFont.Small) },
                        leadingIcon = {
                            Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
                        }
                    )
                    AssistChip(
                        onClick = { activeTab = AddFoodTab.SAVED },
                        label = { Text("Vorlagen", fontSize = NutriFont.Small) },
                        leadingIcon = {
                            Icon(Icons.Default.Bookmarks, null, Modifier.size(16.dp))
                        }
                    )
                }
            } else {
                // In Neben-Modi: klarer Rückweg zur Suche
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = NutriSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { activeTab = AddFoodTab.SEARCH },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.ArrowBack, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Suche", fontSize = NutriFont.Body)
                    }
                    Text(
                        when (activeTab) {
                            AddFoodTab.AI -> "KI schätzen"
                            AddFoodTab.MANUAL -> "Manueller Eintrag"
                            AddFoodTab.SAVED -> "Vorlagen"
                            else -> ""
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = NutriFont.BodyLarge,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            if (pendingUnknownBarcode != null) {
                Card(
                    Modifier.fillMaxWidth().padding(bottom = NutriSpacing.sm),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (unknownBarcodeOffline)
                                "Kein Netz – Barcode $pendingUnknownBarcode gemerkt"
                            else "Barcode $pendingUnknownBarcode nicht in der Datenbank",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = NutriFont.Body
                        )
                        Text(
                            if (unknownBarcodeOffline)
                                "Sobald wieder Verbindung besteht, wird das Produkt automatisch nachgeladen. Bis dahin: Nährwerttabelle fotografieren oder Werte selbst eingeben."
                            else "Nährwerttabelle fotografieren – die erkannten Werte lassen sich vor dem Speichern prüfen.",
                            fontSize = NutriFont.Small,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        val bc = pendingUnknownBarcode!!
                        Button(
                            onClick = {
                                pendingUnknownBarcode = null
                                barcodeStatus = ""
                                requestDismiss()
                                onNavigateToLabelScan(bc)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Etikett scannen")
                        }
                        OutlinedButton(
                            onClick = {
                                pendingUnknownBarcode = null
                                barcodeStatus = ""
                                requestDismiss()
                                onNavigateToManualProduct(bc)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Edit, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Werte selbst eingeben")
                        }
                        TextButton(onClick = { pendingUnknownBarcode = null; barcodeStatus = "" }) {
                            Text("Abbrechen")
                        }
                    }
                }
            }

            when (activeTab) {
                AddFoodTab.SEARCH -> SearchTab(
                    vm = vm,
                    initialMeal = initialMeal,
                    barcodeStatus = barcodeStatus,
                    onOpenScanner = { showScanner = true },
                    onOpenPhoto = onNavigateToPhotoScan,
                    onRescanLabel = { bc ->
                        requestDismiss()
                        onNavigateToLabelScan(bc)
                    },
                    onSwitchToAi = { activeTab = AddFoodTab.AI },
                    onDismiss = { requestDismiss() }
                )
                AddFoodTab.AI -> AiEstimateTab(
                    vm = vm,
                    initialMeal = initialMeal,
                    onDismiss = { requestDismiss() }
                )
                AddFoodTab.SAVED -> SavedMealsTab(
                    vm = vm,
                    initialMeal = initialMeal,
                    onDismiss = { requestDismiss() }
                )
                AddFoodTab.MANUAL -> ManualEntryTab(
                    initialMeal = initialMeal,
                    onSave = { name, kcal, protein, carbs, fat, meal ->
                        vm.addManualEntry(name, kcal, protein, carbs, fat, meal)
                        requestDismiss()
                    }
                )
            }

            Spacer(Modifier.height(NutriSpacing.xxxl))
        }
    }
}

/**
 * "Vorlagen": gespeicherte Mahlzeiten (aus "Als Vorlage speichern" im Tagebuch) mit Foto.
 * Ein Tipp auf die Karte loggt alle Einträge der Vorlage in die gewählte Mahlzeit.
 * Kein eigenes Scrolling: der Parent in [AddFoodSheet] scrollt bereits.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedMealsTab(
    vm: DiaryViewModel,
    initialMeal: MealType?,
    onDismiss: () -> Unit
) {
    val saved by vm.savedMeals.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var meal by remember { mutableStateOf(initialMeal ?: defaultMealForNow()) }
    var toDelete by remember { mutableStateOf<SavedMealUi?>(null) }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MealType.values().forEach { m ->
                FilterChip(
                    selected = meal == m,
                    onClick = { meal = m },
                    label = { Text(m.label()) }
                )
            }
        }
        Spacer(Modifier.height(NutriSpacing.sm))

        if (saved.isEmpty()) {
            Text(
                "Noch keine Vorlagen. Tippe im Tagebuch bei einem Eintrag auf ⋮ → \"Als Vorlage speichern\" " +
                    "(z. B. nach einem Foto-Scan), dann kannst du es hier mit einem Tipp erneut loggen.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = NutriSpacing.md)
            )
        } else {
            saved.forEach { m ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clickable {
                            vm.addSavedMeal(m, meal) { n ->
                                android.widget.Toast.makeText(
                                    context,
                                    if (n == 1) "\"${m.template.name}\" hinzugefügt"
                                    else "\"${m.template.name}\" ($n Einträge) hinzugefügt",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            onDismiss()
                        },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val img = m.imageUrl
                        val model: Any? = when {
                            img.isNullOrBlank() -> null
                            img.startsWith("file://") ->
                                java.io.File(img.removePrefix("file://")).takeIf { it.exists() } ?: img
                            img.startsWith("/") && !img.startsWith("http") ->
                                java.io.File(img).takeIf { it.exists() } ?: img
                            else -> img
                        }
                        if (model != null) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current)
                                    .data(model)
                                    .size(156)
                                    .crossfade(false)
                                    .build(),
                                contentDescription = m.template.name,
                                modifier = Modifier.size(52.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(NutriRadius.sm)),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            FoodThumbFallback(m.template.name, 52.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.template.name, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge, maxLines = 2)
                            Text(
                                "${m.calories.toInt()} kcal · P ${fmtMacroShort(m.protein)}  K ${fmtMacroShort(m.carbs)}  F ${fmtMacroShort(m.fat)}" +
                                    if (m.items.size > 1) " · ${m.items.size} Einträge" else "",
                                fontSize = NutriFont.Small,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { toDelete = m }) {
                            Icon(Icons.Default.DeleteOutline, "Vorlage löschen",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    toDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Vorlage löschen?") },
            text = { Text(m.template.name) },
            confirmButton = {
                TextButton(onClick = { vm.deleteSavedMeal(m); toDelete = null }) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Abbrechen") } }
        )
    }
}

@Composable
internal fun SearchTab(
    vm: DiaryViewModel,
    initialMeal: MealType? = null,
    barcodeStatus: String,
    onOpenScanner: () -> Unit,
    onOpenPhoto: () -> Unit = {},
    /** Treffer passt nicht zum Produkt in der Hand: Etikett neu fotografieren. */
    onRescanLabel: (String) -> Unit = {},
    onSwitchToAi: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var query        by remember { mutableStateOf("") }
    var selectedFood by remember { mutableStateOf<FoodItem?>(null) }
    var amountText   by remember { mutableStateOf("100") }
    var selectedMeal by remember { mutableStateOf(initialMeal ?: defaultMealForNow()) }
    var portionWarning by remember { mutableStateOf<String?>(null) }
    var inventorySnack by remember { mutableStateOf<String?>(null) }
    // Korrektur direkt aus der Trefferliste – ohne das Produkt erst auswählen zu müssen.
    var correctFood by remember { mutableStateOf<FoodItem?>(null) }

    val results   by vm.searchResults.collectAsStateWithLifecycle()
    val searching by vm.isSearching.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val barcodeResult by vm.barcodeResult.collectAsStateWithLifecycle()
    val searchError by vm.searchError.collectAsStateWithLifecycle()
    val favoriteKeys = remember(favorites) { favorites.map { it.favoriteKey() }.toSet() }

    LaunchedEffect(barcodeResult) {
        barcodeResult?.let { selectedFood = it; vm.clearBarcodeResult() }
    }
    var rememberedGrams by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(selectedFood) {
        val food = selectedFood ?: return@LaunchedEffect
        rememberedGrams = null
        val last = vm.getLastAmount(food)
        if (last != null && last > 0f) {
            rememberedGrams = last
            amountText = if (last == last.toInt().toFloat()) last.toInt().toString() else "%.0f".format(last)
        }
    }

    if (selectedFood == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; vm.searchFood(it) },
                label = { Text("Suchen\u2026") },
                leadingIcon  = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (searching) CircularProgressIndicator(Modifier.size(20.dp)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md)
            )
            VoiceInputButton(
                prompt = "Welches Lebensmittel suchst du?",
                onResult = { spoken ->
                    query = spoken
                    vm.searchFood(spoken)
                },
                modifier = Modifier.align(Alignment.CenterVertically)
            )
            IconButton(
                onClick = onOpenScanner,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .size(44.dp)
            ) {
                Icon(
                    Icons.Default.QrCodeScanner, "Barcode scannen",
                    Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(
                onClick = onOpenPhoto,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .size(44.dp)
            ) {
                Icon(
                    Icons.Default.PhotoCamera, "Foto / Etikett",
                    Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (barcodeStatus.isNotBlank()) {
            Text(
                barcodeStatus,
                fontSize = NutriFont.Body,
                color = if ("nicht gefunden" in barcodeStatus)
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = NutriSpacing.xs)
            )
        }

        if (query.isBlank() && favorites.isNotEmpty()) {
            Text(
                "Favoriten",
                fontWeight = FontWeight.SemiBold,
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = NutriSpacing.md, bottom = NutriSpacing.xs)
            )
            LazyColumn(Modifier.heightIn(max = 220.dp)) {
                items(favorites, key = { it.favoriteKey() }) { food ->
                    FoodResultRow(
                        food     = food,
                        onClick  = { selectedFood = food },
                        onCorrect = { correctFood = food },
                        leading  = {
                            Icon(
                                Icons.Default.Star, null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                    HorizontalDivider()
                }
            }
        }

        searchError?.let { err ->
            Text(
                err,
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = NutriSpacing.xs)
            )
        }

        if (results.isEmpty() && query.length > 1 && !searching) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = NutriSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    if (searchError != null) "Keine lokalen Treffer"
                    else "Keine Treffer in der Datenbank",
                    fontSize = NutriFont.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onSwitchToAi,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Mit KI schätzen")
                }
            }
        }

        LazyColumn(Modifier.heightIn(max = 300.dp)) {
            items(results, key = { it.barcode ?: it.favoriteKey() }) { food ->
                val isFav = food.favoriteKey() in favoriteKeys
                FoodResultRow(
                    food     = food,
                    onClick  = { selectedFood = food },
                    onCorrect = { correctFood = food },
                    trailingAction = {
                        IconButton(
                            onClick = { vm.toggleFavorite(food) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                null,
                                tint = if (isFav) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                )
                HorizontalDivider()
            }
        }

        correctFood?.let { target ->
            CorrectNutritionDialog(
                food = target,
                onDismiss = { correctFood = null },
                onSave = { updated ->
                    correctFood = null
                    // Korrigierte Werte sofort in der Liste sehen.
                    vm.saveCorrectedFood(updated) { vm.searchFood(query) }
                }
            )
        }
    } else {
        val food  = selectedFood!!
        val isFav = food.favoriteKey() in favoriteKeys
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.Top
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    food.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.Title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                food.brand?.let {
                    Text(
                        it,
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = { vm.toggleFavorite(food) }) {
                Icon(
                    if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null,
                    tint = if (isFav) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = {
                    vm.addToInventory(food) {
                        inventorySnack = "„${food.name}“ ins Inventar"
                    }
                }
            ) {
                Icon(
                    Icons.Default.Kitchen,
                    contentDescription = "Ins Inventar",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        if (inventorySnack != null) {
            Text(
                inventorySnack!!,
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Spacer(Modifier.height(NutriSpacing.md))
        val presets = remember(food) { ch.nutrisnap.app.domain.FoodPortionPresets.forFood(food) }
        val hasRemembered = rememberedGrams != null && rememberedGrams!! > 0f
        // Ausgewählte Portion-Chips tragen den Primary-Container – der Default
        // Secondary-Container war vom unselektierten Zustand kaum zu unterscheiden.
        val portionChipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        if (hasRemembered || presets.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                if (hasRemembered) {
                    val g = rememberedGrams!!
                    FilterChip(
                        selected = amountText.toDecimalOrNull() == g,
                        onClick = {
                            amountText = if (g == g.toInt().toFloat()) g.toInt().toString() else "%.0f".format(g)
                        },
                        label = {
                            Text(
                                "Standard ${if (g == g.toInt().toFloat()) g.toInt() else "%.0f".format(g)} g",
                                fontSize = NutriFont.Small
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.History, null, Modifier.size(16.dp))
                        },
                        colors = portionChipColors
                    )
                }
                presets.forEach { preset ->
                    FilterChip(
                        selected = amountText.toDecimalOrNull() == preset.grams,
                        onClick  = { amountText = preset.grams.toInt().toString() },
                        label    = { Text(preset.label, fontSize = NutriFont.Small) },
                        colors = portionChipColors
                    )
                }
            }
            Spacer(Modifier.height(NutriSpacing.sm))
        }
        var showServingGuide by remember { mutableStateOf(false) }
        var showCorrection by remember(food.name, food.barcode) { mutableStateOf(false) }
        val grams = parseGramsInput(amountText) ?: 0f
        fun confirmAdd(andClose: Boolean) {
            if (grams <= 0f) return
            val warning = EntryPlausibilityChecker.checkPortion(grams)
            if (warning != null) {
                portionWarning = warning
            } else {
                vm.addEntryWithMemory(food, grams, selectedMeal)
                if (andClose) onDismiss()
                else {
                    selectedFood = null
                    amountText = "100"
                    query = ""
                    vm.searchFood("")
                }
            }
        }
        PortionStepperRow(
            vm = vm,
            food = food,
            rememberedGrams = rememberedGrams,
            grams = grams,
            onGramsText = { amountText = it }
        )
        Spacer(Modifier.height(NutriSpacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("Menge (g)") },
                placeholder = { Text("z.B. 100 oder 100g") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { confirmAdd(andClose = false) }),
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(NutriRadius.md),
                trailingIcon = {
                    IconButton(onClick = { showServingGuide = true }) {
                        Icon(Icons.Default.Straighten, "Alltagseinheiten anzeigen")
                    }
                },
                supportingText = {
                    if (amountText.isNotBlank() && parseGramsInput(amountText) == null)
                        Text("Ungültige Menge – z.B. 100 oder 100g", color = MaterialTheme.colorScheme.error)
                },
                isError = amountText.isNotBlank() && parseGramsInput(amountText) == null
            )
            MealPicker(selected = selectedMeal) { selectedMeal = it }
        }
        if (showServingGuide) {
            ServingSizeGuideDialog(
                food = food,
                onSelect = { g -> amountText = g.toInt().toString(); showServingGuide = false },
                onDismiss = { showServingGuide = false }
            )
        }
        if (grams > 0) {
            Spacer(Modifier.height(NutriSpacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.lg)) {
                Text(
                    "${((food.calories ?: 0f) * grams / 100f).toInt()} kcal",
                    fontWeight = FontWeight.SemiBold,
                    color = NutriColors.calories
                )
                Text("P ${((food.protein ?: 0f) * grams / 100f).toInt()}g", fontSize = NutriFont.Body, color = NutriColors.protein)
                Text("K ${((food.carbs ?: 0f) * grams / 100f).toInt()}g", fontSize = NutriFont.Body, color = NutriColors.carbs)
                Text("F ${((food.fat ?: 0f) * grams / 100f).toInt()}g", fontSize = NutriFont.Body, color = NutriColors.fat)
                val fiberG = (food.fiber ?: 0f) * grams / 100f
                if (fiberG > 0f) {
                    Text("B ${fiberG.toInt()}g", fontSize = NutriFont.Body, color = NutriColors.fiber)
                }
            }
        }
        Spacer(Modifier.height(NutriSpacing.xs))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "pro 100 g:",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(NutriSpacing.sm))
            MacroGlance(food)
        }
        // Untereinander: beide Beschriftungen passen auf einem Telefon nicht nebeneinander.
        Column {
            TextButton(onClick = { showCorrection = true }) {
                Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Nährwerte korrigieren", fontSize = NutriFont.Small)
            }
            val scannedBarcode = food.barcode
            if (!scannedBarcode.isNullOrBlank()) {
                TextButton(onClick = { onRescanLabel(scannedBarcode) }) {
                    Icon(Icons.Default.PhotoCamera, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stimmt nicht – Etikett scannen", fontSize = NutriFont.Small)
                }
            }
        }
        if (showCorrection) {
            CorrectNutritionDialog(
                food = food,
                onDismiss = { showCorrection = false },
                onSave = { updated ->
                    showCorrection = false
                    vm.saveCorrectedFood(updated) { saved -> selectedFood = saved }
                }
            )
        }
        Spacer(Modifier.height(NutriSpacing.lg))
        val btnStyle = rememberNutriButtonStyle()
        // Primär: + weiteres Lebensmittel (Sheet bleibt offen)
        Button(
            onClick = { confirmAdd(andClose = false) },
            modifier = btnStyle.modifier.then(Modifier.fillMaxWidth()),
            shape = btnStyle.shape,
            enabled = grams > 0
        ) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Hinzufügen & weiteres")
        }
        Spacer(Modifier.height(NutriSpacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
            OutlinedButton(
                onClick = { selectedFood = null },
                modifier = btnStyle.modifier.then(Modifier.weight(1f)),
                shape = btnStyle.shape
            ) {
                Text("Zurück")
            }
            OutlinedButton(
                onClick = { confirmAdd(andClose = true) },
                modifier = btnStyle.modifier.then(Modifier.weight(1f)),
                shape = btnStyle.shape,
                enabled = grams > 0
            ) {
                Text("Hinzufügen & fertig")
            }
        }
        portionWarning?.let { warning ->
            AlertDialog(
                onDismissRequest = { portionWarning = null },
                title   = { Text("Menge prüfen") },
                text    = { Text(warning) },
                confirmButton = {
                    TextButton(onClick = {
                        vm.addEntryWithMemory(food, grams, selectedMeal)
                        portionWarning = null
                        selectedFood = null
                        amountText = "100"
                        query = ""
                    }) { Text("Trotzdem + weiteres") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        vm.addEntryWithMemory(food, grams, selectedMeal)
                        portionWarning = null
                        onDismiss()
                    }) { Text("Trotzdem & fertig") }
                }
            )
        }
    }
}

/**
 * KI-Schätzung wie bei Rezept-Zutaten: zuerst lokale Referenz-DB,
 * sonst Groq/Gemini. Ergebnis pro 100g, Menge + Mahlzeit wählbar.
 */
@Composable
internal fun ServingSizeGuideDialog(
    food: FoodItem,
    onSelect: (grams: Float) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wie viel ungefähr?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(EverydayServingSizes.ALL) { unit ->
                    val kcal = (food.calories ?: 0f) * unit.grams / 100f
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(unit.grams) }
                            .padding(vertical = NutriSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(unit.emoji, fontSize = NutriFont.HeadlineLarge)
                            Spacer(Modifier.width(NutriSpacing.sm))
                            Column {
                                Text(unit.label, fontSize = NutriFont.BodyLarge, fontWeight = FontWeight.Medium)
                                Text(
                                    "${unit.grams.toInt()} g",
                                    fontSize = NutriFont.Small,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            "${kcal.toInt()} kcal",
                            fontSize = NutriFont.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = NutriColors.calories
                        )
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schliessen") }
        }
    )
}

/**
 * Makros pro 100 g auf einen Blick. Unbekannte Werte erscheinen als "–",
 * fehlende Ballaststoffe zusätzlich in Warnfarbe – bei Katalog-Produkten ist
 * genau das der häufigste Grund für zu niedrige Tageswerte.
 */
@Composable
internal fun MacroGlance(food: FoodItem, modifier: Modifier = Modifier) {
    fun fmt(v: Float?): String = when {
        v == null -> "–"
        v >= 10f -> v.roundToInt().toString()
        v <= 0f -> "0"
        else -> "%.1f".format(v).trimEnd('0').trimEnd('.', ',')
    }
    val fiberValue = food.fiber
    val fiberMissing = fiberValue == null || fiberValue <= 0f
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)) {
        Text("E ${fmt(food.protein)}", fontSize = NutriFont.Small, color = NutriColors.protein)
        Text("K ${fmt(food.carbs)}", fontSize = NutriFont.Small, color = NutriColors.carbs)
        Text("F ${fmt(food.fat)}", fontSize = NutriFont.Small, color = NutriColors.fat)
        Text(
            "B ${fmt(fiberValue)}",
            fontSize = NutriFont.Small,
            color = if (fiberMissing) NutriColors.warning else NutriColors.fiber,
            fontWeight = if (fiberMissing) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
internal fun FoodResultRow(
    food: FoodItem,
    onClick: () -> Unit,
    onCorrect: (() -> Unit)? = null,
    leading: @Composable () -> Unit = {
        val url = food.imageUrl
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(url)
                    .size(120)
                    .crossfade(false)
                    .build(),
                contentDescription = food.name,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(NutriRadius.sm)),
                contentScale = ContentScale.Crop
            )
        } else {
            FoodThumbFallback(food.name, 40.dp, shape = RoundedCornerShape(NutriRadius.sm))
        }
    },
    trailingAction: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = NutriSpacing.sm, horizontal = NutriSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Spacer(Modifier.width(NutriSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                food.name,
                fontSize = NutriFont.BodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                buildString {
                    val brand = food.brand?.takeIf { it.isNotBlank() }
                    val kcal = food.calories?.toInt()?.let { "$it kcal/100g" }
                    when {
                        brand != null && kcal != null -> append("$brand · $kcal")
                        brand != null -> append(brand)
                        kcal != null -> append(kcal)
                        else -> append("–")
                    }
                },
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            MacroGlance(food, Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(NutriSpacing.sm))
        Text(
            "${food.calories?.toInt() ?: "–"} kcal",
            fontSize = NutriFont.Small,
            fontWeight = FontWeight.SemiBold,
            color = NutriColors.calories
        )
        if (onCorrect != null) {
            IconButton(onClick = onCorrect, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Edit,
                    "Nährwerte korrigieren",
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
internal fun MealPicker(selected: MealType, onSelect: (MealType) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(selected.label())
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MealType.values().forEach { meal ->
                DropdownMenuItem(
                    text    = { Text(meal.label()) },
                    onClick = { onSelect(meal); expanded = false }
                )
            }
        }
    }
}

internal fun MealType.label() = when (this) {
    MealType.BREAKFAST -> "Frühstück"
    MealType.LUNCH     -> "Mittagessen"
    MealType.DINNER    -> "Abendessen"
    MealType.SNACK     -> "Snack"
}
