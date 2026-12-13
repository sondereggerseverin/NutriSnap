package ch.nutrisnap.app.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import ch.nutrisnap.app.ui.theme.NutriTouchTarget

/**
 * Aufräumen der Vorgeschichte: zeigt erst, was gefunden wurde, und löscht nur auf
 * Bestätigung. Hintergrund ist der mehrfach gelaufene Import, der jeden Tag erneut
 * angelegt und damit Schnitt und Trend verfälscht hat.
 */
@Composable
fun DataCleanupSection(vm: DataCleanupViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var confirmDiary by remember { mutableStateOf(false) }
    var confirmRecipes by remember { mutableStateOf(false) }

    SettingsCard(title = "Daten aufräumen", icon = Icons.Default.CleaningServices) {
        Text(
            "Prüft das Tagebuch auf doppelte, namenlose und offensichtlich falsch " +
                "gebuchte Einträge. Die Prüfung ändert nichts.",
            fontSize = NutriFont.Small,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(NutriSpacing.sm))

        OutlinedButton(
            onClick = vm::check,
            enabled = !state.running,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(NutriRadius.md)
        ) { Text(if (state.checked) "Erneut prüfen" else "Prüfen") }

        if (state.checked) {
            Spacer(Modifier.height(NutriSpacing.sm))
            CleanupLine("Doppelte Einträge", state.duplicates)
            CleanupLine("Einträge ohne Namen und Kalorien", state.placeholders)
            CleanupLine("Einträge über 3000 kcal ohne Menge", state.implausible)
            CleanupLine("Doppelte Rezepte", state.duplicateRecipes.size)

            state.importUpTo?.let {
                Text(
                    "Betrachtet wird die importierte Vorgeschichte bis $it; alles danach " +
                        "bleibt unangetastet.",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = NutriSpacing.xs)
                )
            }

            if (state.duplicates + state.placeholders > 0) {
                Spacer(Modifier.height(NutriSpacing.sm))
                Button(
                    onClick = { confirmDiary = true },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(NutriRadius.md)
                ) { Text("Tagebuch aufräumen") }
            }

            if (state.duplicateRecipes.isNotEmpty()) {
                Spacer(Modifier.height(NutriSpacing.xs))
                OutlinedButton(
                    onClick = { confirmRecipes = true },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(NutriRadius.md)
                ) { Text("Doppelte Rezepte entfernen") }
            }

            if (state.implausibleSamples.isNotEmpty()) {
                Spacer(Modifier.height(NutriSpacing.sm))
                Text(
                    "Zum Prüfen – hier wird nichts automatisch gelöscht:",
                    fontSize = NutriFont.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                state.implausibleSamples.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.foodName,
                                fontSize = NutriFont.Body,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${entry.dateStr} · ${entry.calories.toInt()} kcal",
                                fontSize = NutriFont.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { vm.deleteEntry(entry) },
                            modifier = Modifier.size(NutriTouchTarget.min)
                        ) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "Eintrag löschen",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        state.lastResult?.let {
            Spacer(Modifier.height(NutriSpacing.xs))
            Text(it, fontSize = NutriFont.Small, color = MaterialTheme.colorScheme.primary)
        }
    }

    if (confirmDiary) {
        AlertDialog(
            onDismissRequest = { confirmDiary = false },
            title = { Text("Aufräumen?") },
            text = {
                Text(
                    "${state.duplicates + state.placeholders} Einträge werden gelöscht. " +
                        "Von mehrfach vorhandenen Einträgen bleibt jeweils einer."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDiary = false; vm.cleanDiary() }) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiary = false }) { Text("Abbrechen") }
            }
        )
    }

    if (confirmRecipes) {
        AlertDialog(
            onDismissRequest = { confirmRecipes = false },
            title = { Text("Doppelte Rezepte entfernen?") },
            text = {
                Text(
                    "${state.duplicateRecipes.size} Rezepte werden gelöscht. Das jeweils " +
                        "älteste bleibt, im Tagebuch verwendete werden übersprungen."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmRecipes = false; vm.removeDuplicateRecipes() }) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRecipes = false }) { Text("Abbrechen") }
            }
        )
    }
}

@Composable
private fun CleanupLine(label: String, count: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = NutriFont.Body, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(NutriSpacing.sm))
        Text(
            count.toString(),
            fontSize = NutriFont.Body,
            fontWeight = FontWeight.SemiBold,
            color = if (count > 0) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
