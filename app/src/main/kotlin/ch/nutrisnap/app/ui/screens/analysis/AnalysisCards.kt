package ch.nutrisnap.app.ui.screens.analysis

import ch.nutrisnap.app.ui.components.NutriCard
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriColors
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.ui.components.BarChart
import ch.nutrisnap.app.ui.components.LineChart
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import ch.nutrisnap.app.ui.theme.rememberMacroColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Pattern-Parsing ist teuer – Formatter einmal pro Datei, nicht pro Rekomposition.
private val CHART_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.")
private val ETA_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("d.M.yyyy")

// ── Zeitraum-Umschalter ─────────────────────────────────────────────────────

@Composable
internal fun PeriodSelector(selected: AnalysisPeriod, onSelect: (AnalysisPeriod) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NutriRadius.lg))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AnalysisPeriod.entries.forEach { period ->
            val isSelected = period == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(period) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    period.label(),
                    fontSize = NutriFont.Body,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal fun AnalysisPeriod.label(): String = when (this) {
    AnalysisPeriod.TAG   -> "Tag"
    AnalysisPeriod.WOCHE -> "Woche"
    AnalysisPeriod.MONAT -> "Monat"
}

// ── Zeitraum-Navigation (< Label(Kalender) >) ───────────────────────────────

@Composable
internal fun RangeNavigator(
    state: AnalysisUiState,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCalendar: () -> Unit,
    onToday: () -> Unit
) {
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onPrev) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Vorheriger Zeitraum", modifier = Modifier.size(20.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .clickable(onClick = onCalendar)
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.DateRange,
                    contentDescription = "Datum waehlen",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(state.rangeLabel, fontSize = NutriFont.BodyLarge, fontWeight = FontWeight.Medium)
            }
            IconButton(onClick = onNext, enabled = !state.isCurrentPeriod) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Naechster Zeitraum",
                    modifier = Modifier.size(20.dp),
                    tint = if (state.isCurrentPeriod)
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!state.isCurrentPeriod) {
            TextButton(onClick = onToday, modifier = Modifier.fillMaxWidth()) {
                Text("Zu heute springen", fontSize = NutriFont.Small)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalysisDatePickerDialog(
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit
) {
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val date = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                return !date.isAfter(LocalDate.now())
            }
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val millis = pickerState.selectedDateMillis
                if (millis != null) {
                    onConfirm(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                } else {
                    onDismiss()
                }
            }) { Text("\u00DCbernehmen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    ) {
        DatePicker(state = pickerState)
    }
}

@Composable
internal fun HistoryPermissionBanner(onGrant: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Row(
            Modifier.padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.History,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(Modifier.width(NutriSpacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    "Mehr Verlauf anzeigen",
                    fontSize = NutriFont.Body,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Ohne zus\u00E4tzliche Berechtigung zeigt Health Connect nur die letzten 30 Tage. Erlaube den Zugriff, um Aktivit\u00E4tskalorien und Gewicht auch f\u00FCr \u00E4ltere Zeitr\u00E4ume zu sehen.",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(NutriSpacing.sm))
                TextButton(onClick = onGrant, contentPadding = PaddingValues(0.dp)) {
                    Text("Zugriff erlauben", fontSize = NutriFont.Body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

// ── Tagesansicht: einzelne Stat-Karten statt Balkendiagramm ────────────────

@Composable
internal fun DayCaloriesCard(state: AnalysisUiState) {
    val day = state.days.firstOrNull()
    val macros = rememberMacroColors()
    AnalysisCard(title = "Kalorien gegessen") {
        val eaten = day?.calories?.toInt() ?: 0
        val goal  = state.targetKcal
        Text("$eaten kcal", fontSize = NutriFont.HeadlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(NutriSpacing.xs))
        Text("Ziel: $goal kcal", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(NutriSpacing.sm))
        val pct = (eaten.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { pct },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(NutriRadius.xs)),
            color = macros.calories,
            trackColor = macros.calories.copy(alpha = 0.12f),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

@Composable
internal fun DayActivityCard(state: AnalysisUiState) {
    val day = state.days.firstOrNull()
    val macros = rememberMacroColors()
    AnalysisCard(title = "Aktivit\u00E4tskalorien") {
        val burned = day?.activityCalories?.toInt() ?: 0
        Text("$burned kcal", fontSize = NutriFont.HeadlineLarge, fontWeight = FontWeight.Bold, color = macros.fiber)
        Spacer(Modifier.height(NutriSpacing.xs))
        Text("Aus Health Connect", fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DayWeightCard(state: AnalysisUiState) {
    val day = state.days.firstOrNull()
    AnalysisCard(title = "Gewicht") {
        val w = day?.weightKg
        if (w != null) {
            Text("%.1f kg".format(w), fontSize = NutriFont.HeadlineLarge, fontWeight = FontWeight.Bold)
        } else {
            Text(
                "Keine Gewichtsdaten f\u00FCr diesen Tag.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ── Woche/Monat: Balkendiagramme ────────────────────────────────────────────

@Composable
internal fun CaloriesCard(state: AnalysisUiState) {
    AnalysisCard(title = "Kalorien pro Tag") {
        if (state.period == AnalysisPeriod.MONAT) {
            BarChart(
                values = state.weekBuckets.map { it.calories },
                labels = state.weekBuckets.map { it.label },
                targetValue = state.targetKcal.toFloat()
            )
        } else {
            val todayIndex = state.days.indexOfFirst { it.date == LocalDate.now() }
            BarChart(
                values = state.days.map { it.calories },
                labels = state.days.map { it.label },
                highlightIndex = if (todayIndex >= 0) todayIndex else null,
                targetValue = state.targetKcal.toFloat()
            )
        }
        Spacer(Modifier.height(NutriSpacing.md))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "\u00D8 ${state.avgCalories} kcal/Tag",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "— Ø Ziel: ${state.targetKcal} kcal",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // Ein erst angefangener Tag läge immer weit unter dem Ziel, das sagt nichts aus.
        if (state.completeDays > 0 && state.targetKcal > 0) {
            val diff = state.avgCalories - state.targetKcal
            val basis = if (state.completeDays == 1) "1 vollständiger Tag" else "${state.completeDays} vollständige Tage"
            Text(
                "Differenz: ${if (diff > 0) "+" else ""}$diff kcal/Tag · $basis",
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun ActivityCaloriesCard(state: AnalysisUiState) {
    val macros = rememberMacroColors()
    AnalysisCard(title = "Aktivit\u00E4tskalorien pro Tag") {
        if (state.days.none { it.activityCalories > 0f }) {
            Text(
                "Keine Aktivit\u00E4tsdaten in diesem Zeitraum. Sie kommen aus Health Connect.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@AnalysisCard
        }
        if (state.period == AnalysisPeriod.MONAT) {
            BarChart(
                values = state.weekBuckets.map { it.activityCalories },
                labels = state.weekBuckets.map { it.label },
                barColor = macros.fiber.copy(alpha = 0.4f),
                highlightColor = macros.fiber
            )
        } else {
            val todayIndex = state.days.indexOfFirst { it.date == LocalDate.now() }
            BarChart(
                values = state.days.map { it.activityCalories },
                labels = state.days.map { it.label },
                barColor = macros.fiber.copy(alpha = 0.4f),
                highlightColor = macros.fiber,
                highlightIndex = if (todayIndex >= 0) todayIndex else null
            )
        }
        Spacer(Modifier.height(NutriSpacing.md))
        Text(
            "\u00D8 ${state.avgActivityCalories} kcal/Tag \u00B7 Health Connect",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun MacroCard(state: AnalysisUiState) {
    val macros = rememberMacroColors()
    AnalysisCard(title = "Durchschnittliche Makros") {
        MacroAverageRow("Protein",       state.avgProtein, state.goals.proteinGoalG, macros.protein)
        Spacer(Modifier.height(NutriSpacing.md))
        MacroAverageRow("Kohlenhydrate", state.avgCarbs, state.goals.carbsGoalG, macros.carbs)
        Spacer(Modifier.height(NutriSpacing.md))
        MacroAverageRow("Fett",          state.avgFat, state.goals.fatGoalG, macros.fat)
    }
}

@Composable
internal fun WeightCard(state: AnalysisUiState) {
    val macros = rememberMacroColors()
    AnalysisCard(title = "Gewichtsverlauf") {
        val weightPoints = state.days.filter { it.weightKg != null }
        val weightValues = weightPoints.mapNotNull { it.weightKg }
        if (weightValues.isEmpty()) {
            Text(
                "Noch keine Gewichtsdaten f\u00FCr diesen Zeitraum \u2013 trag dein Gewicht auf der Startseite ein oder verbinde Health Connect.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val dateFormatter = CHART_DATE_FMT
            // Bis zu 4 gleichmäßig verteilte Datumslabels (erste, Mitte(n), letzte)
            val labelCount = minOf(4, weightPoints.size)
            val xLabels = if (labelCount <= 1) {
                listOf(weightPoints.last().date.format(dateFormatter))
            } else {
                (0 until labelCount).map { i ->
                    val idx = i * (weightPoints.size - 1) / (labelCount - 1)
                    weightPoints[idx].date.format(dateFormatter)
                }
            }
            // 7-Punkte-gleitender Mittelwert (Trendlinie)
            val smoothed = movingAverage(weightValues, window = minOf(7, weightValues.size))
            val targetKg = state.goals.targetWeightKg
            Text(
                "Zeitraum: ${weightPoints.first().date.format(dateFormatter)} \u2013 ${weightPoints.last().date.format(dateFormatter)} \u00B7 ${weightValues.size} Messungen",
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(NutriSpacing.xs))
            LineChart(
                values = weightValues,
                xLabels = xLabels,
                valueFormatter = { "%.1f kg".format(it) },
                secondaryValues = if (smoothed.size == weightValues.size) smoothed else null,
                targetValue = targetKg
            )
            Spacer(Modifier.height(NutriSpacing.md))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${state.weightStart} kg",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val diff = (state.weightEnd ?: 0f) - (state.weightStart ?: 0f)
                val sign = if (diff > 0) "+" else ""
                Text(
                    "$sign%.1f kg".format(diff),
                    fontSize = NutriFont.Small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (diff > 0) MaterialTheme.colorScheme.error else macros.calories
                )
                Text(
                    "${state.weightEnd} kg",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Tempo + Projektion zum Zielgewicht
            val projectionText = weightProjectionHint(weightPoints, targetKg)
            if (projectionText != null) {
                Spacer(Modifier.height(NutriSpacing.sm))
                Text(
                    projectionText,
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (targetKg != null) {
                Text(
                    "Gestrichelte Linie = Zielgewicht (%.1f kg) · Trend = gleitender Mittelwert".format(targetKg),
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (smoothed.size >= 2) {
                Text(
                    "Gestrichelte Kurve = geglätteter Trend",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Einfacher gleitender Mittelwert (Fenster endet am jeweiligen Index). */
private fun movingAverage(values: List<Float>, window: Int): List<Float> {
    if (values.isEmpty() || window <= 1) return values
    return values.indices.map { i ->
        val from = (i - window + 1).coerceAtLeast(0)
        val slice = values.subList(from, i + 1)
        slice.average().toFloat()
    }
}

/**
 * Schätzt Wochenrate aus erstem/letztem Messpunkt und rechnet Wochen bis Zielgewicht.
 */
private fun weightProjectionHint(
    points: List<ch.nutrisnap.app.ui.screens.analysis.DayPoint>,
    targetKg: Float?
): String? {
    if (points.size < 2) return null
    val first = points.first()
    val last = points.last()
    val w0 = first.weightKg ?: return null
    val w1 = last.weightKg ?: return null
    val days = java.time.temporal.ChronoUnit.DAYS.between(first.date, last.date).toFloat()
        .coerceAtLeast(1f)
    val weeklyRate = (w1 - w0) / days * 7f
    val rateText = when {
        kotlin.math.abs(weeklyRate) < 0.05f -> "Tempo: stabil (±0 kg/Woche)"
        weeklyRate < 0 -> "Tempo: %.2f kg/Woche Abnahme".format(-weeklyRate)
        else -> "Tempo: %.2f kg/Woche Zunahme".format(weeklyRate)
    }
    if (targetKg == null) return rateText
    val remaining = w1 - targetKg
    if (kotlin.math.abs(remaining) < 0.15f) return "$rateText · Ziel bereits erreicht"
    if (kotlin.math.abs(weeklyRate) < 0.05f) return "$rateText · zu wenig Trend für eine Prognose"
    // Nur prognostizieren, wenn die Richtung zum Ziel passt
    val movingTowardTarget = (remaining > 0 && weeklyRate < 0) || (remaining < 0 && weeklyRate > 0)
    if (!movingTowardTarget) return "$rateText · Trend geht vom Ziel weg"
    val weeks = kotlin.math.abs(remaining / weeklyRate)
    val daysLeft = (weeks * 7).toInt().coerceAtLeast(1)
    val eta = java.time.LocalDate.now().plusDays(daysLeft.toLong())
    val etaFmt = eta.format(ETA_DATE_FMT)
    return "$rateText · Ziel ca. in $daysLeft Tagen ($etaFmt)"
}

@Composable
internal fun StreakCard(streak: Int) {
    val macros = rememberMacroColors()
    AnalysisCard(title = "Konsistenz") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(macros.fat.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Text("\uD83D\uDD25", fontSize = NutriFont.Display)
            }
            Spacer(Modifier.width(NutriSpacing.lg))
            Column {
                Text("$streak Tage Streak", fontWeight = FontWeight.Bold, fontSize = NutriFont.Title)
                Text(
                    "Aktuelle Serie an Tagen mit Eintr\u00E4gen",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun AnalysisCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    NutriCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(NutriSpacing.lg)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
            Spacer(Modifier.height(NutriSpacing.md))
            content()
        }
    }
}

@Composable
internal fun MacroAverageRow(label: String, value: Float, goal: Float, color: Color) {
    val pct = (value / goal.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val overGoal = value > goal && goal > 0f
    val barColor = if (overGoal) MaterialTheme.colorScheme.error else color
    Column {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = NutriFont.Body, fontWeight = FontWeight.Medium)
            Text(
                "${value.toInt()}g / ${goal.toInt()}g",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(NutriSpacing.xs))
        LinearProgressIndicator(
            progress = { pct },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(NutriRadius.xs)),
            color = barColor,
            trackColor = barColor.copy(alpha = 0.12f),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

// ── Wochen- & Tagesübersicht ─────────────────────────────────────────────────

private enum class OverviewMode { WOCHE, TAG }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekOverviewSheet(
    weekRows: List<WeekOverviewRow>,
    weekLoading: Boolean,
    dayRows: List<DayOverviewRow>,
    dayLoading: Boolean,
    onDismiss: () -> Unit
) {
    var mode by remember { mutableStateOf(OverviewMode.WOCHE) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = NutriSpacing.lg)
                .navigationBarsPadding()
        ) {
            Text(
                if (mode == OverviewMode.WOCHE) "Wochenübersicht" else "Tagesübersicht",
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.TitleLarge
            )
            Text(
                if (mode == OverviewMode.WOCHE)
                    "Ø-Werte pro Kalenderwoche (Mo–So, ohne den heutigen Tag). Zone relativ zum Abnehm-Tagesziel. Δ kg = Ø-Gewicht ggü. Vorwoche, Δ Ziel = Ø kcal − Ø Tagesziel."
                else
                    "Zone relativ zum Tagesziel (Erhaltung − Defizit, aktivitätsbereinigt). Δ Ziel = kcal − Tagesziel. Trend = geglättetes Gewicht (EWMA).",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = mode == OverviewMode.WOCHE,
                    onClick = { mode = OverviewMode.WOCHE },
                    label = { Text("Woche") }
                )
                FilterChip(
                    selected = mode == OverviewMode.TAG,
                    onClick = { mode = OverviewMode.TAG },
                    label = { Text("Tag") }
                )
            }

            when (mode) {
                OverviewMode.WOCHE -> {
                    when {
                        weekLoading && weekRows.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        weekRows.isEmpty() -> {
                            Text(
                                "Noch keine Wochendaten.",
                                fontSize = NutriFont.Body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                        else -> {
                            WeekOverviewHeaderRow()
                            HorizontalDivider()
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(bottom = 32.dp)
                            ) {
                                items(weekRows.size) { idx ->
                                    WeekOverviewDataRow(weekRows[idx])
                                    if (idx < weekRows.lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                OverviewMode.TAG -> {
                    when {
                        dayLoading && dayRows.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        dayRows.isEmpty() -> {
                            Text(
                                "Noch keine Tagesdaten.",
                                fontSize = NutriFont.Body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                        else -> {
                            DayOverviewHeaderRow()
                            HorizontalDivider()
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(bottom = 32.dp)
                            ) {
                                items(dayRows.size) { idx ->
                                    DayOverviewDataRow(dayRows[idx])
                                    if (idx < dayRows.lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WeekOverviewHeaderRow() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("KW", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(36.dp))
        Text("Ø kg", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(52.dp))
        Text("Δ kg", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Ø kcal", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(56.dp))
        Text("Δ Ziel", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Aktiv.", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Zone", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun WeekOverviewDataRow(row: WeekOverviewRow) {
    val calHighlight = row.zone == "Plus" || row.zone == "Zu tief"
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (calHighlight) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else Color.Transparent
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("${row.weekNumber}", fontSize = NutriFont.Small, fontWeight = FontWeight.Medium, modifier = Modifier.width(36.dp))
        Text(row.avgWeightKg?.let { "%.1f".format(it) } ?: "—", fontSize = NutriFont.Small, modifier = Modifier.width(52.dp))
        Text(
            row.weightChangeKg?.let { (if (it > 0f) "+" else "") + "%.1f".format(it) } ?: "—",
            fontSize = NutriFont.Caption,
            color = trendColor(row.weightChangeKg?.div(7f)),
            modifier = Modifier.width(48.dp)
        )
        Text(
            if (row.avgCalories > 0) row.avgCalories.toString() else "—",
            fontSize = NutriFont.Small,
            fontWeight = if (calHighlight) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.width(56.dp)
        )
        Text(
            row.balanceKcal?.let { if (it > 0) "+$it" else "$it" } ?: "—",
            fontSize = NutriFont.Caption,
            color = zoneColor(row.zone),
            modifier = Modifier.width(48.dp)
        )
        Text(if (row.avgActivityCalories > 0) row.avgActivityCalories.toString() else "—", fontSize = NutriFont.Small, modifier = Modifier.width(48.dp))
        Text(
            row.zone,
            fontSize = NutriFont.Caption,
            fontWeight = FontWeight.Medium,
            color = zoneColor(row.zone),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun DayOverviewHeaderRow() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Tag", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(56.dp))
        Text("kg", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Trend", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("kcal", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(52.dp))
        Text("Δ Ziel", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Aktiv.", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
        Text("Zone", fontSize = NutriFont.Caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun DayOverviewDataRow(row: DayOverviewRow) {
    // Hervorgehoben werden Tage, die dem Abnehm-Ziel widersprechen (zu viel oder zu wenig).
    val calHighlight = row.zone == "Plus" || row.zone == "Zu tief"
    val dayLabel = "%02d.%02d.".format(row.date.dayOfMonth, row.date.monthValue)
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (calHighlight) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else Color.Transparent
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(dayLabel, fontSize = NutriFont.Small, fontWeight = FontWeight.Medium, modifier = Modifier.width(56.dp))
        Text(row.weightKg?.let { "%.1f".format(it) } ?: "—", fontSize = NutriFont.Small, modifier = Modifier.width(48.dp))
        Text(
            row.trendWeightKg?.let { "%.1f".format(it) } ?: "—",
            fontSize = NutriFont.Caption,
            color = trendColor(row.trendChangeKg),
            modifier = Modifier.width(48.dp)
        )
        Text(
            if (row.calories > 0) row.calories.toString() else "—",
            fontSize = NutriFont.Small,
            fontWeight = if (calHighlight) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.width(52.dp)
        )
        Text(
            row.balanceKcal?.let { if (it > 0) "+$it" else "$it" } ?: "—",
            fontSize = NutriFont.Caption,
            color = zoneColor(row.zone),
            modifier = Modifier.width(48.dp)
        )
        Text(if (row.activityCalories > 0) row.activityCalories.toString() else "—", fontSize = NutriFont.Small, modifier = Modifier.width(48.dp))
        Text(
            row.zone,
            fontSize = NutriFont.Caption,
            fontWeight = FontWeight.Medium,
            color = zoneColor(row.zone),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun zoneColor(zone: String): Color = when (zone) {
    "Defizit", "Im Ziel" -> NutriColors.good
    "Überschuss", "Plus" -> NutriColors.bad
    "Zu tief" -> NutriColors.warning
    "Erhalt" -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Trendgewicht: fallend = grün (Abnehmen), steigend = rot, ±0.02 kg/Tag gilt als flach. */
@Composable
internal fun trendColor(deltaKg: Float?): Color =
    when {
        deltaKg == null -> MaterialTheme.colorScheme.onSurfaceVariant
        deltaKg > 0.02f -> NutriColors.bad
        deltaKg < -0.02f -> NutriColors.good
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

internal fun formatPct(v: Float?): String =
    when {
        v == null -> "—"
        v > 0f -> "+%.1f%%".format(v)
        else -> "%.1f%%".format(v)
    }

@Composable
internal fun pctColor(v: Float?): Color =
    when {
        v == null -> MaterialTheme.colorScheme.onSurfaceVariant
        v > 0.5f -> NutriColors.bad
        v < -0.5f -> NutriColors.good
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
