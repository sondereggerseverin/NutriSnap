package ch.nutrisnap.app.ui.screens.home

import ch.nutrisnap.app.utils.toDecimalOrNull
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

@Composable
internal fun HealthCard(
    data: ch.nutrisnap.app.data.model.HealthConnectCache?,
    hasPermission: Boolean,
    onOpenHealth: () -> Unit,
    /** Zusammengeführtes Gewicht (HC + manuell), damit auch manuelle Einträge erscheinen. */
    weightKg: Float? = null,
    onEditWeight: () -> Unit = {}
) {
    NutriCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs),
        onClick = onOpenHealth
    ) {
        Column(Modifier.padding(NutriSpacing.lg)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Favorite, null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text(
                        "Health Connect",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = NutriFont.BodyLarge
                    )
                }
                Icon(
                    Icons.Default.ChevronRight, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(NutriSpacing.md))

            if (!hasPermission || data == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Info, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text(
                        "Tippe um Health Connect zu verbinden",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    HealthStatItem(icon = "\uD83D\uDC63", value = "%,d".format(data.steps), label = "Schritte")
                    HealthStatItem(
                        icon = "\uD83D\uDD25",
                        value = data.activeCaloriesKcal?.let { "${it.toInt()} kcal" } ?: "–",
                        label = "Verbrannt"
                    )
                    if (data.sleepMinutes > 0) {
                        val h = data.sleepMinutes / 60
                        val m = data.sleepMinutes % 60
                        HealthStatItem(icon = "\uD83D\uDE34", value = "${h}h ${m}m", label = "Schlaf")
                    }
                    if (weightKg != null) {
                        Box {
                            HealthStatItem(
                                icon = "\u2696\uFE0F",
                                value = "%.1f kg".format(weightKg),
                                label = "Gewicht"
                            )
                            // Edit icon for manual weight correction
                            Icon(
                                Icons.Default.Edit, "Gewicht bearbeiten",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(12.dp)
                                    .clickable { onEditWeight() }
                            )
                        }
                    }
                }
                // Auto-sync hint
                Spacer(Modifier.height(NutriSpacing.sm))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Sync, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(10.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Automatisch synchronisiert via Health Connect",
                        fontSize = NutriFont.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun HealthStatItem(icon: String, value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(icon, fontSize = NutriFont.Headline)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            fontWeight = FontWeight.Bold,
            fontSize = NutriFont.Body,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            label,
            fontSize = NutriFont.Caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Kompakter Header: gleiche ungefähre Höhe wie vor dem Redesign,
 * damit Ring + alle 4 Mahlzeiten wieder ohne Scrollen auf den Screen passen.
 */
/** Vordergrund im Home-Header (liegt seit dem MeinHealth-Design auf `surface`). */
private val headerFg: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface

@Composable
internal fun HomeHeader(
    state: HomeUiState,
    onShowYesterday: () -> Unit = {},
    onShowToday: () -> Unit = {},
    onEditActivity: () -> Unit = {}
) {
    val macros = rememberMacroColors()
    val overGoal = state.totalCalories > state.adjustedGoal && state.adjustedGoal > 0f

    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            // MeinHealth-Look: weisse/dunkle Karte auf neutral-grauem Hintergrund
            // statt farbigem Gradient-Header.
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(NutriRadius.xl))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp)
            .padding(top = 12.dp, bottom = 12.dp)
    ) {
        // Top-Zeile: Begrüßung + Heute/Gestern-Chip + Streak (keine Extra-Höhe)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.greeting,
                    fontSize = NutriFont.Caption,
                    color = headerFg.copy(alpha = 0.75f),
                    fontWeight = FontWeight.Medium
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.isViewingToday) "Heute" else "Gestern",
                        fontSize = NutriFont.HeadlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = headerFg
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = {
                            if (state.isViewingToday) onShowYesterday() else onShowToday()
                        },
                        shape = NutriPillShape,
                        color = headerFg.copy(alpha = 0.18f)
                    ) {
                        Text(
                            if (state.isViewingToday) "Gestern" else "Heute",
                            fontSize = NutriFont.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = headerFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (state.isAdaptiveTarget && state.isViewingToday) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Adaptiv · ${state.tdeeConfidence}%",
                            fontSize = NutriFont.Caption,
                            color = headerFg.copy(alpha = 0.7f)
                        )
                    }
                }
            }
            StreakBadge(state.streak)
        }

        Spacer(Modifier.height(5.dp))

        // Ring + dichte Kennzahlen-Karte (füllt den rechten Bereich, kein leerer Gap)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MacroRing(
                eaten = state.totalCalories,
                goal = state.adjustedGoal,
                size = 100.dp,
                strokeWidth = 9.dp,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                progressColor = MaterialTheme.colorScheme.primary,
                overflowColor = NutriColors.warning
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (overGoal) {
                            "+${(state.totalCalories - state.adjustedGoal).toInt()}"
                        } else {
                            "${state.remaining.toInt()}"
                        },
                        fontSize = NutriFont.Headline,
                        fontWeight = FontWeight.Bold,
                        color = if (overGoal) NutriColors.warning else macros.calories
                    )
                    Text(
                        if (overGoal) "über" else "übrig",
                        fontSize = NutriFont.Caption,
                        color = if (overGoal) headerFg.copy(alpha = 0.75f)
                                else macros.calories.copy(alpha = 0.9f)
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // Glas-Karte: 2-Spalten-Grid, damit die Breite für Inhalt statt Luft genutzt wird
            val headerStats = buildList {
                add(Triple("Gegessen", "${state.totalCalories.toInt()} kcal", headerFg))
                // Immer anzeigen — Tap öffnet Korrektur (HC + manueller Zusatz)
                val aktivLabel = when {
                    state.manualActivityKcal != null && state.manualActivityKcal!! > 0f ->
                        "+${state.burnedKcal.toInt()} kcal · ✎"
                    state.burnedKcal > 0f ->
                        "+${state.burnedKcal.toInt()} kcal"
                    else -> "anpassen"
                }
                add(Triple("Aktiv", aktivLabel, NutriColors.activity))
                add(Triple("Ziel", "${state.adjustedGoal.toInt()} kcal", headerFg))
                state.lastWeightKg?.let { kg ->
                    // Bevorzugt Wochentrend (Regression über ~3 Wochen): sagt etwas über das Tempo.
                    // Fallback: Differenz zur vorletzten Messung (kann beliebig lange her sein).
                    val rate = state.weeklyWeightRateKg
                    val delta = state.previousWeightKg?.let { prev -> kg - prev }
                    val deltaText = when {
                        rate != null -> " · ${ch.nutrisnap.app.domain.WeightTrend.formatWeeklyRate(rate)}"
                        delta == null -> ""
                        delta > 0.05f -> " · +${"%.1f".format(delta)} kg"
                        delta < -0.05f -> " · ${"%.1f".format(delta)} kg"
                        else -> " · ±0"
                    }
                    // Der Trend steht in der kleineren Zeile, neben der Zahl wurde er abgeschnitten.
                    add(Triple("Gewicht$deltaText", "${"%.1f".format(kg)} kg", headerFg))
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(headerFg.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                headerStats.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (label, value, color) ->
                            HeaderStatCell(
                                label = label,
                                value = value,
                                valueColor = color,
                                modifier = Modifier.weight(1f),
                                onClick = if (label == "Aktiv") onEditActivity else null
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(5.dp))

        // Makros: eine flache Zeile (4 Spalten)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(NutriRadius.md))
                .background(headerFg.copy(alpha = 0.12f))
                .padding(horizontal = 4.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            MacroColumn("Protein", state.totalProtein, state.proteinGoal, accent = macros.protein, modifier = Modifier.weight(1f))
            MacroColumn("Kohlenh.", state.totalCarbs, state.carbsGoal, accent = macros.carbs, modifier = Modifier.weight(1f))
            MacroColumn("Fett", state.totalFat, state.fatGoal, accent = macros.fat, modifier = Modifier.weight(1f))
            MacroColumn("Ballast.", state.totalFiber, state.fiberGoal, decimals = 1, accent = macros.fiber, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
internal fun HeaderStatCell(
    label: String,
    value: String,
    valueColor: Color = headerFg,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier.then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        )
    ) {
        Text(
            label,
            fontSize = NutriFont.Caption,
            color = headerFg.copy(alpha = 0.65f),
            maxLines = 1
        )
        Text(
            value,
            fontSize = NutriFont.Body,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1
        )
    }
}

@Composable
internal fun MacroColumn(
    label: String,
    value: Float,
    goal: Float,
    decimals: Int = 0,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val pct = (value / goal.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val valueText = if (decimals > 0) "%.${decimals}f".format(value) else value.toInt().toString()
    val goalText = goal.toInt().toString()
    Column(
        modifier = modifier
            .padding(horizontal = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: $valueText von $goalText Gramm"
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                valueText,
                fontSize = NutriFont.Small,
                fontWeight = FontWeight.Bold,
                color = headerFg,
                maxLines = 1
            )
            // Ziel sichtbar machen: "33/120g" statt nur "33g"
            Text(
                "/${goalText}g",
                fontSize = NutriFont.Caption,
                color = headerFg.copy(alpha = 0.75f),
                maxLines = 1
            )
        }
        Text(
            label,
            fontSize = NutriFont.Caption,
            color = headerFg.copy(alpha = 0.85f),
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(NutriRadius.xs))
                .background(headerFg.copy(alpha = 0.18f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(pct)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(NutriRadius.xs))
                    .background(accent)
            )
        }
    }
}

@Composable
internal fun StreakBadge(streak: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(NutriRadius.xxl))
            .background(headerFg.copy(alpha = 0.16f))
            .padding(horizontal = NutriSpacing.md, vertical = NutriSpacing.xs)
    ) {
        Text("\uD83D\uDD25", fontSize = NutriFont.BodyLarge)
        Spacer(Modifier.width(NutriSpacing.xs))
        Text(
            "$streak",
            fontSize = NutriFont.Body,
            fontWeight = FontWeight.Bold,
            color = headerFg
        )
    }
}

internal val MEAL_ROW_TEXT_INSET = 69.dp

/** Akzentfarbe der Mahlzeit – hell/dunkel über [NutriColors] aufgelöst. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun mealAccent(type: MealType): Color = when (type) {
    MealType.BREAKFAST -> NutriColors.mealBreakfast
    MealType.LUNCH -> NutriColors.mealLunch
    MealType.DINNER -> NutriColors.mealDinner
    MealType.SNACK -> NutriColors.mealSnack
}

@Composable
internal fun MealOverviewGrid(
    meals: List<MealOverview>,
    onClick: (MealOverview) -> Unit,
    onQuickAdd: (MealOverview) -> Unit
) {
    NutriCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
    ) {
        Column {
            meals.forEachIndexed { index, meal ->
                MealRowItem(
                    meal = meal,
                    onClick = { onClick(meal) },
                    onQuickAdd = { onQuickAdd(meal) }
                )
                if (index < meals.lastIndex) {
                    HorizontalDivider(
                        // Bündig mit dem Zeilentext: 3dp Akzentstreifen + 10dp Zeilen-
                        // padding + 46dp Icon + 10dp Abstand = 69dp.
                        modifier = Modifier.padding(start = MEAL_ROW_TEXT_INSET),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
            }
        }
    }
}

/** Zeile innerhalb der gemeinsamen Mahlzeiten-Karte: farbiger Akzentstreifen links
 *  sorgt für schnelle visuelle Unterscheidung, ohne 4 separate Kartenboxen mit
 *  eigenem Rand zu brauchen (wirkte zuvor unruhig/zusammenhangslos). */
@Composable
internal fun MealRowItem(meal: MealOverview, onClick: () -> Unit, onQuickAdd: () -> Unit) {
    val accent = mealAccent(meal.type)
    val iconSize = NutriTouchTarget.avatar
    val quickAddSize = NutriTouchTarget.min
    val quickAddIconSize = NutriTouchTarget.icon

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 10.dp)
                .clip(RoundedCornerShape(NutriRadius.xs))
                .background(accent)
        )
        Row(
            Modifier
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onClick),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(iconSize)
                        .clip(RoundedCornerShape(NutriRadius.md))
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(meal.icon, fontSize = NutriFont.Headline)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            meal.label,
                            fontSize = NutriFont.Body,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            Icons.Default.ChevronRight, null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "${meal.kcal.toInt()} kcal · ${meal.count} ${if (meal.count == 1) "Eintrag" else "Einträge"}",
                        fontSize = NutriFont.Caption,
                        color = if (meal.count > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            meal.healthScore?.let { score ->
                MealScoreBadge(score = score)
                Spacer(Modifier.width(4.dp))
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(
                onClick = onQuickAdd,
                modifier = Modifier.size(quickAddSize),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = accent.copy(alpha = 0.16f),
                    contentColor = accent
                )
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Zu ${meal.label} hinzufügen",
                    modifier = Modifier.size(quickAddIconSize)
                )
            }
        }
    }
}

