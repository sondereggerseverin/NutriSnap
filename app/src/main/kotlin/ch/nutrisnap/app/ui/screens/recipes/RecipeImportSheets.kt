package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.ui.theme.NutriFont
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.domain.UrlExtractor
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriRadius

// ── Import Sheet ──────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSheet(
    prefillUrl: String,
    isLoading: Boolean,
    error: String?,
    importPhase: String? = null,
    openAtManualCaption: Boolean = false,
    /** Optional: gründlicherer Re-Import (Score-Retry) statt nur Screenshot. */
    onImproveImport: ((String) -> Unit)? = null,
    onImport: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current; val vm: RecipesViewModel = viewModel()
    var url by remember(prefillUrl) { mutableStateOf(prefillUrl) }
    var showManual by remember(openAtManualCaption) { mutableStateOf(openAtManualCaption) }
    var manualTitle by remember { mutableStateOf("") }; var manualCaption by remember { mutableStateOf("") }
    var hybridScreenshots by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var clipboardJson by remember { mutableStateOf<String?>(null) }
    var jsonImportHint by remember { mutableStateOf<String?>(null) }
    val urlLower = url.lowercase()
    val isInstagram = "instagram.com" in urlLower || "instagr.am" in urlLower
    val isTikTok = "tiktok.com" in urlLower || "vm.tiktok.com" in urlLower
    val isSocial = isInstagram || isTikTok

    // Zwischenablage auf nutrisnap_recipe-JSON prüfen (Grok/Claude → 1-Tap ohne Notes)
    fun refreshClipboardJson() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        clipboardJson = clip?.takeIf {
            it.startsWith("{") && "nutrisnap_recipe" in it &&
                ch.nutrisnap.app.domain.RecipeJsonImport.tryParse(it) != null
        }
    }
    LaunchedEffect(Unit) { refreshClipboardJson() }

    fun decodePickedBitmap(uri: Uri): Bitmap? =
        ch.nutrisnap.app.utils.ImageDecodeUtils.decodeUri(context, uri, maxEdgePx = 2048)

    // Bild-Import / Hybrid-Screenshot: kein Crop (OCR braucht volle Tabelle/Text).
    // Mehrfachauswahl: z.B. TikTok-Caption über 2–3 Screenshots.
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        runCatching {
            val bitmaps = uris.mapNotNull { decodePickedBitmap(it) }
            if (bitmaps.isEmpty()) throw IllegalStateException("Bild konnte nicht geladen werden")
            vm.importFromImages(bitmaps)
        }
    }

    val hybridScreenshotPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        hybridScreenshots = uris.mapNotNull { decodePickedBitmap(it) }
    }

    LaunchedEffect(error) {
        if (error != null && isInstagram) showManual = true
    }
    // Beim Öffnen des Manual-Sheets Clipboard vorbefüllen (Caption nach „Instagram öffnen“).
    LaunchedEffect(showManual) {
        if (!showManual || manualCaption.isNotBlank()) return@LaunchedEffect
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        if (!clip.isNullOrBlank() && clip.length >= 40) {
            manualCaption = clip
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            if (!showManual) {
                Text(
                    "Rezept importieren",
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.Headline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Instagram, TikTok, Webseite oder KI-JSON",
                    fontSize = NutriFont.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))

                // KI-Rezept-JSON aus Zwischenablage (Grok/Claude) – ohne Notes-Umweg
                OutlinedButton(
                    onClick = {
                        refreshClipboardJson()
                        val json = clipboardJson
                        if (json != null) {
                            vm.importFromSharedJson(json)
                            onDismiss()
                        } else {
                            jsonImportHint = "Kein nutrisnap_recipe-JSON in der Zwischenablage. JSON in Grok/Claude kopieren, dann erneut tippen."
                        }
                    },
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Code, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (clipboardJson != null) "KI-Rezept-JSON importieren"
                        else "KI-JSON aus Zwischenablage"
                    )
                }
                if (clipboardJson != null) {
                    Text(
                        "JSON erkannt – 1-Tap Import, Nährwerte aus dem Chat bleiben erhalten.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
                    )
                } else if (jsonImportHint != null) {
                    Text(
                        jsonImportHint!!,
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))

                // Instagram-specific import button
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(NutriRadius.md),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    )
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.CameraAlt, null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Rezepte aus Instagram importieren",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = NutriFont.BodyLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Link kopieren und unten einfügen",
                            fontSize = NutriFont.Small,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Rezept aus Bild importieren")
                }
                Text(
                    "Ein oder mehrere Screenshots (z.B. TikTok Caption Seite 1+2)",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)
                )

                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Oder per Link", fontSize = NutriFont.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(value=url, onValueChange={url=it}, label={Text("URL einfügen")},
                    leadingIcon={Icon(Icons.Default.Link,null)}, modifier=Modifier.fillMaxWidth(), singleLine=true, isError=error!=null)
                if (error != null) Text(error, color=MaterialTheme.colorScheme.error, fontSize=NutriFont.Body, modifier=Modifier.padding(top=4.dp))

                // Hybrid: bei Instagram/TikTok optional Rezept-Screenshot(s) anhängen
                if (isSocial && url.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(NutriRadius.md),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                        )
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                "Caption leer oder unvollständig?",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = NutriFont.Body
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Link liefert Quelle + Vorschaubild. Ein oder mehrere Screenshots " +
                                    "liefern Zutaten und Zubereitung (z.B. Caption Seite 1 + 2).",
                                fontSize = NutriFont.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        hybridScreenshotPicker.launch(
                                            PickVisualMediaRequest(
                                                ActivityResultContracts.PickVisualMedia.ImageOnly
                                            )
                                        )
                                    },
                                    enabled = !isLoading,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.AddPhotoAlternate, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when (hybridScreenshots.size) {
                                            0 -> "Screenshot(s) wählen"
                                            1 -> "1 Screenshot gewählt"
                                            else -> "${hybridScreenshots.size} Screenshots gewählt"
                                        }
                                    )
                                }
                                if (hybridScreenshots.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    IconButton(
                                        onClick = { hybridScreenshots = emptyList() },
                                        enabled = !isLoading
                                    ) {
                                        Icon(Icons.Default.Close, "Entfernen")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        if (isSocial && hybridScreenshots.isNotEmpty()) {
                            vm.importHybridFromSocial(url.trim(), hybridScreenshots)
                        } else {
                            onImport(url.trim())
                        }
                    },
                    enabled = url.isNotBlank() && !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        when {
                            isLoading && !importPhase.isNullOrBlank() -> importPhase
                            isLoading -> "Importiere…"
                            isSocial && hybridScreenshots.isNotEmpty() ->
                                "Link + Screenshot(s) importieren"
                            else -> "Importieren"
                        }
                    )
                }
                if (isLoading && !importPhase.isNullOrBlank()) {
                    Text(
                        importPhase!!,
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                if (onImproveImport != null && isSocial && url.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { onImproveImport(url.trim()) },
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gründlicher neu importieren")
                    }
                    Text(
                        "Längerer Versuch mit Qualitäts-Retry – oft bessere Zutaten ohne Screenshot.",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (isInstagram) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick={showManual=true}, modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.ContentPaste,null,Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Caption manuell einfügen")
                    }
                }
            } else {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    if (!openAtManualCaption) IconButton(onClick={showManual=false}) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Zurück") }
                    Column(Modifier.weight(1f)) {
                        Text("Caption einfügen", fontWeight=FontWeight.Bold, fontSize=NutriFont.TitleLarge)
                        if (openAtManualCaption) Text("Instagram blockiert automatischen Import.", fontSize=NutriFont.Small, color=MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick={ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply{flags=Intent.FLAG_ACTIVITY_NEW_TASK}) }}, modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.OpenInNew,null,Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Instagram öffnen & Caption kopieren")
                }
                Spacer(Modifier.height(8.dp)); HorizontalDivider(); Spacer(Modifier.height(8.dp))
                OutlinedTextField(value=manualTitle, onValueChange={manualTitle=it}, label={Text("Titel (optional)")}, modifier=Modifier.fillMaxWidth(), singleLine=true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value=manualCaption, onValueChange={manualCaption=it}, label={Text("Caption einfügen")}, modifier=Modifier.fillMaxWidth().heightIn(min=140.dp), maxLines=12)
                Spacer(Modifier.height(12.dp))
                Button(onClick={ if(manualCaption.isNotBlank()){vm.saveManualRecipe(url.trim(),manualTitle.trim().ifBlank{null},manualCaption.trim());onDismiss()}}, enabled=manualCaption.isNotBlank(), modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Save,null,Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Speichern")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ── Batch-Import-Sheet ──────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchImportSheet(
    state: BatchImportState,
    onAddUrls: (List<String>) -> Unit,
    onRemoveItem: (String) -> Unit,
    onStart: () -> Unit,
    onDismiss: () -> Unit
) {
    var pasteText by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("Rezepte importieren", fontWeight = FontWeight.Bold, fontSize = NutriFont.Headline)
            Spacer(Modifier.height(4.dp))
            Text("Mehrere Links auf einmal importieren",
                fontSize = NutriFont.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))

            // Instagram multi-import card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(NutriRadius.md),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
                )
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.PlaylistAdd, null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Mehrere Rezepte auf einmal", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge)
                        Text("Links aus Zwischenablage einfügen", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = pasteText, onValueChange = { pasteText = it },
                label = { Text("Links einfügen (ein pro Zeile)") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp), maxLines = 8
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val urls = UrlExtractor.extractAll(pasteText)
                    if (urls.isNotEmpty()) { onAddUrls(urls); pasteText = "" }
                },
                enabled = UrlExtractor.extractAll(pasteText).isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text("Zur Warteschlange hinzufügen")
            }

            if (state.items.isNotEmpty()) {
                Spacer(Modifier.height(16.dp)); HorizontalDivider(); Spacer(Modifier.height(8.dp))

                // Progress bar
                val progress = if (state.items.isNotEmpty()) state.doneCount.toFloat() / state.items.size else 0f
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${state.doneCount}/${state.items.size} importiert",
                            fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.isRunning) {
                            Text(
                                "Analysiere ${state.items.size} Rezepte…",
                                fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(NutriRadius.xs)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))

                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(state.items, key = { it.url }) { item ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val (icon, tint) = when (item.status) {
                                BatchStatus.PENDING -> Icons.Default.Schedule to MaterialTheme.colorScheme.onSurfaceVariant
                                BatchStatus.RUNNING  -> Icons.Default.Sync      to MaterialTheme.colorScheme.primary
                                BatchStatus.DONE     -> Icons.Default.CheckCircle to NutriColors.calories
                                BatchStatus.ERROR    -> Icons.Default.Error     to MaterialTheme.colorScheme.error
                            }
                            Icon(icon, null, Modifier.size(18.dp), tint = tint)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.resultTitle ?: item.url.take(50),
                                    fontSize = NutriFont.Body, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (item.status == BatchStatus.DONE) FontWeight.SemiBold else FontWeight.Normal
                                )
                                if (item.error != null) {
                                    Text(item.error, fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            if (item.status == BatchStatus.PENDING && !state.isRunning) {
                                IconButton(onClick = { onRemoveItem(item.url) }, Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, "Entfernen", Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onStart,
                    enabled = !state.isRunning && state.items.any { it.status != BatchStatus.DONE },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isRunning) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (state.isRunning) "Importiere…" else "Import starten")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
