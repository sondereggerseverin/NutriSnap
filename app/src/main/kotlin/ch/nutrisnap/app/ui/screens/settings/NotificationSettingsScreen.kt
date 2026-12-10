package ch.nutrisnap.app.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.service.NotificationPrefs
import ch.nutrisnap.app.service.NotificationScheduler
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

val android.content.Context.notifDataStore by preferencesDataStore("notification_prefs")
val KEY_MEAL_REMINDERS  = booleanPreferencesKey("meal_reminders")
val KEY_DAILY_RECAP     = booleanPreferencesKey("daily_recap")
val KEY_BIOMETRIC_LOCK  = booleanPreferencesKey("biometric_lock")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope   = rememberCoroutineScope()

    val config by NotificationPrefs.flow(context)
        .collectAsStateWithLifecycle(initialValue = NotificationPrefs.Config())
    val biometricLock by context.notifDataStore.data
        .map { it[KEY_BIOMETRIC_LOCK] ?: false }
        .collectAsStateWithLifecycle(initialValue = false)

    // Jede Änderung (Schalter oder Zeit) plant die Alarme sofort neu.
    fun applyNow() = NotificationScheduler.applyFromPrefs(context)

    var timePickerFor by remember { mutableStateOf<Preferences.Key<Int>?>(null) }
    var timePickerStart by remember { mutableIntStateOf(0) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Benachrichtigungen & Sicherheit") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } }
        )
    }) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {

            item { SectionTitle("Benachrichtigungen") }
            item {
                ToggleCard(
                    "Mahlzeiten-Erinnerungen",
                    "Nur wenn die Mahlzeit noch nicht erfasst ist",
                    config.mealReminders
                ) { on ->
                    scope.launch {
                        context.notifDataStore.edit { p -> p[KEY_MEAL_REMINDERS] = on }
                        applyNow()
                    }
                }
            }
            if (config.mealReminders) {
                item {
                    TimeRow("Frühstück", config.breakfastMinutes) {
                        timePickerStart = config.breakfastMinutes
                        timePickerFor = NotificationPrefs.KEY_TIME_BREAKFAST
                    }
                }
                item {
                    TimeRow("Mittagessen", config.lunchMinutes) {
                        timePickerStart = config.lunchMinutes
                        timePickerFor = NotificationPrefs.KEY_TIME_LUNCH
                    }
                }
                item {
                    TimeRow("Abendessen", config.dinnerMinutes) {
                        timePickerStart = config.dinnerMinutes
                        timePickerFor = NotificationPrefs.KEY_TIME_DINNER
                    }
                }
            }
            item {
                ToggleCard(
                    "Tagesrückblick",
                    "Kalorien und Protein des Tages, ${NotificationPrefs.format(config.recapMinutes)} Uhr",
                    config.dailyRecap
                ) { on ->
                    scope.launch {
                        context.notifDataStore.edit { p -> p[KEY_DAILY_RECAP] = on }
                        applyNow()
                    }
                }
            }
            if (config.dailyRecap) {
                item {
                    TimeRow("Rückblick", config.recapMinutes) {
                        timePickerStart = config.recapMinutes
                        timePickerFor = NotificationPrefs.KEY_TIME_RECAP
                    }
                }
            }
            item {
                ToggleCard(
                    "Vorrat läuft ab",
                    "Hinweis, wenn Positionen im Inventar bald ablaufen",
                    config.expiryAlert
                ) { on ->
                    scope.launch {
                        context.notifDataStore.edit { p -> p[NotificationPrefs.KEY_EXPIRY_ALERT] = on }
                        applyNow()
                    }
                }
            }
            if (config.expiryAlert) {
                item {
                    TimeRow("Ablauf-Hinweis", config.expiryMinutes) {
                        timePickerStart = config.expiryMinutes
                        timePickerFor = NotificationPrefs.KEY_TIME_EXPIRY
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)); SectionTitle("Sicherheit") }
            item {
                ToggleCard("Biometrie-Sperre", "App mit Fingerabdruck / PIN entsperren", biometricLock) { on ->
                    scope.launch { context.notifDataStore.edit { p -> p[KEY_BIOMETRIC_LOCK] = on } }
                }
            }
        }
    }

    timePickerFor?.let { key ->
        val state = rememberTimePickerState(
            initialHour = timePickerStart / 60,
            initialMinute = timePickerStart % 60,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { timePickerFor = null },
            confirmButton = {
                TextButton(onClick = {
                    val minutes = state.hour * 60 + state.minute
                    timePickerFor = null
                    scope.launch {
                        NotificationPrefs.setTime(context, key, minutes)
                        applyNow()
                    }
                }) { Text("Übernehmen") }
            },
            dismissButton = { TextButton(onClick = { timePickerFor = null }) { Text("Abbrechen") } },
            text = { TimePicker(state = state) }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun TimeRow(label: String, minutes: Int, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Schedule, null, Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClick) { Text(NotificationPrefs.format(minutes)) }
        }
    }
}

@Composable
private fun ToggleCard(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}
