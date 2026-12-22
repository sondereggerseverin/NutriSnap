package ch.nutrisnap.app.ui.screens.export

import ch.nutrisnap.app.ui.theme.NutriFont
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.room.withTransaction
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.api.WebDavClient
import ch.nutrisnap.app.data.repository.PdfReportGenerator
import ch.nutrisnap.app.data.repository.RecipeRepository
import ch.nutrisnap.app.data.supabase.SyncManager
import ch.nutrisnap.app.utils.shareDir
import ch.nutrisnap.app.utils.shareFileIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)

private fun csvEscape(s: String): String =
    if (s.contains(',') || s.contains('"') || s.contains('\n'))
        "\"" + s.replace("\"", "\"\"") + "\""
    else s

/** Was sich exportieren lässt. Der Typ muss zur Endung passen, sonst hängt Android eine zweite an («.json.csv»). */
enum class ExportFile(val fileName: String, val mimeType: String) {
    DIARY_CSV("nutrisnap_tagebuch.csv", CSV),
    DIARY_JSON("nutrisnap_tagebuch.json", JSON),
    WEIGHT_CSV("nutrisnap_gewicht.csv", CSV),
    INVENTORY_CSV("nutrisnap_inventar.csv", CSV),
    FULL_BACKUP("nutrisnap_backup.json", JSON)
}

private const val CSV = "text/csv"
private const val JSON = "application/json"

class ExportViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val pdfReportGenerator = PdfReportGenerator(app, db)

    suspend fun reportIntent(monthly: Boolean): Intent = withContext(Dispatchers.IO) {
        val file = if (monthly) pdfReportGenerator.generateMonthlyReport() else pdfReportGenerator.generateWeeklyReport()
        shareFileIntent(getApplication(), file, "application/pdf")
    }

    private suspend fun build(file: ExportFile): String = when (file) {
        ExportFile.DIARY_CSV -> buildDiaryCsv()
        ExportFile.DIARY_JSON -> buildDiaryJson()
        ExportFile.WEIGHT_CSV -> buildWeightCsv()
        ExportFile.INVENTORY_CSV -> buildInventoryCsv()
        ExportFile.FULL_BACKUP -> buildFullBackupJson()
    }

    suspend fun save(file: ExportFile, target: Uri) = withContext(Dispatchers.IO) {
        val bytes = build(file).toByteArray()
        val resolver = getApplication<Application>().contentResolver
        // «wt» kürzt eine bestehende Datei; sonst bliebe beim Überschreiben ein alter Rest stehen.
        val out = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull() ?: resolver.openOutputStream(target)
        (out ?: error("Ziel nicht beschreibbar")).use { it.write(bytes) }
    }

    suspend fun shareIntent(file: ExportFile): Intent = withContext(Dispatchers.IO) {
        val shared = File(shareDir(getApplication()), file.fileName)
        shared.writeText(build(file))
        shareFileIntent(getApplication(), shared, file.mimeType)
    }

    private suspend fun buildDiaryCsv(): String = withContext(Dispatchers.IO) {
        val entries = db.diaryDao().getAllOnce()
        buildString {
            appendLine("Datum,Mahlzeit,Lebensmittel,Menge_g,Kalorien,Protein_g,Kohlenhydrate_g,Fett_g")
            entries.forEach { e ->
                appendLine(
                    listOf(
                        e.dateStr, e.mealType.name, csvEscape(e.foodName),
                        fmt(e.amountGrams), fmt(e.calories), fmt(e.protein),
                        fmt(e.carbs), fmt(e.fat)
                    ).joinToString(",")
                )
            }
        }
    }

    /** JSON-Export analog OpenNutriTracker (stabile Schema-Felder). */
    private suspend fun buildDiaryJson(): String = withContext(Dispatchers.IO) {
        val entries = db.diaryDao().getAllOnce()
        buildString {
            append("{\n  \"format\": \"nutrisnap-diary-v1\",\n  \"entries\": [\n")
            entries.forEachIndexed { i, e ->
                if (i > 0) append(",\n")
                append("    {")
                append("\"id\":").append(e.id).append(",")
                append("\"date\":\"").append(e.dateStr).append("\",")
                append("\"meal\":\"").append(e.mealType.name).append("\",")
                append("\"name\":").append(JSONObject.quote(e.foodName)).append(",")
                append("\"amountGrams\":").append(e.amountGrams).append(",")
                append("\"calories\":").append(e.calories).append(",")
                append("\"protein\":").append(e.protein).append(",")
                append("\"carbs\":").append(e.carbs).append(",")
                append("\"fat\":").append(e.fat).append(",")
                append("\"fiber\":").append(e.fiber)
                e.snapshotBrand?.let { append(",\"brand\":").append(JSONObject.quote(it)) }
                e.snapshotBarcode?.let { append(",\"barcode\":").append(JSONObject.quote(it)) }
                append("}")
            }
            append("\n  ]\n}")
        }
    }

    private suspend fun buildWeightCsv(): String = withContext(Dispatchers.IO) {
        val rows = db.weightDao().getAllOnce()
        buildString {
            appendLine("Datum,Gewicht_kg")
            rows.forEach { appendLine("${it.dateStr},${fmt(it.weightKg)}") }
        }
    }

    private suspend fun buildInventoryCsv(): String = withContext(Dispatchers.IO) {
        val rows = db.inventoryDao().getAllOnce()
        buildString {
            appendLine("Name,Menge,Einheit,Ort,Notizen,Barcode,Ablaufdatum")
            rows.forEach { e ->
                appendLine(
                    listOf(
                        csvEscape(e.name),
                        fmt(e.quantity),
                        csvEscape(e.unit),
                        csvEscape(e.location),
                        csvEscape(e.notes),
                        csvEscape(e.barcode.orEmpty()),
                        csvEscape(e.expiresAt?.let { ch.nutrisnap.app.domain.InventoryExpiry.format(it) }.orEmpty())
                    ).joinToString(",")
                )
            }
        }
    }


    /**
     * Vollbackup (nutrisnap-backup-v1): Tagebuch, Gewicht, Inventar, Rezepte samt
     * Komponenten und Profil. API-Keys und Zugangsdaten bleiben bewusst draussen.
     */
    suspend fun buildFullBackupJson(): String = withContext(Dispatchers.IO) {
        val diary = db.diaryDao().getAllOnce()
        val weights = db.weightDao().getAllOnce()
        val inventory = db.inventoryDao().getAllOnce()
        val root = JSONObject()
        root.put("format", "nutrisnap-backup-v1")
        root.put("exportedAt", java.time.Instant.now().toString())
        val diaryArr = JSONArray()
        diary.forEach { e ->
            diaryArr.put(JSONObject().apply {
                put("date", e.dateStr)
                put("meal", e.mealType.name)
                put("name", e.foodName)
                put("foodItemId", e.foodItemId)
                put("amountGrams", e.amountGrams.toDouble())
                put("calories", e.calories.toDouble())
                put("protein", e.protein.toDouble())
                put("carbs", e.carbs.toDouble())
                put("fat", e.fat.toDouble())
                put("fiber", e.fiber.toDouble())
                put("sugar", e.sugar.toDouble())
                put("saturatedFat", e.saturatedFat.toDouble())
                put("salt", e.salt.toDouble())
                put("sodium", e.sodium.toDouble())
                e.snapshotBrand?.let { put("brand", it) }
                e.snapshotBarcode?.let { put("barcode", it) }
                // Ohne diese Angaben stünde nach dem Einlesen «0.8 Portionen» statt «180 g»,
                // die Reihenfolge wäre weg und Korrekturen liessen sich nicht mehr aufheben.
                if (e.sortOrder != 0) put("sortOrder", e.sortOrder)
                e.matchedRecipeId?.let { put("matchedRecipeId", it) }
                if (e.isGloballyOverridden) put("overridden", true)
                e.snapshotSource?.let { put("source", it) }
                e.snapshotImageUrl?.let { put("imageUrl", it) }
                mapOf(
                    "recipeGrams" to e.recipeGrams,
                    "originalCalories" to e.originalCalories, "originalProtein" to e.originalProtein,
                    "originalCarbs" to e.originalCarbs, "originalFat" to e.originalFat, "originalFiber" to e.originalFiber,
                    "caloriesPer100g" to e.snapshotCaloriesPer100g, "proteinPer100g" to e.snapshotProteinPer100g,
                    "carbsPer100g" to e.snapshotCarbsPer100g, "fatPer100g" to e.snapshotFatPer100g
                ).forEach { (key, value) -> value?.let { put(key, it.toDouble()) } }
            })
        }
        root.put("diary", diaryArr)
        val wArr = JSONArray()
        weights.forEach { w ->
            wArr.put(JSONObject().apply {
                put("date", w.dateStr)
                put("weightKg", w.weightKg.toDouble())
            })
        }
        root.put("weights", wArr)
        val iArr = JSONArray()
        inventory.forEach { item ->
            iArr.put(JSONObject().apply {
                put("name", item.name)
                put("quantity", item.quantity.toDouble())
                put("unit", item.unit)
                put("location", item.location)
                put("notes", item.notes)
                item.barcode?.let { put("barcode", it) }
                item.foodItemId?.let { put("foodItemId", it) }
                item.expiresAt?.let { put("expiresAt", it) }
            })
        }
        root.put("inventory", iArr)
        val gson = com.google.gson.Gson()
        val recipes = db.recipeDao().getAllOnce()
        root.put("recipes", JSONArray(gson.toJson(recipes)))
        root.put(
            "recipeComponents",
            JSONArray(gson.toJson(recipes.flatMap { db.recipeComponentDao().getForRecipeOnce(it.id) }))
        )
        val profile = ch.nutrisnap.app.data.repository.UserProfileRepository(db).get().first()
        if (profile.weightKg > 0f) root.put("profile", JSONObject(gson.toJson(profile)))
        root.toString(2)
    }

    data class BackupImportResult(
        val diaryAdded: Int,
        val weightsUpserted: Int,
        val inventoryAdded: Int,
        val recipesAdded: Int = 0,
        val profileRestored: Boolean = false
    ) {
        val summary: String
            get() = "$diaryAdded Tagebuch, $weightsUpserted Gewicht, $inventoryAdded Inventar, $recipesAdded Rezepte" +
                if (profileRestored) ", Profil" else ""
    }

    /**
     * Importiert nutrisnap-backup-v1 (Merge: Tagebuch anhängen, Gewicht ersetzen pro Datum,
     * Inventar neu anlegen bzw. Menge bei gleichem Barcode addieren).
     */
    suspend fun importFullBackupJson(json: String): BackupImportResult = withContext(Dispatchers.IO) {
        val root = JSONObject(json)
        val format = root.optString("format")
        require(format == "nutrisnap-backup-v1") { "Unbekanntes Format: $format" }
        SyncManager.requireFirstSync(getApplication<Application>())

        val gson = com.google.gson.Gson()
        // Rezepte zuerst: Tagebuch-Einträge verweisen über die ID darauf.
        val recipeArr = root.optJSONArray("recipes") ?: JSONArray()
        val existingRecipes = db.recipeDao().getAllOnce()
        val knownIds = existingRecipes.mapTo(HashSet()) { it.id }
        val idByContent = existingRecipes.associateTo(HashMap()) { RecipeRepository.contentFingerprint(it) to it.id }
        val recipeIds = HashMap<Long, Long>()
        val newRecipeIds = HashSet<Long>()
        // Am Stück und ohne einzelne Uploads: Der Abgleich am Schluss schickt alle zusammen.
        db.withTransaction {
            for (i in 0 until recipeArr.length()) {
                val recipe = gson.fromJson(recipeArr.getJSONObject(i).toString(), ch.nutrisnap.app.data.model.Recipe::class.java)
                    .withoutNullArtifacts().withGuessedCategoryIfEmpty()
                recipeIds[recipe.id] = idByContent.getOrPut(RecipeRepository.contentFingerprint(recipe)) {
                    // ID nur behalten, wenn sie frei ist – sonst würde ein anderes Rezept ersetzt.
                    // Sammlungen sind nicht Teil des Backups.
                    db.recipeDao().insert(
                        recipe.copy(id = if (recipe.id in knownIds) 0L else recipe.id, collectionId = null)
                    ).also { knownIds.add(it); newRecipeIds.add(it) }
                }
            }
        }
        val componentArr = root.optJSONArray("recipeComponents") ?: JSONArray()
        val components = (0 until componentArr.length()).mapNotNull { i ->
            val c = gson.fromJson(
                componentArr.getJSONObject(i).toString(), ch.nutrisnap.app.data.model.RecipeComponent::class.java
            )
            recipeIds[c.recipeId]?.takeIf { it in newRecipeIds }?.let { c.copy(id = 0, recipeId = it) }
        }
        if (components.isNotEmpty()) db.recipeComponentDao().insertAll(components)

        var profileRestored = false
        root.optJSONObject("profile")?.let { o ->
            // Nur auf einem frischen Gerät – ein bestehendes Profil wird nie überschrieben.
            val profileRepo = ch.nutrisnap.app.data.repository.UserProfileRepository(db)
            if (profileRepo.get().first().weightKg <= 0f) {
                profileRepo.update(gson.fromJson(o.toString(), ch.nutrisnap.app.data.repository.UserProfile::class.java))
                profileRestored = true
            }
        }

        // Schon vorhandene Einträge überspringen, damit ein zweiter Import nichts verdoppelt.
        val existingDiary = db.diaryDao().getAllOnce()
            .mapTo(HashSet()) { listOf(it.dateStr, it.mealType.name, it.foodName, it.calories.toInt()) }
        val newEntries = mutableListOf<ch.nutrisnap.app.data.model.DiaryEntry>()
        val diaryArr = root.optJSONArray("diary") ?: JSONArray()
        for (i in 0 until diaryArr.length()) {
            val o = diaryArr.getJSONObject(i)
            val meal = runCatching {
                ch.nutrisnap.app.data.model.MealType.valueOf(o.getString("meal"))
            }.getOrDefault(ch.nutrisnap.app.data.model.MealType.LUNCH)
            fun number(key: String): Float? = o.optDouble(key).toFloat().takeUnless { it.isNaN() }
            val entry = ch.nutrisnap.app.data.model.DiaryEntry(
                foodItemId = o.optInt("foodItemId", -999).let { old ->
                    val mapped = if (old < 0 && old != ch.nutrisnap.app.data.model.MANUAL_FOOD_ITEM_ID) recipeIds[-old.toLong()] else null
                    mapped?.let { ch.nutrisnap.app.data.model.recipeDiaryFoodItemId(it) } ?: old
                },
                foodName = o.getString("name"),
                amountGrams = o.optDouble("amountGrams", 0.0).toFloat(),
                mealType = meal,
                dateStr = o.getString("date"),
                calories = o.optDouble("calories", 0.0).toFloat(),
                protein = o.optDouble("protein", 0.0).toFloat(),
                carbs = o.optDouble("carbs", 0.0).toFloat(),
                fat = o.optDouble("fat", 0.0).toFloat(),
                fiber = o.optDouble("fiber", 0.0).toFloat(),
                sugar = o.optDouble("sugar", 0.0).toFloat(),
                saturatedFat = o.optDouble("saturatedFat", 0.0).toFloat(),
                salt = o.optDouble("salt", 0.0).toFloat(),
                sodium = o.optDouble("sodium", 0.0).toFloat(),
                snapshotBrand = o.optString("brand").takeIf { it.isNotBlank() },
                snapshotBarcode = o.optString("barcode").takeIf { it.isNotBlank() },
                sortOrder = o.optInt("sortOrder", 0),
                matchedRecipeId = o.optLong("matchedRecipeId").takeIf { it > 0L }?.let { recipeIds[it] },
                recipeGrams = number("recipeGrams"),
                isGloballyOverridden = o.optBoolean("overridden", false),
                originalCalories = number("originalCalories"),
                originalProtein = number("originalProtein"),
                originalCarbs = number("originalCarbs"),
                originalFat = number("originalFat"),
                originalFiber = number("originalFiber"),
                snapshotCaloriesPer100g = number("caloriesPer100g"),
                snapshotProteinPer100g = number("proteinPer100g"),
                snapshotCarbsPer100g = number("carbsPer100g"),
                snapshotFatPer100g = number("fatPer100g"),
                snapshotSource = o.optString("source").takeIf { it.isNotBlank() },
                snapshotImageUrl = o.optString("imageUrl").takeIf { it.isNotBlank() }
            )
            if (listOf(entry.dateStr, entry.mealType.name, entry.foodName, entry.calories.toInt()) in existingDiary) continue
            newEntries += entry
        }
        // Am Stück: einzeln löst jeder Eintrag eine Aktualisierung aller offenen Ansichten aus.
        db.withTransaction { newEntries.forEach { db.diaryDao().insert(it) } }

        var weightsUpserted = 0
        val weightRepo = ch.nutrisnap.app.data.repository.WeightRepository(db)
        val knownWeights = db.weightDao().getAllOnce().associate { it.dateStr to it.weightKg }
        val wArr = root.optJSONArray("weights") ?: JSONArray()
        for (i in 0 until wArr.length()) {
            val o = wArr.getJSONObject(i)
            val date = runCatching { java.time.LocalDate.parse(o.getString("date")) }.getOrNull() ?: continue
            val kg = o.getDouble("weightKg").toFloat()
            if (knownWeights[date.toString()] == kg) continue
            // Über das Repository: Sonst überschreibt der nächste Abgleich das Gewicht mit dem Cloud-Stand.
            weightRepo.logWeight(date, kg)
            weightsUpserted++
        }

        var inventoryAdded = 0
        val invRepo = ch.nutrisnap.app.data.repository.InventoryRepository(db)
        val iArr = root.optJSONArray("inventory") ?: JSONArray()
        for (i in 0 until iArr.length()) {
            val o = iArr.getJSONObject(i)
            val barcode = o.optString("barcode").takeIf { it.isNotBlank() }
            val qty = o.optDouble("quantity", 1.0).toFloat()
            val existing = barcode?.let { invRepo.getByBarcode(it) }
            if (existing != null) {
                invRepo.updateQuantity(existing.id, existing.quantity + qty)
            } else {
                invRepo.upsert(
                    ch.nutrisnap.app.data.model.InventoryItem(
                        name = o.getString("name"),
                        quantity = qty.coerceAtLeast(0.1f),
                        unit = o.optString("unit", "Stk").ifBlank { "Stk" },
                        location = o.optString("location", ""),
                        notes = o.optString("notes", ""),
                        barcode = barcode,
                        foodItemId = if (o.has("foodItemId") && !o.isNull("foodItemId")) o.getLong("foodItemId") else null,
                        expiresAt = if (o.has("expiresAt") && !o.isNull("expiresAt")) o.getLong("expiresAt") else null
                    )
                )
                inventoryAdded++
            }
        }
        SyncManager.requestFullSync(getApplication<Application>())
        BackupImportResult(newEntries.size, weightsUpserted, inventoryAdded, newRecipeIds.size, profileRestored)
    }

    suspend fun diaryCount(): Int = db.diaryDao().getAllIds().size
    suspend fun weightCount(): Int = withContext(Dispatchers.IO) { db.weightDao().getAllOnce().size }
    suspend fun inventoryCount(): Int = withContext(Dispatchers.IO) { db.inventoryDao().getAllOnce().size }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(
    onBack: () -> Unit = {},
    vm: ExportViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var diaryCount by remember { mutableStateOf(0) }
    var weightCount by remember { mutableStateOf(0) }
    var inventoryCount by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        diaryCount = vm.diaryCount()
        weightCount = vm.weightCount()
        inventoryCount = vm.inventoryCount()
    }

    // Nur die Art merken, nicht den Inhalt: Der kann mehrere MB gross sein und ginge verloren,
    // wenn Android die App schliesst, während die Dateiauswahl offen ist.
    var pending by rememberSaveable { mutableStateOf<ExportFile?>(null) }
    // Bei einem grossen Tagebuch dauert das Zusammenstellen einen Moment.
    var busy by remember { mutableStateOf(false) }
    fun work(failure: String, block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            val result = runCatching { block() }
            busy = false
            if (result.isFailure) snackbar.showSnackbar(failure)
        }
    }
    val onTarget: (Uri?) -> Unit = { uri ->
        val file = pending
        if (uri != null && file != null) work("Speichern fehlgeschlagen") {
            vm.save(file, uri)
            scope.launch { snackbar.showSnackbar("✓ Datei gespeichert") }
        }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CSV), onTarget)
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON), onTarget)
    fun save(file: ExportFile) {
        pending = file
        (if (file.mimeType == CSV) saveCsv else saveJson).launch(file.fileName)
    }

    fun share(file: ExportFile) = work("Teilen fehlgeschlagen") { context.startActivity(vm.shareIntent(file)) }

    val openBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Datei leer")
                }
                vm.importFullBackupJson(text).also {
                    diaryCount = vm.diaryCount()
                    weightCount = vm.weightCount()
                    inventoryCount = vm.inventoryCount()
                }
            }
            busy = false
            snackbar.showSnackbar(
                result.fold(
                    { "Import: ${it.summary}" },
                    { "Import fehlgeschlagen: ${it.message?.take(80) ?: "unbekannt"}" }
                )
            )
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Daten exportieren") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                }
            )
        }
    ) { padding ->
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(padding))
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "Exportiere deine Daten als CSV-Datei – z.B. für Excel, Google Sheets oder dein Backup.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ExportCard(
                title = "Ernährungstagebuch (CSV)",
                subtitle = "$diaryCount Einträge",
                icon = Icons.Default.MenuBook,
                onSave = { save(ExportFile.DIARY_CSV) },
                onShare = { share(ExportFile.DIARY_CSV) }
            )

            ExportCard(
                title = "Ernährungstagebuch (JSON)",
                subtitle = "nutrisnap-diary-v1 · inkl. Snapshot-Felder",
                icon = Icons.Default.Code,
                onSave = { save(ExportFile.DIARY_JSON) },
                onShare = { share(ExportFile.DIARY_JSON) }
            )

            ExportCard(
                title = "Gewichtsverlauf",
                subtitle = "$weightCount Einträge",
                icon = Icons.Default.MonitorWeight,
                onSave = { save(ExportFile.WEIGHT_CSV) },
                onShare = { share(ExportFile.WEIGHT_CSV) }
            )

            ExportCard(
                title = "Inventar (CSV)",
                subtitle = "$inventoryCount Einträge · mit Ablaufdatum",
                icon = Icons.Default.Kitchen,
                onSave = { save(ExportFile.INVENTORY_CSV) },
                onShare = { share(ExportFile.INVENTORY_CSV) }
            )

            ExportCard(
                title = "Vollbackup (JSON)",
                subtitle = "Tagebuch, Gewicht, Inventar, Rezepte und Profil",
                icon = Icons.Default.Backup,
                onSave = { save(ExportFile.FULL_BACKUP) },
                onShare = { share(ExportFile.FULL_BACKUP) }
            )

            Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("Backup importieren", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                            Text("nutrisnap-backup-v1 JSON · Merge (kein Löschen)", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Button(
                        onClick = { openBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Datei wählen", fontSize = NutriFont.Body)
                    }
                }
            }

            // ── WebDAV ──────────────────────────────────────────────────────
            var webdavUrl by remember { mutableStateOf("") }
            var webdavUser by remember { mutableStateOf("") }
            var webdavPassword by remember { mutableStateOf("") }
            var webdavPath by remember { mutableStateOf("nutrisnap_backup.json") }
            var webdavStatus by remember { mutableStateOf<String?>(null) }
            var webdavBusy by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                val cfg = WebDavClient.loadConfig(context.applicationContext as android.app.Application)
                webdavUrl = cfg.baseUrl
                webdavUser = cfg.user
                webdavPath = cfg.path
            }

            Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.CloudUpload, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("WebDAV-Backup", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                            Text("Nextcloud / ownCloud / beliebiger WebDAV-Server", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedTextField(
                        value = webdavUrl,
                        onValueChange = { webdavUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Server-URL") },
                        placeholder = { Text("https://cloud.example/remote.php/dav/files/user") }
                    )
                    OutlinedTextField(
                        value = webdavUser,
                        onValueChange = { webdavUser = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Benutzer") }
                    )
                    OutlinedTextField(
                        value = webdavPassword,
                        onValueChange = { webdavPassword = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Passwort / App-Passwort") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    OutlinedTextField(
                        value = webdavPath,
                        onValueChange = { webdavPath = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Dateipfad") },
                        placeholder = { Text("nutrisnap_backup.json") }
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                WebDavClient.saveConfig(
                                    context.applicationContext as android.app.Application,
                                    webdavUrl, webdavUser, webdavPassword, webdavPath
                                )
                                webdavPassword = ""
                                webdavStatus = "Zugangsdaten gespeichert"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Zugangsdaten speichern", fontSize = NutriFont.Body) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (webdavBusy) return@Button
                                scope.launch {
                                    webdavBusy = true
                                    webdavStatus = "Lade hoch…"
                                    // ggf. frische Credentials mit aktuellem Passwort-Feld
                                    if (webdavPassword.isNotBlank() || webdavUrl.isNotBlank()) {
                                        WebDavClient.saveConfig(
                                            context.applicationContext as android.app.Application,
                                            webdavUrl, webdavUser, webdavPassword, webdavPath
                                        )
                                        if (webdavPassword.isNotBlank()) webdavPassword = ""
                                    }
                                    val json = vm.buildFullBackupJson()
                                    val app = context.applicationContext as android.app.Application
                                    WebDavClient.upload(app, json)
                                        .onSuccess { webdavStatus = "✓ Backup hochgeladen" }
                                        .onFailure { webdavStatus = "Upload: ${it.message?.take(60)}" }
                                    webdavBusy = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !webdavBusy
                        ) {
                            Icon(Icons.Default.CloudUpload, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Hochladen", fontSize = NutriFont.Body)
                        }
                        OutlinedButton(
                            onClick = {
                                if (webdavBusy) return@OutlinedButton
                                scope.launch {
                                    webdavBusy = true
                                    webdavStatus = "Lade herunter…"
                                    if (webdavPassword.isNotBlank() || webdavUrl.isNotBlank()) {
                                        WebDavClient.saveConfig(
                                            context.applicationContext as android.app.Application,
                                            webdavUrl, webdavUser, webdavPassword, webdavPath
                                        )
                                        if (webdavPassword.isNotBlank()) webdavPassword = ""
                                    }
                                    val app = context.applicationContext as android.app.Application
                                    WebDavClient.download(app)
                                        .onSuccess { text ->
                                            runCatching {
                                                val result = vm.importFullBackupJson(text)
                                                diaryCount = vm.diaryCount()
                                                weightCount = vm.weightCount()
                                                inventoryCount = vm.inventoryCount()
                                                webdavStatus = "✓ Import: ${result.summary}"
                                            }.onFailure {
                                                webdavStatus = "Import: ${it.message?.take(60)}"
                                            }
                                        }
                                        .onFailure { webdavStatus = "Download: ${it.message?.take(60)}" }
                                    webdavBusy = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !webdavBusy
                        ) {
                            Icon(Icons.Default.CloudDownload, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Herunterladen", fontSize = NutriFont.Body)
                        }
                    }
                    webdavStatus?.let {
                        Text(it, fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.PictureAsPdf, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("PDF-Report", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                            Text("Kalorien, Makros & Gewicht als Bericht zum Teilen", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { work("Report fehlgeschlagen") { context.startActivity(vm.reportIntent(monthly = false)) } },
                            modifier = Modifier.weight(1f)
                        ) { Text("Wochenreport", fontSize = NutriFont.Body) }
                        OutlinedButton(
                            onClick = { work("Report fehlgeschlagen") { context.startActivity(vm.reportIntent(monthly = true)) } },
                            modifier = Modifier.weight(1f)
                        ) { Text("Monatsbericht", fontSize = NutriFont.Body) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                    Text(subtitle, fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp)); Text("Speichern", fontSize = NutriFont.Body)
                }
                OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Share, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp)); Text("Teilen", fontSize = NutriFont.Body)
                }
            }
        }
    }
}
