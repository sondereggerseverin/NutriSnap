package ch.nutrisnap.app.ui.screens.weight

import ch.nutrisnap.app.domain.InputLimits
import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.WeightEntry
import ch.nutrisnap.app.data.repository.WeightRepository
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriSpacing
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class WeightLogViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = WeightRepository(NutriDatabase.getInstance(app))

    /** Neueste zuerst – beim Korrigieren interessiert der letzte Eintrag. */
    val entries: StateFlow<List<WeightEntry>> = repo.getAll()
        .map { list -> list.sortedByDescending { it.dateStr } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun save(date: LocalDate, kg: Float) = viewModelScope.launch { repo.logWeight(date, kg) }
    fun delete(entry: WeightEntry) = viewModelScope.launch { repo.delete(entry) }
}

private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, dd.MM.yyyy")

/**
 * Gewichtsverlauf mit Korrigieren und Löschen. Ohne diesen Screen blieb ein
 * Tippfehler dauerhaft in der Trend-/TDEE-Berechnung stehen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeightLogScreen(onBack: () -> Unit, vm: WeightLogViewModel = viewModel()) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    var editEntry by remember { mutableStateOf<WeightEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<WeightEntry?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Gewichtsverlauf") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            }
        )
    }) { padding ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "Noch keine Gewichtseinträge.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(NutriSpacing.md),
                verticalArrangement = Arrangement.spacedBy(NutriSpacing.xs)
            ) {
                items(entries, key = { it.dateStr }) { entry ->
                    val date = runCatching { LocalDate.parse(entry.dateStr) }.getOrNull()
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(horizontal = NutriSpacing.md, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "%.1f kg".format(entry.weightKg),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = NutriFont.BodyLarge
                                )
                                Text(
                                    date?.format(DATE_FMT) ?: entry.dateStr,
                                    fontSize = NutriFont.Small,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { editEntry = entry }) {
                                Icon(Icons.Default.Edit, "Korrigieren")
                            }
                            IconButton(onClick = { pendingDelete = entry }) {
                                Icon(
                                    Icons.Default.Delete, "Löschen",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editEntry?.let { entry ->
        var text by remember(entry.dateStr) { mutableStateOf("%.1f".format(entry.weightKg)) }
        val kg = InputLimits.parseWeightKg(text)
        val date = runCatching { LocalDate.parse(entry.dateStr) }.getOrNull()
        AlertDialog(
            onDismissRequest = { editEntry = null },
            title = { Text(date?.format(DATE_FMT) ?: entry.dateStr) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Gewicht (kg)") },
                    isError = kg == null,
                    supportingText = if (kg == null) ({ Text("Bitte 25–400 kg eingeben") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = kg != null && date != null, onClick = {
                    if (kg != null && date != null) vm.save(date, kg)
                    editEntry = null
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton(onClick = { editEntry = null }) { Text("Abbrechen") } }
        )
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Eintrag löschen?") },
            text = { Text("%.1f kg vom %s".format(entry.weightKg, entry.dateStr)) },
            confirmButton = {
                TextButton(onClick = { vm.delete(entry); pendingDelete = null }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Abbrechen") } }
        )
    }
}
