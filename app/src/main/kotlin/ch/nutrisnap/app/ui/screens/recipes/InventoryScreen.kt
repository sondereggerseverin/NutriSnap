package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.utils.toDecimalOrNull
import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.data.model.InventoryItem
import ch.nutrisnap.app.domain.InventoryExpiry
import ch.nutrisnap.app.ui.theme.NutriRadius

private val UNIT_OPTIONS = listOf("Stk", "g", "ml", "Packung", "Dose", "Glas", "Beutel", "kg", "l")
private val LOCATION_OPTIONS = listOf("", "Kühlschrank", "Vorratsschrank", "Gefrierfach", "Keller")

@Composable
fun InventoryScreen(vm: InventoryViewModel = viewModel()) {
    val items by vm.items.collectAsStateWithLifecycle()
    var editTarget by remember { mutableStateOf<InventoryItem?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    var scannedBarcode by remember { mutableStateOf<String?>(null) }
    var scannedName by remember { mutableStateOf("") }

    // Barcode-Erfassung: Produktname kommt aus der Datenbank, Rest wie beim manuellen Anlegen.
    if (showScanner) {
        ch.nutrisnap.app.ui.screens.barcode.BarcodeScannerScreen(
            onBarcodeDetected = { raw ->
                showScanner = false
                val bc = ch.nutrisnap.app.utils.BarcodeUtils.normalize(raw).ifBlank { raw.trim() }
                scannedBarcode = bc
                vm.lookupBarcode(bc) { name ->
                    scannedName = name ?: ""
                    showAdd = true
                }
            },
            onNavigateBack = { showScanner = false }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Kitchen, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Inventar", fontWeight = FontWeight.Bold, fontSize = NutriFont.Headline)
                val now = remember(items) { System.currentTimeMillis() }
                val soonCount = remember(items) {
                    items.count {
                        InventoryExpiry.groupOf(it.expiresAt, now).let { g ->
                            g == InventoryExpiry.Group.SOON || g == InventoryExpiry.Group.EXPIRED
                        }
                    }
                }
                Text(
                    if (items.isEmpty()) "Noch leer"
                    else "${items.size} Einträge" + if (soonCount > 0) " · $soonCount laufen bald ab" else "",
                    fontSize = NutriFont.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { showScanner = true }) {
                Icon(Icons.Default.QrCodeScanner, "Barcode scannen",
                    tint = MaterialTheme.colorScheme.primary)
            }
            FilledTonalButton(onClick = {
                scannedBarcode = null
                scannedName = ""
                showAdd = true
            }) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Hinzufügen")
            }
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.Kitchen,
                        null,
                        Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.outline
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Vorrat noch leer",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Zutaten und Packungen erfassen,\ndie du zu Hause hast.\nMit Ablaufdatum behältst du den Überblick.",
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.outline,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val now = System.currentTimeMillis()
                val grouped = items.groupBy { InventoryExpiry.groupOf(it.expiresAt, now) }
                val anyDated = items.any { it.expiresAt != null }
                val order = listOf(
                    InventoryExpiry.Group.EXPIRED to "Abgelaufen",
                    InventoryExpiry.Group.SOON to "Läuft bald ab (≤ ${InventoryExpiry.SOON_DAYS} Tage)",
                    InventoryExpiry.Group.LATER to "Später",
                    InventoryExpiry.Group.NONE to "Ohne Datum"
                )
                order.forEach { (group, title) ->
                    val rows = grouped[group].orEmpty().let { list ->
                        if (group == InventoryExpiry.Group.NONE) list else list.sortedBy { it.expiresAt }
                    }
                    if (rows.isNotEmpty()) {
                        if (anyDated) {
                            item(key = "header_${group.name}") {
                                Text(
                                    title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = NutriFont.Body,
                                    color = if (group == InventoryExpiry.Group.EXPIRED)
                                        MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                        }
                        items(rows, key = { it.id }) { item ->
                            InventoryRow(
                                item = item,
                                now = now,
                                onEdit = { editTarget = item },
                                onDelete = { vm.delete(item) }
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }

    if (showAdd) {
        InventoryEditDialog(
            title = if (scannedBarcode != null) "Gescanntes Produkt" else "Eintrag hinzufügen",
            initial = null,
            prefillName = scannedName,
            onDismiss = { showAdd = false; scannedBarcode = null },
            onSave = { name, qty, unit, notes, location, expiresAt ->
                vm.upsert(
                    name = name, quantity = qty, unit = unit, notes = notes,
                    location = location, barcode = scannedBarcode, expiresAt = expiresAt
                )
                showAdd = false
                scannedBarcode = null
            }
        )
    }

    editTarget?.let { target ->
        InventoryEditDialog(
            title = "Eintrag bearbeiten",
            initial = target,
            onDismiss = { editTarget = null },
            onSave = { name, qty, unit, notes, location, expiresAt ->
                vm.upsert(
                    id = target.id,
                    name = name,
                    quantity = qty,
                    unit = unit,
                    notes = notes,
                    location = location,
                    barcode = target.barcode,
                    foodItemId = target.foodItemId,
                    expiresAt = expiresAt
                )
                editTarget = null
            }
        )
    }
}

@Composable
private fun InventoryRow(
    item: InventoryItem,
    now: Long,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.md)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Title)
                val qtyText = if (item.quantity % 1f == 0f) {
                    item.quantity.toInt().toString()
                } else {
                    String.format("%.1f", item.quantity)
                }
                Text(
                    "$qtyText ${item.unit}" +
                        if (item.location.isNotBlank()) " · ${item.location}" else "",
                    fontSize = NutriFont.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                InventoryExpiry.daysLeft(item.expiresAt, now)?.let { days ->
                    Text(
                        InventoryExpiry.label(days) + " · " + InventoryExpiry.format(item.expiresAt!!),
                        fontSize = NutriFont.Small,
                        fontWeight = if (days <= InventoryExpiry.SOON_DAYS) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            days < 0 -> MaterialTheme.colorScheme.error
                            days <= InventoryExpiry.SOON_DAYS -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                if (item.notes.isNotBlank()) {
                    Text(
                        item.notes,
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 2
                    )
                }
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, "Bearbeiten")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, "Löschen", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun InventoryEditDialog(
    title: String,
    initial: InventoryItem?,
    /** Vorbelegter Name, z.B. aus dem Barcode-Lookup. */
    prefillName: String = "",
    onDismiss: () -> Unit,
    onSave: (name: String, qty: Float, unit: String, notes: String, location: String, expiresAt: Long?) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: prefillName) }
    var qtyText by remember {
        mutableStateOf(
            initial?.quantity?.let {
                if (it % 1f == 0f) it.toInt().toString() else String.format("%.1f", it)
            } ?: "1"
        )
    }
    var unit by remember { mutableStateOf(initial?.unit ?: "Stk") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var location by remember { mutableStateOf(initial?.location ?: "") }
    var expiryText by remember {
        mutableStateOf(initial?.expiresAt?.let { InventoryExpiry.format(it) } ?: "")
    }
    val expiryParsed = InventoryExpiry.parseDate(expiryText)
    val expiryInvalid = expiryText.isNotBlank() && expiryParsed == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { qtyText = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                        label = { Text("Menge") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    // Einheit als einfaches Dropdown-ähnliches Menü
                    var unitExpanded by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = unit,
                            onValueChange = { unit = it },
                            label = { Text("Einheit") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            readOnly = false
                        )
                        // Chips darunter
                    }
                }
                // Einheiten-Chips
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    UNIT_OPTIONS.take(5).forEach { u ->
                        FilterChip(
                            selected = unit == u,
                            onClick = { unit = u },
                            label = { Text(u, fontSize = NutriFont.Small) }
                        )
                    }
                }
                // Ort
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LOCATION_OPTIONS.filter { it.isNotBlank() }.forEach { loc ->
                        FilterChip(
                            selected = location == loc,
                            onClick = { location = if (location == loc) "" else loc },
                            label = { Text(loc, fontSize = NutriFont.Caption) }
                        )
                    }
                }
                // Ablaufdatum: Textfeld (TT.MM.JJJJ) + Schnellwahl
                OutlinedTextField(
                    value = expiryText,
                    onValueChange = { expiryText = it.filter { c -> c.isDigit() || c == '.' }.take(10) },
                    label = { Text("Ablaufdatum (TT.MM.JJJJ, optional)") },
                    singleLine = true,
                    isError = expiryInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("3 T." to 3, "1 Wo." to 7, "2 Wo." to 14, "1 Mt." to 30).forEach { (label, days) ->
                        AssistChip(
                            onClick = {
                                expiryText = InventoryExpiry.format(
                                    InventoryExpiry.inDays(days, System.currentTimeMillis())
                                )
                            },
                            label = { Text(label, fontSize = NutriFont.Caption) }
                        )
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notizen (optional)") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val qty = qtyText.toDecimalOrNull() ?: 1f
                    if (name.isNotBlank()) {
                        onSave(name.trim(), qty, unit.ifBlank { "Stk" }, notes, location, expiryParsed)
                    }
                },
                enabled = name.isNotBlank() && !expiryInvalid
            ) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}
