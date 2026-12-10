package ch.nutrisnap.app.ui.components

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.nutrisnap.app.domain.MICRO_META
import ch.nutrisnap.app.domain.MICRO_MINERALS
import ch.nutrisnap.app.domain.MICRO_OTHER
import ch.nutrisnap.app.domain.MICRO_VITAMINS
import ch.nutrisnap.app.domain.NRV_REFERENCE
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriElevation
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriTouchTarget
import ch.nutrisnap.app.ui.theme.NutriSpacing

/**
 * Neutrale Standardkarte: weisse/surface-Fläche, 1dp, NutriRadius.lg. Zentraler
 * Ersatz für die verstreut aufgesetzten `Card(...)`-Stellen. Karten mit bewusst
 * eingefärbtem Container (Makro-Tint, secondaryContainer, reine Border-Karten)
 * bleiben eigenständige `Card(...)`.
 *
 * Einheitliche Buttonhöhe (48dp) und -form (NutriRadius.md) über `Button`/
 * `OutlinedButton`/`FilledTonalButton`/`TextButton` hinweg.
 */
data class NutriButtonStyle(val modifier: Modifier, val shape: Shape)

private val NutriButtonStyleDefault = NutriButtonStyle(
    modifier = Modifier.heightIn(min = NutriTouchTarget.min),
    shape = RoundedCornerShape(NutriRadius.md)
)

/** Einheitliche Buttonhöhe und -form über alle Button-Varianten hinweg. */
fun nutriButtonStyle(): NutriButtonStyle = NutriButtonStyleDefault

@Composable
fun rememberNutriButtonStyle(): NutriButtonStyle = NutriButtonStyleDefault

@Composable
fun NutriCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(NutriRadius.lg),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val elevation = CardDefaults.cardElevation(NutriElevation.card)
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, elevation = elevation, content = content)
    } else {
        Card(modifier = modifier, shape = shape, colors = colors, elevation = elevation, content = content)
    }
}

@Composable
fun MacroBar(
    calories: Float,
    goal: Float,
    protein: Float,
    carbs: Float,
    fat: Float,
    modifier: Modifier = Modifier
) {
    val progress  = (calories / goal.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val remaining = (goal - calories).coerceAtLeast(0f)

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(NutriSpacing.lg)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "${calories.toInt()}",
                        fontWeight = FontWeight.Bold,
                        fontSize = NutriFont.DisplayLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "von ${goal.toInt()} kcal",
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "${remaining.toInt()}",
                        fontWeight = FontWeight.Bold,
                        fontSize = NutriFont.Display,
                        color = if (remaining > 0) NutriColors.calories else MaterialTheme.colorScheme.error
                    )
                    Text(
                        if (remaining > 0) "übrig" else "überschritten",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(NutriSpacing.md))

            LinearProgressIndicator(
                progress        = { progress },
                modifier        = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(NutriRadius.xs)),
                color           = if (progress < 1f) NutriColors.calories else MaterialTheme.colorScheme.error,
                trackColor      = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap       = androidx.compose.ui.graphics.StrokeCap.Round
            )

            Spacer(Modifier.height(NutriSpacing.lg))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                MacroChip("Protein",  protein, NutriColors.protein)
                MacroChip("Kohlenh.", carbs,   NutriColors.carbs)
                MacroChip("Fett",     fat,     NutriColors.fat)
            }
        }
    }
}

/**
 * Nährwert-Fortschrittsbalken im Yazio-Stil
 */
@Composable
fun NutritionFactsProgress(
    calories: Float, caloriesGoal: Float,
    carbs: Float,    carbsGoal: Float,
    protein: Float,  proteinGoal: Float,
    fat: Float,      fatGoal: Float,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.md),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
    ) {
        Column(Modifier.padding(NutriSpacing.lg), verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)) {
            NutritionProgressRow("Kalorien", calories, caloriesGoal, "Cal", NutriColors.calories)
            NutritionProgressRow("Kohlenh.", carbs, carbsGoal, "g", NutriColors.carbs)
            NutritionProgressRow("Protein", protein, proteinGoal, "g", NutriColors.protein)
            NutritionProgressRow("Fett", fat, fatGoal, "g", NutriColors.fat)
        }
    }
}

