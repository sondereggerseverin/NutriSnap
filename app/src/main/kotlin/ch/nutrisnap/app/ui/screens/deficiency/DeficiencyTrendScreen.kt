package ch.nutrisnap.app.ui.screens.deficiency

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.domain.DeficiencySeverity
import ch.nutrisnap.app.domain.NutrientDeficiencyResult
import ch.nutrisnap.app.domain.NutrientDeficiencyTrend
import ch.nutrisnap.app.domain.NutrientDeficiencyViewModel
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing

/** Tab „Nährstoffe" der Auswertung. */
@Composable
fun DeficiencyTrendContent(vm: NutrientDeficiencyViewModel = viewModel()) {
    val result by vm.result.collectAsStateWithLifecycle()
    val isLoading by vm.isLoading.collectAsStateWithLifecycle()

    when {
            isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            !result.hasEnoughData -> EmptyState(
                icon = Icons.Default.WarningAmber,
                title = "Noch nicht genug Daten",
                message = "Basierend auf ${result.trackedDays} von ${result.minDaysRequired} nötigen " +
                    "getrackten Tagen der letzten 14 Tage. Trag weiter dein Tagebuch, dann erscheint hier " +
                    "der Trend für Vitamine und Mineralstoffe.",
                modifier = Modifier
            )
            result.ratedCount == 0 -> EmptyState(
                icon = Icons.Default.WarningAmber,
                title = "Zu wenig Angaben",
                message = "Zu dem, was du in den letzten 14 Tagen gegessen hast, sind kaum Vitamine und " +
                    "Mineralstoffe hinterlegt. Ein Mangel lässt sich daraus nicht ablesen.",
                modifier = Modifier
            )
            result.trends.isEmpty() -> EmptyState(
                icon = Icons.Default.CheckCircle,
                iconTint = NutriColors.calories,
                title = "Alles im grünen Bereich",
                message = "Bei ${result.ratedCount} Vitaminen und Mineralstoffen gibt es genug Angaben, " +
                    "und bei allen liegt deine Zufuhr über 80% der EU-Referenzmenge." + unknownHint(result),
                modifier = Modifier
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(NutriSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(NutriSpacing.md)
            ) {
                item {
                    Text(
                        "Im Schnitt der letzten 14 Tage unter 80% der EU-Referenzmenge (NRV)." + unknownHint(result),
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(result.trends, key = { it.key }) { trend -> TrendCard(trend) }
            }
        }
}

/** Ohne diesen Satz sähe es aus, als wäre alles Ungenannte in Ordnung. */
private fun unknownHint(result: NutrientDeficiencyResult): String =
    if (result.unknownCount == 0) ""
    else " Zu ${result.unknownCount} weiteren fehlen in deinen Lebensmitteln die Angaben."

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.Unspecified
) {
    Column(
        modifier.fillMaxSize().padding(NutriSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = if (iconTint == Color.Unspecified) LocalContentColor.current else iconTint
        )
        Spacer(Modifier.height(NutriSpacing.md))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Title, textAlign = TextAlign.Center)
        Spacer(Modifier.height(NutriSpacing.xs))
        Text(
            message,
            fontSize = NutriFont.Body,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TrendCard(trend: NutrientDeficiencyTrend) {
    val color = if (trend.severity == DeficiencySeverity.KRITISCH) NutriColors.fat else NutriColors.carbs
    Card(shape = RoundedCornerShape(NutriRadius.lg)) {
        Column(Modifier.padding(NutriSpacing.lg)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(trend.label, fontWeight = FontWeight.SemiBold, fontSize = NutriFont.Subtitle)
                Text(
                    "${trend.avgPctOfNrv}% NRV",
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.Subtitle,
                    color = color
                )
            }
            Spacer(Modifier.height(NutriSpacing.sm))
            LinearProgressIndicator(
                progress = { (trend.avgPctOfNrv / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(NutriRadius.xs)),
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            Spacer(Modifier.height(NutriSpacing.xs))
            Text(
                if (trend.daysCritical > 0) {
                    "An ${trend.daysCritical} von ${trend.daysTracked} Tagen unter 25% der Referenzmenge"
                } else {
                    "Über ${trend.daysTracked} Tage im Schnitt unter 80% der Referenzmenge"
                },
                fontSize = NutriFont.Caption,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
