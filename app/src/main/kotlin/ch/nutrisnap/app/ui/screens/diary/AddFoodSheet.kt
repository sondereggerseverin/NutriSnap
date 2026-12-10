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

    if (showScanner) {
        BarcodeScannerScreen(
            onBarcodeDetected = { raw ->
                showScanner = false
                val barcode = ch.nutrisnap.app.utils.BarcodeUtils.normalize(raw).ifBlank { raw.trim() }
                barcodeStatus = "Suche Barcode $barcode..."
                vm.searchBarcode(barcode) { food ->
                    if (food != null) {
                        activeTab = AddFoodTab.SEARCH
                        barcodeStatus = ""
                        vm.setBarcodeResult(food)
                    } else {
                        barcodeStatus = "Barcode $barcode nicht gefunden"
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
                            "Barcode $pendingUnknownBarcode nicht in der Datenbank",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = NutriFont.Body
                        )
                        Text(
                            "Nährwerttabelle fotografieren – die erkannten Werte lassen sich vor dem Speichern prüfen.",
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
private fun SavedMealsTab(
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
private fun SearchTab(
    vm: DiaryViewModel,
    initialMeal: MealType? = null,
    barcodeStatus: String,
    onOpenScanner: () -> Unit,
    onOpenPhoto: () -> Unit = {},
    onSwitchToAi: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var query        by remember { mutableStateOf("") }
    var selectedFood by remember { mutableStateOf<FoodItem?>(null) }
    var amountText   by remember { mutableStateOf("100") }
    var selectedMeal by remember { mutableStateOf(initialMeal ?: defaultMealForNow()) }
    var portionWarning by remember { mutableStateOf<String?>(null) }
    var inventorySnack by remember { mutableStateOf<String?>(null) }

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
                        selected = amountText.toFloatOrNull() == g,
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
                        selected = amountText.toFloatOrNull() == preset.grams,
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
            TextButton(onClick = { showCorrection = true }) {
                Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Nährwerte stimmen nicht?", fontSize = NutriFont.Small)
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
private fun AiEstimateTab(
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
private fun ManualEntryTab(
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

    val kcal    = kcalText.toFloatOrNull() ?: 0f
    val protein = proteinText.toFloatOrNull() ?: 0f
    val carbs   = carbsText.toFloatOrNull() ?: 0f
    val fat     = fatText.toFloatOrNull() ?: 0f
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
@Composable
private fun ServingSizeGuideDialog(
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

@Composable
private fun FoodResultRow(
    food: FoodItem,
    onClick: () -> Unit,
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
        }
        Spacer(Modifier.width(NutriSpacing.sm))
        Text(
            "${food.calories?.toInt() ?: "–"} kcal",
            fontSize = NutriFont.Small,
            fontWeight = FontWeight.SemiBold,
            color = NutriColors.calories
        )
        trailingAction?.invoke()
    }
}

@Composable
private fun MealPicker(selected: MealType, onSelect: (MealType) -> Unit) {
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

/**
 * Korrigiert die Nährwerte eines gefundenen Produkts (alle Angaben pro 100 g).
 * Hintergrund: OpenFoodFacts liefert zum Barcode teils eine ältere Rezeptur oder ein
 * fremdes Produkt. Die korrigierten Werte werden als eigenes Produkt mit demselben
 * Barcode gespeichert und gewinnen ab dann gegen die Online-Quelle.
 */
@Composable
private fun CorrectNutritionDialog(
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
    var fiber  by remember { mutableStateOf(show(food.fiber)) }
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
private fun NutriNumberField(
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