@Composable
private fun NutritionProgressRow(
    label: String,
    value: Float,
    goal: Float,
    unit: String,
    color: Color
) {
    val progress = (value / goal.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val overGoal = value > goal && goal > 0f
    // Überschreitung ist eine Aussage, nicht nur ein voller Balken – daher immer
    // als Fehlerfarbe, nicht nur optional.
    val barColor = if (overGoal) MaterialTheme.colorScheme.error else color
    Column {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = NutriFont.Body, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "${value.toInt()} / ${goal.toInt()} $unit",
                fontSize = NutriFont.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress   = { progress },
            modifier   = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(NutriRadius.xs)),
            color      = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            strokeCap  = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

// MICRO_META / NRV_REFERENCE / MICRO_OTHER / MICRO_VITAMINS / MICRO_MINERALS wurden nach
// domain/NutrientReferenceData.kt verschoben (Single Source of Truth, auch vom
// NutrientDeficiencyEngine genutzt). Re-exportiert via Import unten, damit bestehende
// Verweise auf ch.nutrisnap.app.ui.components.MICRO_META etc. weiter funktionieren.

@Composable
fun MicronutrientTable(
    perServing: Map<String, Float>,
    ratio: Float,
    contentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val subColor = contentColor.copy(alpha = 0.85f)
    Column(Modifier.fillMaxWidth().padding(top = NutriSpacing.xs)) {
        listOf("Sonstiges" to MICRO_OTHER, "Vitamine" to MICRO_VITAMINS, "Mineralstoffe" to MICRO_MINERALS)
            .forEach { (groupLabel, keys) ->
                val rows = keys.mapNotNull { key -> perServing[key]?.let { key to it } }
                if (rows.isNotEmpty()) {
                    Spacer(Modifier.height(NutriSpacing.sm))
                    Text(
                        groupLabel,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = NutriFont.Small,
                        color = contentColor
                    )
                    rows.forEach { (key, value) ->
                        val (label, unit, factor) = MICRO_META.getValue(key)
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, fontSize = NutriFont.Small, color = subColor)
                            val grams = value * ratio
                            val display = grams * factor
                            val formatted = when {
                                key == "fiber" -> "%.1f".format(display)
                                display in 0.01f..0.99f -> "< 1"
                                else -> display.toInt().toString()
                            }
                            val nrvPct = NRV_REFERENCE[key]?.let { ref -> ((grams / ref) * 100f).toInt() }
                            Text(
                                "$formatted $unit" + (nrvPct?.let { "  ·  $it% NRV" } ?: ""),
                                fontSize = NutriFont.Small, color = subColor
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun MacroChip(label: String, grams: Float, color: Color) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(NutriRadius.sm))
            .background(color.copy(alpha = 0.1f))
            .padding(horizontal = NutriSpacing.md, vertical = NutriSpacing.sm)
    ) {
        Text(
            "${grams.toInt()}g",
            fontWeight = FontWeight.Bold,
            fontSize = NutriFont.Title,
            color = color
        )
        Text(
            label,
            fontSize = NutriFont.Caption,
            fontWeight = FontWeight.Medium,
            color = color.copy(alpha = 0.8f)
        )
    }
}

@Composable
fun SectionHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NutriSpacing.lg, vertical = NutriSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            fontWeight = FontWeight.Bold,
            fontSize = NutriFont.Title,
            color = MaterialTheme.colorScheme.onBackground
        )
        action?.invoke()
    }
}

@Composable
fun EmptyState(icon: @Composable () -> Unit, message: String, sub: String = "") {
    Column(
        Modifier.fillMaxWidth().padding(NutriSpacing.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(NutriRadius.xl))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Spacer(Modifier.height(NutriSpacing.lg))
        Text(
            message,
            fontWeight = FontWeight.SemiBold,
            fontSize = NutriFont.Title,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(NutriSpacing.xs))
            Text(
                sub,
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
