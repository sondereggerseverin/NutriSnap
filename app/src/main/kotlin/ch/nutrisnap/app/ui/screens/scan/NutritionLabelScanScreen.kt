package ch.nutrisnap.app.ui.screens.scan

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.domain.NutritionLabelResult
import ch.nutrisnap.app.ui.screens.barcode.BarcodeScannerScreen
import ch.nutrisnap.app.ui.screens.diary.defaultMealForNow

@Composable
fun NutritionLabelScanScreen(
    onNavigateBack: () -> Unit,
    barcode: String? = null,
    vm: NutritionLabelScanViewModel = viewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Kommt der Scan über einen unbekannten Barcode, ist er gesetzt; sonst kann er
    // hier nachgetragen werden, damit das Produkt beim nächsten Einkauf gefunden wird.
    var productBarcode by rememberSaveable { mutableStateOf(barcode) }
    var showScanner by rememberSaveable { mutableStateOf(false) }

    if (showScanner) {
        BarcodeScannerScreen(
            onBarcodeDetected = { scanned ->
                productBarcode = scanned
                showScanner = false
            },
            onNavigateBack = { showScanner = false }
        )
        return
    }

    when (val s = state) {
        is LabelScanState.Capturing -> PhotoCaptureScreen(
            title = "Nährwerttabelle scannen",
            instructions = "Auslösen → scharfes Foto → Werte werden danach ausgelesen",
            onPhotoCaptured = { bitmap -> vm.analyzePhoto(bitmap) },
            onNavigateBack = onNavigateBack
        )
        is LabelScanState.Analyzing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Lese Nährwerttabelle…")
            }
        }
        is LabelScanState.CapturingFront -> PhotoCaptureScreen(
            title = "Packung von vorne",
            instructions = "Vorderseite fotografieren – Name und Marke werden übernommen",
            onPhotoCaptured = { bitmap -> vm.analyzeFrontPhoto(bitmap, s.result) },
            onNavigateBack = { vm.captureFrontCancel(s.result) }
        )
        is LabelScanState.AnalyzingFront -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Lese Produktname…")
            }
        }
        is LabelScanState.Result -> LabelResultView(
            result = s.result,
            barcode = productBarcode,
            onScanBarcode = { showScanner = true },
            onPhotoName = { current -> vm.captureFront(current) },
            onSave = { name, result, portionG -> vm.saveAsProduct(name, result, portionG, productBarcode) },
            onSaveAndLog = { name, result, portionG, amountG ->
                vm.saveAndLog(name, result, portionG, productBarcode, amountG, defaultMealForNow())
            },
            onRetake = { vm.retake() },
            onBack = onNavigateBack
        )
        is LabelScanState.Error -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Text(s.message, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { vm.retake() }) { Text("Erneut versuchen") }
            }
        }
        is LabelScanState.Saved -> LaunchedEffect(Unit) { onNavigateBack() }
    }
}

