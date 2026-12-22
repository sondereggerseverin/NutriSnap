package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.utils.toDecimalOrNull
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriColors
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.MatchSource
import ch.nutrisnap.app.ui.theme.NutriRadius

@Composable
internal fun ComponentSectionHeader(
    title: String,
    subtitle: String,
    weightText: String,
    onWeightChange: (String) -> Unit,
    groupKcal: Float
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = NutriFont.Subtitle)
        Text(subtitle, fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (groupKcal > 0f) {
            Text(
                "${safeInt(groupKcal)} kcal aus Zutaten",
                fontSize = NutriFont.Small,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(6.dp))
        val parsed = weightText.toDecimalOrNull()?.takeIf { it > 0f }
        OutlinedTextField(
            value = weightText,
            onValueChange = onWeightChange,
            label = { Text("Kochgewicht (g)") },
            supportingText = {
                Text(
                    if (parsed != null)
                        "Eingetragen: ${parsed.toInt()} g · wird automatisch gespeichert"
                    else
                        "Gesamtgewicht nach dem Kochen (ohne Topf) – wird automatisch gespeichert"
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ── Single ingredient row ─────────────────────────────────────────────────────

@Composable
internal fun IngredientVerifyRow(
    state: IngredientVerifyState,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    autoFocusFiberEdit: Boolean,
    onFiberEditConsumed: () -> Unit,
    onScan: () -> Unit,
    onDelete: () -> Unit,
    onManualFiberSaved: (Float) -> Unit,
    onAmountSaved: (Float) -> Unit,
    componentGroup: String? = null,
    onMoveComponent: (() -> Unit)? = null,
    availableGroups: List<String> = listOf("side", "sauce"),
    readOnly: Boolean = false
) {
    val isOverride = state.override != null
    val isMatched  = state.isVerified
    val showActions = expanded
    val fiberValue = state.effectiveMicros["fiber"]
    val isManualFiber = state.manualFiber != null
    var editingFiber by remember { mutableStateOf(false) }
    var fiberInput by remember { mutableStateOf(fiberValue?.let { "%.1f".format(it) } ?: "") }
    val fiberFocusRequester = remember { FocusRequester() }
    var editingAmount by remember { mutableStateOf(false) }
    // Keyed by recipe line + effective amount so the field always follows the recipe
    // (previously remember {} kept a stale 300g when the line said 350g).
    var amountInput by remember(state.result.line, state.effectiveAmountG) {
        mutableStateOf("%.0f".format(state.effectiveAmountG))
    }
    val amountFocusRequester = remember { FocusRequester() }

    fun parseAmountInput(text: String): Float? {
        val cleaned = text.trim()
            .replace(',', '.')
            .replace(Regex("""(?i)\s*(g|gramm|grams?|ml)\s*$"""), "")
            .trim()
        return cleaned.toFloatOrNull()?.takeIf { it > 0f }
    }

    fun saveAmount() {
        val parsedVal = parseAmountInput(amountInput) ?: run {
            editingAmount = false
            return
        }
        val count = state.result.parsed?.count
        val unit = state.result.parsed?.countUnit
        // Bei Stück-Eingabe: Feld = g pro Stück → Gesamt = count × g/Stück
        if (count != null && unit != null && count > 0f) {
            onAmountSaved(parsedVal * count)
        } else {
            onAmountSaved(parsedVal)
        }
        editingAmount = false
    }

    LaunchedEffect(autoFocusFiberEdit) {
        if (autoFocusFiberEdit) {
            editingFiber = true
            fiberFocusRequester.requestFocus()
            onFiberEditConsumed()
        }
    }

    fun saveFiber() {
        fiberInput.toDecimalOrNull()?.let { onManualFiberSaved(it) }
        editingFiber = false
    }

    val parts = formatVerifyLineParts(state)
    val matchName = state.effectiveFood?.name?.trim().orEmpty()
    // Bei manuellem Override ist der Hauptname bereits der Produktname →
    // Unterzeile nur zeigen, wenn sie sich vom Hauptnamen unterscheidet.
    val showMatchSub = when {
        !isMatched && !isOverride -> true
        isOverride -> matchName.isNotBlank() && !matchName.equals(parts.name, ignoreCase = true)
        matchName.isNotBlank() && !matchName.equals(parts.name, ignoreCase = true) -> true
        else -> false
    }
    val matchLabel = when {
        isOverride -> state.override?.name?.takeIf { it.isNotBlank() }?.let { "✓ $it" } ?: "✓ manuell"
        isMatched  -> "✓ $matchName"
        else       -> "Nicht gefunden"
    }

    Column(Modifier.fillMaxWidth()) {
        // Tabellarische Hauptzeile: Status | Menge | Name | kcal | Aktionen
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Status
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isOverride -> NutriColors.info.copy(alpha = 0.15f)
                            isMatched  -> NutriColors.good.copy(alpha = 0.12f)
                            else       -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        isOverride -> Icons.Default.QrCodeScanner
                        isMatched  -> Icons.Default.Check
                        else       -> Icons.Default.QuestionMark
                    },
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = when {
                        isOverride -> NutriColors.info
                        isMatched  -> NutriColors.good
                        else       -> MaterialTheme.colorScheme.error
                    }
                )
            }

            // Menge (feste Spalte – etwas breiter für „2 Stück“)
            Text(
                parts.amountLabel,
                fontSize = NutriFont.Body,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(72.dp),
                maxLines = 1
            )

            // Name + optional Match-Unterzeile / Unsicher-Badge
            val lowConfidence = state.result.line.contains("Unsichere Erkennung", ignoreCase = true)
            val displayName = parts.name
                .replace(Regex("""(?i),\s*Unsichere Erkennung\s*[–\-]\s*bitte prüfen"""), "")
                .trim()
                .ifBlank { parts.name }
            Column(Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    fontSize = NutriFont.Body,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2
                )
                if (lowConfidence) {
                    Text(
                        "Unsicher – bitte prüfen",
                        fontSize = NutriFont.Caption,
                        fontWeight = FontWeight.Medium,
                        color = NutriColors.warning,
                        maxLines = 1
                    )
                } else if (showMatchSub) {
                    Text(
                        text = matchLabel,
                        fontSize = NutriFont.Caption,
                        color = when {
                            isOverride -> NutriColors.info
                            isMatched  -> NutriColors.good
                            else       -> MaterialTheme.colorScheme.error
                        },
                        maxLines = 1
                    )
                }
            }

            // kcal
            Text(
                if (state.effectiveCalories > 0f) "${safeInt(state.effectiveCalories)}" else "–",
                fontSize = NutriFont.Body,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(36.dp),
                maxLines = 1
            )
            Text(
                "kcal",
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!readOnly) {
                IconButton(onClick = onScan, Modifier.size(28.dp)) {
                    Icon(
                        Icons.Default.QrCodeScanner,
                        "Produkt ändern",
                        Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Icon(
                if (showActions) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }


        // Komponenten-Zuordnung nur noch in «Komponenten trennen» – hier keine →-Buttons.

        // Detail- & Action-Bereich — shown when expanded
        if (showActions) {
            // Kein nested verticalScroll in LazyColumn-Item (Crash-Ursache)
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                // Menge — Stück-Zutaten: Anzahl + g/Stück; sonst Gesamt-Gramm
                val parsedCount = state.result.parsed?.count
                val parsedUnit = state.result.parsed?.countUnit
                val isPiece = parsedCount != null && parsedUnit != null && parsedCount > 0f
                val gPerUnit = if (isPiece) {
                    state.effectiveAmountG / parsedCount!!.coerceAtLeast(0.1f)
                } else null
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 8.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (isPiece) {
                            val cnt = parsedCount!!
                            val cntLabel = if (kotlin.math.abs(cnt - cnt.toLong().toFloat()) < 0.05f)
                                cnt.toLong().toString() else "%.1f".format(cnt)
                            Text(
                                "$cntLabel $parsedUnit · ≈ ${"%.0f".format(state.effectiveAmountG)} g",
                                fontSize = NutriFont.Body, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "≈ ${"%.0f".format(gPerUnit ?: 0f)} g pro $parsedUnit – tippen zum Anpassen",
                                fontSize = NutriFont.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                "Menge: ${"%.0f".format(state.effectiveAmountG)} g",
                                fontSize = NutriFont.Body, fontWeight = FontWeight.SemiBold
                            )
                            if (state.amountOverride != null &&
                                kotlin.math.abs(state.amountOverride - state.originalAmountG) > 0.5f
                            ) {
                                Text(
                                    "Rezept: ${"%.0f".format(state.originalAmountG)} g",
                                    fontSize = NutriFont.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    // − / + (bei Stück: ±1 g pro Stück; sonst ±10 g gesamt)
                    IconButton(
                        onClick = {
                            if (isPiece) {
                                val nextPer = ((gPerUnit ?: 50f) - 1f).coerceAtLeast(1f)
                                onAmountSaved(nextPer * parsedCount!!)
                            } else {
                                onAmountSaved((state.effectiveAmountG - 10f).coerceAtLeast(1f))
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Remove, if (isPiece) "−1 g/Stück" else "−10 g", Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            if (isPiece) {
                                val nextPer = (gPerUnit ?: 50f) + 1f
                                onAmountSaved(nextPer * parsedCount!!)
                            } else {
                                onAmountSaved(state.effectiveAmountG + 10f)
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Add, if (isPiece) "+1 g/Stück" else "+10 g", Modifier.size(18.dp))
                    }
                    IconButton(onClick = {
                        amountInput = if (isPiece) "%.0f".format(gPerUnit ?: 50f)
                        else "%.0f".format(state.effectiveAmountG)
                        editingAmount = true
                    }) {
                        Icon(Icons.Default.Edit, "Menge tippen", Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                }
                // Einheiten-Vorschläge (Scheibe, EL, Scoop, Glas …): ein Tipp setzt die Menge direkt
                if (!readOnly && !isPiece) {
                    val unitPresets = remember(state.result.parsed?.name, state.result.line) {
                        ch.nutrisnap.app.domain.FoodPortionPresets.forIngredient(
                            state.result.parsed?.name ?: state.result.line
                        )
                    }
                    if (unitPresets.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            unitPresets.forEach { preset ->
                                val selected = kotlin.math.abs(state.effectiveAmountG - preset.grams) < 0.5f
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(NutriRadius.lg))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            else MaterialTheme.colorScheme.surface
                                        )
                                        .clickable { onAmountSaved(preset.grams) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        "${preset.label} · ${"%.0f".format(preset.grams)} g",
                                        fontSize = NutriFont.Caption,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                if (editingAmount) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 8.dp)) {
                        OutlinedTextField(
                            value = amountInput,
                            onValueChange = { amountInput = it },
                            label = {
                                Text(
                                    if (isPiece) "g pro ${parsedUnit ?: "Stück"}" else "Menge (g)",
                                    fontSize = NutriFont.Caption
                                )
                            },
                            placeholder = {
                                Text(if (isPiece) "z.B. 37" else "z.B. 350 oder 350g")
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).focusRequester(amountFocusRequester),
                            shape = RoundedCornerShape(NutriRadius.sm),
                            isError = amountInput.isNotBlank() && parseAmountInput(amountInput) == null
                        )
                        IconButton(onClick = { saveAmount() }) {
                            Icon(Icons.Default.Check, "Speichern", tint = MaterialTheme.colorScheme.primary)
                        }
                        // Zurück auf Rezeptmenge
                        TextButton(onClick = {
                            onAmountSaved(state.originalAmountG)
                            amountInput = "%.0f".format(state.originalAmountG)
                            editingAmount = false
                        }) {
                            Text("Rezept", fontSize = NutriFont.Caption)
                        }
                    }
                    LaunchedEffect(editingAmount) {
                        if (editingAmount) amountFocusRequester.requestFocus()
                    }
                }

                // Makro-Details: Gesamt (Rezeptmenge) + pro 100 g
                val amountG = state.effectiveAmountG.coerceAtLeast(0.1f)
                val food = state.effectiveFood
                val kcal100 = food?.calories
                    ?: (state.effectiveCalories / amountG * 100f).takeIf { it.isFinite() }
                val prot100 = food?.protein
                    ?: (state.effectiveProtein / amountG * 100f).takeIf { it.isFinite() }
                val carbs100 = food?.carbs
                    ?: (state.effectiveCarbs / amountG * 100f).takeIf { it.isFinite() }
                val fat100 = food?.fat
                    ?: (state.effectiveFat / amountG * 100f).takeIf { it.isFinite() }
                val fiberAbs = state.effectiveMicros["fiber"]
                val fiber100 = when {
                    isManualFiber && fiberAbs != null -> fiberAbs / amountG * 100f
                    food?.fiber != null -> food.fiber
                    fiberAbs != null -> fiberAbs / amountG * 100f
                    else -> null
                }

                Column(Modifier.padding(bottom = 6.dp)) {
                    Text(
                        "Im Rezept (${"%.0f".format(amountG)} g)",
                        fontSize = NutriFont.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${safeInt(state.effectiveCalories)} kcal · P ${fmtMacro(state.effectiveProtein)} · K ${fmtMacro(state.effectiveCarbs)} · F ${fmtMacro(state.effectiveFat)}" +
                            (fiberAbs?.let { " · Ballast ${"%.1f".format(it)}" } ?: ""),
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "pro 100 g",
                        fontSize = NutriFont.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        listOfNotNull(
                            kcal100?.let { "${safeInt(it)} kcal" },
                            prot100?.let { "P ${fmtMacro(it)}" },
                            carbs100?.let { "K ${fmtMacro(it)}" },
                            fat100?.let { "F ${fmtMacro(it)}" },
                            fiber100?.let { "Ballast ${"%.1f".format(it)}" }
                        ).joinToString(" · ").ifBlank { "—" },
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Ballaststoffe — hervorgehoben, ggf. mit manueller Eingabe
                if (editingFiber) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = fiberInput,
                            onValueChange = { fiberInput = it },
                            label = { Text("Ballaststoffe (g)", fontSize = NutriFont.Caption) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).focusRequester(fiberFocusRequester),
                            shape = RoundedCornerShape(NutriRadius.sm)
                        )
                        IconButton(onClick = { saveFiber() }) {
                            Icon(Icons.Default.Check, "Speichern", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else if (fiberValue != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Ballaststoffe: ${"%.1f".format(fiberValue)} g",
                            fontSize = NutriFont.Small, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        if (isManualFiber) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.Edit, "manuell überschrieben", Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(" manuell", fontSize = NutriFont.Caption, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Text(
                        "Ballaststoffe: – (fehlen)",
                        fontSize = NutriFont.Small, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        "✎ Ballaststoffe manuell eintragen",
                        fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { editingFiber = true }
                            .padding(top = 2.dp)
                    )
                }

                // Optional: Zucker & Salz, falls vorhanden
                val sugar = state.effectiveMicros["sugar"]
                val salt = state.effectiveMicros["salt"]
                if (sugar != null || salt != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        listOfNotNull(
                            sugar?.let { "Zucker ${"%.1f".format(it)} g" },
                            salt?.let { "Salz ${"%.1f".format(it)} g" }
                        ).joinToString("   ·   "),
                        fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!readOnly) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Keep as-is (close actions)
                    OutlinedButton(
                        onClick = onToggleExpand,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Check, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Belassen", fontSize = NutriFont.Small)
                    }
                    // Delete
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Delete, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Löschen", fontSize = NutriFont.Small)
                    }
                }
                } // !readOnly
            }
        }
    }
}

@Composable
internal fun SmallScanButton(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(NutriRadius.sm),
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.height(28.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Default.QrCodeScanner, null, Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSecondary)
            Text("Scannen", fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onSecondary)
        }
    }
}

@Composable
internal fun MacroChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = NutriFont.Caption, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(0.6f))
        Text(value, fontSize = NutriFont.Body, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

