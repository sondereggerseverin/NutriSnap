package ch.nutrisnap.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.nutrisnap.app.domain.MICRO_HIGHLIGHT
import ch.nutrisnap.app.domain.MICRO_META
import ch.nutrisnap.app.domain.MICRO_MINERALS
import ch.nutrisnap.app.domain.MICRO_OTHER
import ch.nutrisnap.app.domain.MICRO_VITAMINS
import ch.nutrisnap.app.domain.NRV_REFERENCE
import ch.nutrisnap.app.domain.ORIENTATION_REFERENCE
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import ch.nutrisnap.app.ui.theme.NutriTouchTarget
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/**
 * Einheitliche Nährstoff-Aufschlüsselung für Rezeptdetail und Tagebuch-Eintrag.
 *
 * Vorher gab es zwei auseinanderlaufende Darstellungen: im Rezeptdetail handgebaute
 * Zeilen für Zucker, gesättigte Fettsäuren und Salz **und** darunter dieselben Werte
 * erneut in der Mikronährstoff-Tabelle unter „Sonstiges"; im Tagebuch nur die Tabelle.
 * Die Tabelle klappte zudem alle bis zu 47 Zeilen gleichzeitig auf.
 *
 * Jetzt: die vier Etikett-Nährstoffe oben fest sichtbar, der Rest in drei
 * einklappbaren Gruppen, Prozentwerte mit Balken.
 */
@Composable
fun NutrientBreakdown(
    perServing: Map<String, Float>,
    ratio: Float = 1f,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    val subColor = contentColor.copy(alpha = 0.85f)
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    val highlights = MICRO_HIGHLIGHT.mapNotNull { key -> perServing[key]?.let { key to it } }
    val groups = listOf(
        "Vitamine" to MICRO_VITAMINS,
        "Mineralstoffe" to MICRO_MINERALS,
        "Weitere" to MICRO_OTHER.filterNot { it in MICRO_HIGHLIGHT }
    ).map { (label, keys) ->
        label to keys.mapNotNull { key -> perServing[key]?.let { key to it } }
    }.filter { it.second.isNotEmpty() }

    if (highlights.isEmpty() && groups.isEmpty()) return

    Column(modifier.fillMaxWidth().padding(top = NutriSpacing.xs)) {
        highlights.forEach { (key, value) ->
            NutrientRow(key, value * ratio, subColor, emphasised = true)
        }

        groups.forEach { (label, rows) ->
            val isOpen = expanded[label] == true
            Spacer(Modifier.height(NutriSpacing.sm))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = NutriTouchTarget.min)
                    .clickable { expanded[label] = !isOpen },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    label,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = NutriFont.Small,
                    color = contentColor,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    rows.size.toString(),
                    fontSize = NutriFont.Small,
                    color = subColor,
                    modifier = Modifier.padding(end = NutriSpacing.xs)
                )
                Icon(
                    if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isOpen) "$label einklappen" else "$label aufklappen",
                    tint = subColor
                )
            }
            AnimatedVisibility(visible = isOpen) {
                Column {
                    rows.forEach { (key, value) ->
                        NutrientRow(key, value * ratio, subColor, emphasised = false)
                    }
                }
            }
        }

        if (highlights.isNotEmpty() || groups.isNotEmpty()) {
            Spacer(Modifier.height(NutriSpacing.sm))
            Text(
                "Prozentwerte: EU-Referenzmenge (NRV). Ballaststoffe, Salz, Zucker und " +
                    "gesättigte Fettsäuren nach D-A-CH-/EU-Richtwert.",
                fontSize = NutriFont.Caption,
                color = contentColor.copy(alpha = 0.6f)
            )
        }
    }
}

/** Eine Nährstoffzeile: Name, Menge in der üblichen Einheit, Anteil am Referenzwert. */
@Composable
private fun NutrientRow(
    key: String,
    grams: Float,
    color: Color,
    emphasised: Boolean
) {
    val meta = MICRO_META[key] ?: return
    val (label, unit, factor) = meta
    val display = grams * factor
    val formatted = when {
        display >= 100f -> display.toInt().toString()
        display >= 10f -> "%.0f".format(display)
        display >= 1f -> "%.1f".format(display)
        display > 0f -> "%.2f".format(display)
        else -> "0"
    }
    val reference = NRV_REFERENCE[key] ?: ORIENTATION_REFERENCE[key]
    val pct = reference?.let { (grams / it * 100f) }

    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                label,
                fontSize = NutriFont.Small,
                fontWeight = if (emphasised) FontWeight.Medium else FontWeight.Normal,
                color = color
            )
            Text(
                "$formatted $unit" + (pct?.let { "  ·  ${it.toInt()} %" } ?: ""),
                fontSize = NutriFont.Small,
                fontWeight = if (emphasised) FontWeight.Medium else FontWeight.Normal,
                color = color
            )
        }
        if (pct != null) {
            // Salz und gesättigte Fettsäuren sind Höchstmengen – Überschreitung ist
            // eine Warnung, bei allen anderen ist viel gut.
            val isLimit = key == "salt" || key == "saturatedFat" || key == "sugar"
            val over = pct > 100f
            val barColor = when {
                isLimit && over -> MaterialTheme.colorScheme.error
                isLimit -> NutriColors.warning
                over -> NutriColors.good
                else -> NutriColors.goodBright
            }
            val animated by animateFloatAsState(
                targetValue = (pct / 100f).coerceIn(0f, 1f),
                label = "nrv_$key"
            )
            LinearProgressIndicator(
                progress = { animated },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(NutriRadius.xs)),
                color = barColor,
                trackColor = color.copy(alpha = 0.15f),
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
    }
}
