package ch.nutrisnap.app.ui.screens.home

import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriColors
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.nutrisnap.app.data.model.HealthConnectCache
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.domain.ACTIVITY_PRESETS
import ch.nutrisnap.app.domain.ActivityPreset
import ch.nutrisnap.app.domain.estimateKcal
import ch.nutrisnap.app.ui.components.MacroRing
import ch.nutrisnap.app.ui.components.NutriCard
import ch.nutrisnap.app.ui.theme.*


// Aus HomeCards herausgelöst: die Datei war mit rund 1700 Zeilen eine der
// grössten im Projekt. Hier liegen die Karten des aufgeklappten Detailbereichs.

/**
 * Einklappbarer Kopf für "Details" (Tages-Score + Nährstoffe im Blick).
 * Zeigt zugeklappt eine Kurzfassung, damit die Startseite ruhiger bleibt.
 */
@Composable
internal fun HomeDetailsHeader(
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.sm),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.md),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Tages-Details", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                Text(
                    summary,
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Details einklappen" else "Details ausklappen",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun CalorieBreakdownCard(state: HomeUiState) {
    val b = state.calorieBreakdown
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.sm),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.md)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "So rechnet sich dein Ziel",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = NutriFont.Subtitle
                    )
                    Text(
                        if (b != null)
                            "${b.targetKcal} kcal · ${if (b.isTrendBased) "aus deinem Verlauf" else "Formel + Aktivität"} · ${b.confidencePercent}%"
                        else if (state.isFixedTarget)
                            "Fixes Ziel ${state.calorieGoal.toInt()} kcal (aus den Einstellungen)"
                        else
                            "Statisches Ziel ${state.calorieGoal.toInt()} kcal + Sport",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!expanded) return@Column

            Spacer(Modifier.height(NutriSpacing.md))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(NutriSpacing.md))

            if (b == null) {
                BreakdownLine("Tagesziel (Profil)", "${state.calorieGoal.toInt()} kcal")
                if (!state.isFixedTarget) {
                    BreakdownLine(
                        if (state.manualActivityEnabled) "Heute aktiv (HC + manuell)" else "Heute aktiv (Health Connect)",
                        "+${state.burnedKcal.toInt()} kcal"
                    )
                }
                BreakdownLine("Budget heute", "${state.adjustedGoal.toInt()} kcal", emphasize = true)
                BreakdownLine("Gegessen", "−${state.totalCalories.toInt()} kcal")
                BreakdownLine("Noch übrig", "${state.remaining.toInt()} kcal", emphasize = true)
                Spacer(Modifier.height(NutriSpacing.sm))
                Text(
                    if (state.isFixedTarget)
                        "Das Ziel bleibt jeden Tag gleich, Sport zählt nicht dazu. Umstellen: Mehr → Profil & Ziele."
                    else "Tipp: Gewicht + Mahlzeiten über ≥5 Tage tracken → adaptives Ziel aus deinem echten Verbrauch.",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 15.sp
                )
                return@Column
            }

            Text("1. Erhaltungsbedarf (TDEE)", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Body)
            Spacer(Modifier.height(6.dp))
            b.formulaBmrKcal?.let {
                BreakdownLine("Grundumsatz BMR (Ruhe)", "$it kcal")
            }
            b.formulaTdeeKcal?.let {
                BreakdownLine("Formel-TDEE (BMR × Aktivität)", "$it kcal")
            }
            if (b.trendTdeeKcal != null) {
                BreakdownLine(
                    "Trend-TDEE (Gewicht + Essen)",
                    "${b.trendTdeeKcal} kcal" + if (b.isTrendBased) " ✓" else ""
                )
            } else {
                Text(
                    "Trend noch nicht nutzbar – mind. 5 Tage mit Gewicht (HC oder manuell) und getrackten Mahlzeiten.",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 15.sp
                )
            }
            BreakdownLine(
                "Verwendet",
                "${b.maintenanceKcal} kcal (${when { b.formulaBmrKcal != null && !b.isTrendBased && b.maintenanceKcal == b.formulaBmrKcal -> "BMR"; b.isTrendBased -> "Trend"; else -> "Formel" }})",
                emphasize = true
            )

            if (b.weightChangeKg != null || b.avgIntakeKcal != null) {
                Spacer(Modifier.height(NutriSpacing.md))
                Text("Verlauf (${b.trendSpanDays} Tage, ${b.trendOverlapDays} Überlappungen)", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Body)
                Spacer(Modifier.height(6.dp))
                b.weightChangeKg?.let { w ->
                    val label = when {
                        w < -0.05f -> "Abgenommen"
                        w > 0.05f -> "Zugenommen"
                        else -> "Gewicht stabil"
                    }
                    val sign = if (w > 0) "+" else ""
                    BreakdownLine(label, "$sign${"%.2f".format(w)} kg")
                }
                b.avgIntakeKcal?.let {
                    BreakdownLine("Ø gegessen / Tag", "$it kcal")
                }
            }

            Spacer(Modifier.height(NutriSpacing.md))
            Text("2. Tagesziel", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Body)
            Spacer(Modifier.height(6.dp))
            val paceNote = b.weeklyTargetLossKg?.let { "Ziel ${"%.2f".format(it)} kg/Woche" } ?: "Standard"
            when {
                b.deficitKcal > 0 -> BreakdownLine("Defizit", "−${b.deficitKcal} kcal ($paceNote)")
                b.deficitKcal < 0 -> BreakdownLine("Aufschlag", "+${-b.deficitKcal} kcal ($paceNote)")
                else -> BreakdownLine("Defizit / Aufschlag", "±0 kcal (Gewicht halten)")
            }
            val act = b.activityBonusKcal
            val pct = if (state.aggressiveSportDay) "100%" else "75%"
            val actLabel = when {
                act > 0 -> "+$act kcal (über Ø, $pct)"
                act < 0 -> "$act kcal (unter Ø, $pct)"
                else -> "±0 kcal (wie Ø)"
            }
            BreakdownLine("Aktivitäts-Anpassung", actLabel)
            b.todayActiveKcal?.let { BreakdownLine("Heute aktiv (HC + manuell)", "$it kcal") }
            b.manualActivityKcal?.let {
                BreakdownLine("davon manuell", "$it kcal")
            }
            if (b.rawTargetKcal < b.targetKcal) {
                BreakdownLine("Berechnet", "${b.rawTargetKcal} kcal")
                BreakdownLine("Mindestziel", "${b.targetKcal} kcal")
            }
            BreakdownLine("Ziel heute", "${b.targetKcal} kcal", emphasize = true)

            Spacer(Modifier.height(NutriSpacing.md))
            Text("3. Stand heute", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Body)
            Spacer(Modifier.height(6.dp))
            BreakdownLine("Gegessen", "−${state.totalCalories.toInt()} kcal")
            BreakdownLine("Noch übrig", "${state.remaining.toInt()} kcal", emphasize = true)

            Spacer(Modifier.height(NutriSpacing.sm))
            Text(
                "Erhaltung aus Verlauf (Zufuhr vs. Gewicht) oder Formel-TDEE. " +
                    "Sport: Abweichung vom Ø-Aktiv × ${if (state.aggressiveSportDay) "100" else "75"}%. " +
                    "Bei hartem Tag (viel mehr als Ø) wird das Defizit stark reduziert (Recovery). " +
                    "Konfidenz ${b.confidencePercent}%.",
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
internal fun BreakdownLine(label: String, value: String, emphasize: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            value,
            fontSize = NutriFont.Small,
            fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium,
            color = if (emphasize) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun WhatToCookHomeCard(onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        )
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🍳", fontSize = NutriFont.HeadlineLarge, modifier = Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Was koche ich?",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Smart-Vorschläge aus deinen Rezepten",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** Einstieg zur Analyse (Trends, Insights, Coach-Link) direkt vom Startbildschirm. */
@Composable
internal fun AnalysisHomeCard(onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        )
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.BarChart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(24.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "Auswertung",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Trends, Insights und Wochenübersicht",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary
            )
        }
    }
}