/** Ganze Gramm ohne Nachkommastellen – Etikettangaben sind nie feiner. */
private fun gramsText(value: Float): String = value.toInt().toString()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabelResultView(
    result: NutritionLabelResult,
    barcode: String?,
    onScanBarcode: () -> Unit,
    onPhotoName: (NutritionLabelResult) -> Unit,
    onSave: (String, NutritionLabelResult, Float) -> Unit,
    onSaveAndLog: (String, NutritionLabelResult, Float, Float) -> Unit,
    onRetake: () -> Unit,
    onBack: () -> Unit
) {
    var name     by remember(result) { mutableStateOf(result.productName.ifBlank { "" }) }
    var calories by remember(result) { mutableStateOf(result.caloriesPer100g.toInt().toString()) }
    var protein  by remember(result) { mutableStateOf(result.proteinPer100g.toString()) }
    var carbs    by remember(result) { mutableStateOf(result.carbsPer100g.toString()) }
    var fat      by remember(result) { mutableStateOf(result.fatPer100g.toString()) }
    var fiber    by remember(result) { mutableStateOf(result.fiberPer100g.toString()) }
    // Portionsgrösse vom Etikett übernehmen, statt immer 100 g anzunehmen.
    var portionG by remember(result) {
        mutableStateOf(
            if (result.portionSizeG > 0f) gramsText(result.portionSizeG) else "100"
        )
    }
    // Menge fürs Tagebuch; leer = Portionsgrösse
    var amountG  by remember(result) { mutableStateOf("") }
    var saved    by remember { mutableStateOf(false) }

    // Etikett-Werte inkl. Mikros (Vitamine/Mineralstoffe) aus dem Scan, Felder mit Nutzer-Korrekturen
    fun edited() = result.copy(
        caloriesPer100g = calories.replace(',', '.').toFloatOrNull() ?: 0f,
        proteinPer100g  = protein.replace(',', '.').toFloatOrNull()  ?: 0f,
        carbsPer100g    = carbs.replace(',', '.').toFloatOrNull()    ?: 0f,
        fatPer100g      = fat.replace(',', '.').toFloatOrNull()      ?: 0f,
        fiberPer100g    = fiber.replace(',', '.').toFloatOrNull()    ?: 0f,
        productName     = name
    )
    fun portion() = portionG.replace(',', '.').toFloatOrNull() ?: 100f
    fun amount()  = amountG.replace(',', '.').toFloatOrNull() ?: portion()

    val nameError = name.isBlank() && saved

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Nährwerte erkannt") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } }
            )
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            saved = true
                            if (name.isNotBlank()) onSaveAndLog(name, edited(), portion(), amount())
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Speichern & ins Tagebuch eintragen") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f)) { Text("Neu fotografieren") }
                        OutlinedButton(
                            onClick = {
                                saved = true
                                if (name.isNotBlank()) onSave(name, edited(), portion())
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Nur speichern") }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Automatisch aus dem Foto erkannt – bitte kurz prüfen.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("Produktname *") },
                isError = nameError,
                supportingText = {
                    if (nameError) Text("Name darf nicht leer sein")
                    else if (result.brand.isNotBlank()) Text("Marke: ${result.brand}")
                },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )

            // Name und Marke stehen auf der Vorderseite, nicht bei der Nährwerttabelle.
            OutlinedButton(
                onClick = { onPhotoName(edited()) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Name von der Packung fotografieren")
            }

            // Ohne Barcode ist das Produkt beim nächsten Einkauf nur über die Suche findbar.
            OutlinedButton(onClick = onScanBarcode, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.QrCodeScanner, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (barcode.isNullOrBlank()) "Barcode scannen (für den nächsten Einkauf)"
                    else "Barcode $barcode – neu scannen"
                )
            }

            OutlinedTextField(
                value = portionG,
                onValueChange = { portionG = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text("Portionsgrösse (g)") },
                supportingText = {
                    if (result.portionSizeG > 0f) Text("Von der Packung: ${gramsText(result.portionSizeG)} g")
                    else Text("z. B. 50 g bei einem Riegel")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            OutlinedTextField(
                value = amountG,
                onValueChange = { amountG = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text("Menge fürs Tagebuch (g)") },
                placeholder = { Text(portionG.ifBlank { "100" }) },
                supportingText = { Text("Leer = Portionsgrösse") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            // Ganze Packung gegessen ist der häufigste Fall bei Riegeln und Fertigprodukten.
            if (result.packageSizeG > 0f) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { amountG = gramsText(result.packageSizeG) },
                        label = { Text("Ganze Packung (${gramsText(result.packageSizeG)} g)") }
                    )
                    if (result.portionSizeG > 0f) {
                        AssistChip(
                            onClick = { amountG = gramsText(result.portionSizeG) },
                            label = { Text("1 Portion (${gramsText(result.portionSizeG)} g)") }
                        )
                    }
                }
            }

            Text("Pro 100 g", fontWeight = FontWeight.SemiBold)
            LabelField("Kalorien (kcal)", calories) { calories = it }
            LabelField("Protein (g)", protein) { protein = it }
            LabelField("Kohlenhydrate (g)", carbs) { carbs = it }
            LabelField("Fett (g)", fat) { fat = it }
            LabelField("Ballaststoffe (g)", fiber) { fiber = it }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun LabelField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(), singleLine = true
    )
}