@Composable
internal fun MealScoreBadge(score: Int) {
    val color = when {
        score >= 80 -> NutriColors.good
        score >= 55 -> NutriColors.warning
        else -> NutriColors.bad
    }
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "$score",
            fontSize = NutriFont.Caption,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

/** Direkter Scan-Zugriff auf der Startseite (Essen, Barcode, Nährwerttabelle). */
@Composable
internal fun HomeScanQuickAccess(
    onFoodScan: () -> Unit,
    onBarcode: () -> Unit,
    onLabelScan: () -> Unit
) {
    val macros = rememberMacroColors()
    NutriCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
    ) {
        Column(Modifier.padding(NutriSpacing.md)) {
            Text(
                "Scannen",
                fontWeight = FontWeight.SemiBold,
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = NutriSpacing.sm)
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NutriSpacing.sm)
            ) {
                HomeScanChip(
                    icon = Icons.Default.PhotoCamera,
                    label = "Essen",
                    color = macros.calories,
                    onClick = onFoodScan,
                    modifier = Modifier.weight(1f)
                )
                HomeScanChip(
                    icon = Icons.Default.QrCodeScanner,
                    label = "Barcode",
                    color = macros.protein,
                    onClick = onBarcode,
                    modifier = Modifier.weight(1f)
                )
                HomeScanChip(
                    icon = Icons.Default.CameraAlt,
                    label = "Nährwert",
                    color = macros.carbs,
                    onClick = onLabelScan,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun HomeScanChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(NutriRadius.md),
        color = color.copy(alpha = 0.12f)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, Modifier.size(22.dp), tint = color)
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                fontSize = NutriFont.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun StreakCard(streak: Int) {
    if (streak <= 0) return
    val macros = rememberMacroColors()
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = macros.fat.copy(alpha = 0.1f))
    ) {
        Row(
            Modifier.padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(macros.fat.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Text("\uD83D\uDD25", fontSize = NutriFont.Display)
            }
            Spacer(Modifier.width(NutriSpacing.lg))
            Column {
                Text(
                    "$streak-Tage-Streak!",
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.Title,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Du bist auf einem guten Weg. Weiter so!",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun WeightEntryDialog(
    currentWeight: Float?,
    onConfirm: (Float) -> Unit,
    onDismiss: () -> Unit,
    /** Täglicher Prompt: klarerer Titel + „Später“ statt „Abbrechen“. */
    dailyPrompt: Boolean = false,
    /** Tag, auf den der Eintrag geht – im Titel sichtbar, wenn es nicht heute ist. */
    forDate: java.time.LocalDate = java.time.LocalDate.now()
) {
    var text by remember { mutableStateOf(currentWeight?.let { "%.1f".format(it) } ?: "") }
    val kg = ch.nutrisnap.app.domain.InputLimits.parseWeightKg(text)
    val showError = text.isNotBlank() && kg == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    dailyPrompt -> "Gewicht für heute"
                    forDate == java.time.LocalDate.now() -> "Gewicht eintragen"
                    else -> "Gewicht für " + forDate.format(
                        java.time.format.DateTimeFormatter.ofPattern("dd.MM.")
                    )
                }
            )
        },
        text = {
            Column {
                if (dailyPrompt) {
                    Text(
                        "Kurzer Check-in – hilft bei Trend und Kalorienziel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(NutriSpacing.sm))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Gewicht (kg)") },
                    isError = showError,
                    supportingText = if (showError) ({ Text("Bitte 25–400 kg eingeben") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(enabled = kg != null, onClick = { kg?.let(onConfirm) }) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (dailyPrompt) "Später" else "Abbrechen")
            }
        }
    )
}

@Composable
internal fun ManualActivityCard(
    todayKcal: Float?,
    totalActive: Float,
    onClick: () -> Unit
) {
    NutriCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.sm),
        onClick = onClick
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🏃", fontSize = NutriFont.HeadlineLarge)
            Spacer(Modifier.width(NutriSpacing.md))
            Column(Modifier.weight(1f)) {
                Text("Manuelle Aktivität", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge)
                Text(
                    if (todayKcal != null && todayKcal > 0f)
                        "+${todayKcal.toInt()} kcal ins Ziel · gesamt aktiv ${totalActive.toInt()} kcal"
                    else
                        "Tippen, um Aktivitätskalorien einzutragen (zählen 1:1)",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                if (todayKcal != null && todayKcal > 0f) "${todayKcal.toInt()}" else "+",
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.TitleLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * Fasst
 * `HealthCard` (Health-Connect-Stats) und `ManualActivityCard` (manueller Eintrag)
 * in eine gemeinsame Karte statt zwei separater Karten mit Lücke dazwischen –
 * beide Bereiche bleiben unabhängig klickbar (Health Connect öffnen / manuelle
 * Aktivität bearbeiten). Default aus = weiterhin zwei separate Karten.
 */
@Composable
internal fun ActivityCombinedCard(
    data: ch.nutrisnap.app.data.model.HealthConnectCache?,
    hasPermission: Boolean,
    onOpenHealth: () -> Unit,
    weightKg: Float? = null,
    onEditWeight: () -> Unit = {},
    manualTodayKcal: Float?,
    manualTotalActive: Float,
    onOpenManualActivity: () -> Unit
) {
    NutriCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.xs)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable { onOpenHealth() }
                .padding(NutriSpacing.lg)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Favorite, null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text("Health Connect", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge)
                }
                Icon(
                    Icons.Default.ChevronRight, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(NutriSpacing.md))

            if (!hasPermission || data == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Info, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(NutriSpacing.sm))
                    Text(
                        "Tippe um Health Connect zu verbinden",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    HealthStatItem(icon = "\uD83D\uDC63", value = "%,d".format(data.steps), label = "Schritte")
                    HealthStatItem(
                        icon = "\uD83D\uDD25",
                        value = data.activeCaloriesKcal?.let { "${it.toInt()} kcal" } ?: "–",
                        label = "Verbrannt"
                    )
                    if (data.sleepMinutes > 0) {
                        val h = data.sleepMinutes / 60
                        val m = data.sleepMinutes % 60
                        HealthStatItem(icon = "\uD83D\uDE34", value = "${h}h ${m}m", label = "Schlaf")
                    }
                    if (weightKg != null) {
                        Box {
                            HealthStatItem(
                                icon = "\u2696\uFE0F",
                                value = "%.1f kg".format(weightKg),
                                label = "Gewicht"
                            )
                            Icon(
                                Icons.Default.Edit, "Gewicht bearbeiten",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(12.dp)
                                    .clickable { onEditWeight() }
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onOpenManualActivity() }
                .padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🏃", fontSize = NutriFont.HeadlineLarge)
            Spacer(Modifier.width(NutriSpacing.md))
            Column(Modifier.weight(1f)) {
                Text("Manuelle Aktivität", fontWeight = FontWeight.SemiBold, fontSize = NutriFont.BodyLarge)
                Text(
                    if (manualTodayKcal != null && manualTodayKcal > 0f)
                        "+${manualTodayKcal.toInt()} kcal ins Ziel · gesamt aktiv ${manualTotalActive.toInt()} kcal"
                    else
                        "Tippen, um Aktivitätskalorien einzutragen (zählen 1:1)",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                if (manualTodayKcal != null && manualTodayKcal > 0f) "${manualTodayKcal.toInt()}" else "+",
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.TitleLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
internal fun ManualActivityDialog(
    currentKcal: Float?,
    weightKg: Float,
    onConfirm: (kcal: Float) -> Unit,
    onDismiss: () -> Unit,
    dayLabel: String = "heute",
    healthConnectKcal: Int? = null
) {
    var text by remember {
        mutableStateOf(currentKcal?.takeIf { it > 0f }?.let { it.toInt().toString() } ?: "")
    }
    var selectedPreset by remember { mutableStateOf<ActivityPreset?>(null) }
    var durationText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aktivität $dayLabel") },
        text = {
            Column {
                Text(
                    "Zusatz zu Health Connect (z. B. fehlende Sport-kcal). " +
                        (healthConnectKcal?.let { "HC: $it kcal. " } ?: "") +
                        "Preset: MET × Gewicht × Dauer.",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                // Presets
                ACTIVITY_PRESETS.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { preset ->
                            val selected = selectedPreset?.name == preset.name
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedPreset = preset
                                    durationText = preset.defaultDurationMin.toInt().toString()
                                    val dur = preset.defaultDurationMin
                                    val kcal = preset.estimateKcal(weightKg, dur)
                                    text = kcal.toInt().toString()
                                },
                                label = { Text(preset.name, fontSize = NutriFont.Caption) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (selectedPreset != null) {
                    OutlinedTextField(
                        value = durationText,
                        onValueChange = { raw ->
                            durationText = raw.filter { it.isDigit() || it == ',' || it == '.' }
                            val dur = durationText.toDecimalOrNull() ?: selectedPreset!!.defaultDurationMin
                            val kcal = selectedPreset!!.estimateKcal(weightKg, dur)
                            text = kcal.toInt().toString()
                        },
                        label = { Text("Dauer (Minuten)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' }
                        selectedPreset = null // manuelle kcal → Preset lösen
                    },
                    label = { Text("Aktivitätskalorien (kcal)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.toDecimalOrNull() ?: 0f
                val dur = durationText.toDecimalOrNull()
                onConfirm(v.coerceAtLeast(0f))
            }) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}