@Composable
internal fun PriorityNutrientsSection(
    allItems: List<ch.nutrisnap.app.domain.PriorityNutrientStatus>,
    onClick: (ch.nutrisnap.app.domain.PriorityNutrientStatus) -> Unit = {}
) {
    // Nur Nährstoffe mit echten Messwerten anzeigen; "keine Daten" ist nicht "0 %".
    val items = allItems.filter { it.hasData }
    val missing = allItems.size - items.size
    // Keine Kachel mit Messwerten (z. B. nur manuelle Einträge) -> Bereich ausblenden.
    if (items.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
    ) {
        Text(
            "Nährstoffe im Blick",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(bottom = if (missing > 0) 2.dp else NutriSpacing.sm)
        )
        if (missing > 0) {
            Text(
                "$missing weitere ohne Messwerte (z. B. manuelle Einträge)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = NutriSpacing.sm)
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items.take(3).forEach { status ->
                PriorityNutrientCard(
                    status = status,
                    modifier = Modifier.weight(1f),
                    onClick = { onClick(status) }
                )
            }
        }
        if (items.size > 3) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items.drop(3).take(3).forEach { status ->
                    PriorityNutrientCard(
                        status = status,
                        modifier = Modifier.weight(1f),
                        onClick = { onClick(status) }
                    )
                }
                // Platzhalter, damit die zweite Reihe nicht auseinanderzieht
                repeat(3 - items.drop(3).take(3).size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun PriorityNutrientCard(
    status: ch.nutrisnap.app.domain.PriorityNutrientStatus,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {}
) {
    val levelColor = when (status.level) {
        ch.nutrisnap.app.domain.PriorityNutrientLevel.OK -> NutriColors.good
        ch.nutrisnap.app.domain.PriorityNutrientLevel.LOW -> NutriColors.warning
        ch.nutrisnap.app.domain.PriorityNutrientLevel.CRITICAL -> NutriColors.bad
        ch.nutrisnap.app.domain.PriorityNutrientLevel.UNKNOWN ->
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    val progress = (status.pctOfGoal ?: 0).coerceIn(0, 100) / 100f
    val noData = !status.hasData

    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(NutriRadius.md),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Text(
                status.label.substringBefore(" ("),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Spacer(Modifier.height(4.dp))
            val amountText = when {
                status.amountDisplay >= 100f -> status.amountDisplay.toInt().toString()
                status.amountDisplay >= 10f -> "%.0f".format(status.amountDisplay)
                status.amountDisplay >= 1f -> "%.1f".format(status.amountDisplay)
                status.amountDisplay > 0f -> "%.2f".format(status.amountDisplay)
                else -> "0"
            }
            Text(
                if (noData) "–" else "$amountText ${status.unit}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (noData) MaterialTheme.colorScheme.onSurfaceVariant else levelColor,
                maxLines = 1
            )
            if (noData) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Keine Daten",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            status.pctOfGoal?.let { pct ->
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(NutriRadius.xs)),
                    color = levelColor,
                    trackColor = levelColor.copy(alpha = 0.15f),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "$pct %",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun DailyHealthScoreCard(
    breakdown: ch.nutrisnap.app.domain.HealthScoreBreakdown,
    modifier: Modifier = Modifier
) {
    var showInfo by remember { mutableStateOf(false) }
    val scoreColor = when {
        breakdown.score >= 80 -> NutriColors.good
        breakdown.score >= 55 -> NutriColors.warning
        else -> NutriColors.bad
    }

    NutriCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
            .clickable { showInfo = true }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Tages-Score",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Kalorien · Makros · Nährstoffe · Ballaststoffe",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(scoreColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${breakdown.score}",
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.Headline,
                    color = scoreColor
                )
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("So entsteht der Score") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("0–100 Punkte aus deinem heutigen Log:")
                    Text("• Kalorienziel: ${breakdown.caloriePart} (40 %)")
                    Text("• Makros (P/C/F): ${breakdown.macroPart} (30 %)")
                    breakdown.microPart?.let {
                        Text("• Priority-Nährstoffe: $it (20 %)")
                    }
                    Text("• Ballaststoffe: ${breakdown.fiberPart} (10 %)")
                    Text(
                        "Nähe zum Ziel zählt – starkes Über- oder Unterschreiten senkt den Wert.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = NutriFont.Body
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) { Text("OK") }
            }
        )
    }
}


/** Schnell-Wassertracker: Fortschritt +/+500/−250 ml (Fud-ähnliche Alltagsfunktion). */
@Composable
internal fun WaterTrackerCard(
    waterMl: Int,
    goalMl: Int,
    onAdd250: () -> Unit,
    onAdd: (Int) -> Unit = { delta -> if (delta == 250) onAdd250() },
    modifier: Modifier = Modifier
) {
    val progress = (waterMl.toFloat() / goalMl.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val remaining = (goalMl - waterMl).coerceAtLeast(0)
    Card(
        // Gleicher Rand wie die Karten daneben, vorher klebte sie am Bildschirmrand.
        modifier = modifier.fillMaxWidth().padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(NutriSpacing.md)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Wasser",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = NutriFont.BodyLarge
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${waterMl} / ${goalMl} ml" +
                            if (remaining > 0) " · noch ${remaining} ml" else " · Ziel erreicht",
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(NutriRadius.xs)),
                color = NutriColors.water,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onAdd(-250) },
                    enabled = waterMl > 0,
                    modifier = Modifier.weight(1f)
                ) { Text("−250") }
                FilledTonalButton(
                    onClick = { onAdd(250) },
                    modifier = Modifier.weight(1f)
                ) { Text("+250", fontWeight = FontWeight.SemiBold) }
                FilledTonalButton(
                    onClick = { onAdd(500) },
                    modifier = Modifier.weight(1f)
                ) { Text("+500", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
