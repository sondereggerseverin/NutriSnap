package ch.nutrisnap.app.ui.screens.export

import ch.nutrisnap.app.ui.theme.NutriFont
import android.app.Application
import android.content.Intent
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
import ch.nutrisnap.app.data.supabase.SyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)

private fun csvEscape(s: String): String =
    if (s.contains(',') || s.contains('"') || s.contains('\n'))
        "\"" + s.replace("\"", "\"\"") + "\""
    else s

class ExportViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val pdfReportGenerator = PdfReportGenerator(app, db)

    suspend fun generateAndShareWeeklyReport() = withContext(Dispatchers.IO) {
        val file = pdfReportGenerator.generateWeeklyReport()
        withContext(Dispatchers.Main) { pdfReportGenerator.shareReport(file) }
    }

    suspend fun generateAndShareMonthlyReport() = withContext(Dispatchers.IO) {
        val file = pdfReportGenerator.generateMonthlyReport()
        withContext(Dispatchers.Main) { pdfReportGenerator.shareReport(file) }
    }

    suspend fun buildDiaryCsv(): String = withContext(Dispatchers.IO) {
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
    suspend fun buildDiaryJson(): String = withContext(Dispatchers.IO) {
        val entries = db.diaryDao().getAllOnce()
        buildString {
            append("{\n  \"format\": \"nutrisnap-diary-v1\",\n  \"entries\": [\n")
            entries.forEachIndexed { i, e ->
                if (i > 0) append(",\n")
                append("    {")
                append("\"id\":").append(e.id).append(",")
                append("\"date\":\"").append(e.dateStr).append("\",")
                append("\"meal\":\"").append(e.mealType.name).append("\",")
                append("\"name\":\"").append(e.foodName.replace("\\", "\\\\").replace("\"", "\\\"")).append("\",")
                append("\"amountGrams\":").append(e.amountGrams).append(",")
                append("\"calories\":").append(e.calories).append(",")
                append("\"protein\":").append(e.protein).append(",")
                append("\"carbs\":").append(e.carbs).append(",")
                append("\"fat\":").append(e.fat).append(",")
                append("\"fiber\":").append(e.fiber)
                e.snapshotBrand?.let { append(",\"brand\":\"").append(it.replace("\"", "'")).append("\"") }
                e.snapshotBarcode?.let { append(",\"barcode\":\"").append(it).append("\"") }
                append("}")
            }
            append("\n  ]\n}")
        }
    }

    suspend fun buildWeightCsv(): String = withContext(Dispatchers.IO) {
        val rows = db.weightDao().getAllOnce()
        buildString {
            appendLine("Datum,Gewicht_kg")
            rows.forEach { appendLine("${it.dateStr},${fmt(it.weightKg)}") }
        }
    }

    suspend fun buildInventoryCsv(): String = withContext(Dispatchers.IO) {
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

        val gson = com.google.gson.Gson()
        // Rezepte zuerst: Tagebuch-Einträge verweisen über die ID darauf.
        val recipeRepo = ch.nutrisnap.app.data.repository.RecipeRepository(db, getApplication<Application>())
        val recipeArr = root.optJSONArray("recipes") ?: JSONArray()
        val knownIds = db.recipeDao().getAllOnce().map { it.id }.toMutableSet()
        val recipeIds = HashMap<Long, Long>()
        val newRecipeIds = HashSet<Long>()
        for (i in 0 until recipeArr.length()) {
            val recipe = gson.fromJson(recipeArr.getJSONObject(i).toString(), ch.nutrisnap.app.data.model.Recipe::class.java)
            // ID nur behalten, wenn sie frei ist – sonst würde ein anderes Rezept ersetzt.
            // Sammlungen sind nicht Teil des Backups.
            val newId = recipeRepo.saveRecipe(
                recipe.copy(id = if (recipe.id in knownIds) 0L else recipe.id, collectionId = null)
            )
            recipeIds[recipe.id] = newId
            if (knownIds.add(newId)) newRecipeIds.add(newId)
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
                snapshotBarcode = o.optString("barcode").takeIf { it.isNotBlank() }
            )
            if (listOf(entry.dateStr, entry.mealType.name, entry.foodName, entry.calories.toInt()) in existingDiary) continue
            newEntries += entry
        }
        // Am Stück: einzeln löst jeder Eintrag eine Aktualisierung aller offenen Ansichten aus.
        db.withTransaction { newEntries.forEach { db.diaryDao().insert(it) } }

        var weightsUpserted = 0
        val weightRepo = ch.nutrisnap.app.data.repository.WeightRepository(db)
        val wArr = root.optJSONArray("weights") ?: JSONArray()
        for (i in 0 until wArr.length()) {
            val o = wArr.getJSONObject(i)
            val date = runCatching { java.time.LocalDate.parse(o.getString("date")) }.getOrNull() ?: continue
            // Über das Repository: Sonst überschreibt der nächste Abgleich das Gewicht mit dem Cloud-Stand.
            weightRepo.logWeight(date, o.getDouble("weightKg").toFloat())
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

    suspend fun diaryCount(): Int = withContext(Dispatchers.IO) { db.diaryDao().getAllOnce().size }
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

    var pendingContent by remember { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val content = pendingContent
        if (uri != null && content != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                    }
                }.onSuccess { snackbar.showSnackbar("✓ Datei gespeichert") }
                    .onFailure { snackbar.showSnackbar("Speichern fehlgeschlagen") }
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Datei leer")
                }
                val result = vm.importFullBackupJson(text)
                diaryCount = vm.diaryCount()
                weightCount = vm.weightCount()
                inventoryCount = vm.inventoryCount()
                snackbar.showSnackbar(
                    "Import: ${result.summary}"
                )
            }.onFailure { e ->
                snackbar.showSnackbar("Import fehlgeschlagen: ${e.message?.take(80) ?: "unbekannt"}")
            }
        }
    }

    fun share(content: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_TEXT, content)
        }
        context.startActivity(Intent.createChooser(intent, "Daten teilen"))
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
                onSave = {
                    scope.launch {
                        pendingContent = vm.buildDiaryCsv()
                        saveLauncher.launch("nutrisnap_tagebuch.csv")
                    }
                },
                onShare = { scope.launch { share(vm.buildDiaryCsv()) } }
            )

            ExportCard(
                title = "Ernährungstagebuch (JSON)",
                subtitle = "nutrisnap-diary-v1 · inkl. Snapshot-Felder",
                icon = Icons.Default.Code,
                onSave = {
                    scope.launch {
                        pendingContent = vm.buildDiaryJson()
                        saveLauncher.launch("nutrisnap_tagebuch.json")
                    }
                },
                onShare = {
                    scope.launch {
                        val json = vm.buildDiaryJson()
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(android.content.Intent.EXTRA_TEXT, json)
                        }
                        context.startActivity(android.content.Intent.createChooser(intent, "JSON teilen"))
                    }
                }
            )

            ExportCard(
                title = "Gewichtsverlauf",
                subtitle = "$weightCount Einträge",
                icon = Icons.Default.MonitorWeight,
                onSave = {
                    scope.launch {
                        pendingContent = vm.buildWeightCsv()
                        saveLauncher.launch("nutrisnap_gewicht.csv")
                    }
                },
                onShare = { scope.launch { share(vm.buildWeightCsv()) } }
            )

            ExportCard(
                title = "Inventar (CSV)",
                subtitle = "$inventoryCount Einträge · mit Ablaufdatum",
                icon = Icons.Default.Kitchen,
                onSave = {
                    scope.launch {
                        pendingContent = vm.buildInventoryCsv()
                        saveLauncher.launch("nutrisnap_inventar.csv")
                    }
                },
                onShare = { scope.launch { share(vm.buildInventoryCsv()) } }
            )

            ExportCard(
                title = "Vollbackup (JSON)",
                subtitle = "Tagebuch, Gewicht, Inventar, Rezepte und Profil",
                icon = Icons.Default.Backup,
                onSave = {
                    scope.launch {
                        pendingContent = vm.buildFullBackupJson()
                        saveLauncher.launch("nutrisnap_backup.json")
                    }
                },
                onShare = {
                    scope.launch {
                        val json = vm.buildFullBackupJson()
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(android.content.Intent.EXTRA_TEXT, json)
                        }
                        context.startActivity(android.content.Intent.createChooser(intent, "Backup teilen"))
                    }
                }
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
                            onClick = {
                                scope.launch {
                                    runCatching { vm.generateAndShareWeeklyReport() }
                                        .onFailure { snackbar.showSnackbar("Report fehlgeschlagen") }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Wochenreport", fontSize = NutriFont.Body) }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    runCatching { vm.generateAndShareMonthlyReport() }
                                        .onFailure { snackbar.showSnackbar("Report fehlgeschlagen") }
                                }
                            },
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
