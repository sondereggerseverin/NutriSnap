package ch.nutrisnap.app.ui.screens.settings

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.datastore.preferences.core.edit
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.model.DEFAULT_MEAL_SPLIT
import ch.nutrisnap.app.data.model.MealSplitPreset
import ch.nutrisnap.app.data.model.parseMealOrder
import ch.nutrisnap.app.data.model.parseMealSplit
import ch.nutrisnap.app.data.model.serializeMealSplit
import ch.nutrisnap.app.ui.theme.KEY_MEAL_ORDER
import ch.nutrisnap.app.ui.theme.KEY_MEAL_SPLIT
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import ch.nutrisnap.app.ui.theme.NutriRadius

private fun MealType.label() = when (this) {
    MealType.BREAKFAST -> "Frühstück"
    MealType.LUNCH     -> "Mittagessen"
    MealType.DINNER    -> "Abendessen"
    MealType.SNACK     -> "Snacks"
}

private fun MealType.icon() = when (this) {
    MealType.BREAKFAST -> "☀️"
    MealType.LUNCH     -> "🌤️"
    MealType.DINNER    -> "🌙"
    MealType.SNACK     -> "🍎"
}

/** Zeilenhöhe und zugleich Weg pro Platz beim Ziehen: Passen sie nicht zusammen, hinkt die Zeile dem Finger nach. */
private val ROW_HEIGHT = 56.dp

/** Reihenfolge der Mahlzeiten-Sektionen per Drag-Handle anpassen (wirkt sich auf Home + Diary aus). */
@Composable
fun MealOrderScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope   = rememberCoroutineScope()
    val density = LocalDensity.current
    val rowHeightPx = with(density) { ROW_HEIGHT.toPx() }

    val storedOrder = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current

    val items = remember { mutableStateListOf<MealType>() }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(storedOrder) {
        if (!initialized) {
            items.clear()
            items.addAll(parseMealOrder(storedOrder?.get(KEY_MEAL_ORDER)))
            initialized = true
        }
    }

    var draggedIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY   by remember { mutableStateOf(0f) }

    fun persist() {
        scope.launch {
            context.notifDataStore.edit { p -> p[KEY_MEAL_ORDER] = items.joinToString(",") { it.name } }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            Spacer(Modifier.width(4.dp))
            Text("Mahlzeiten", fontWeight = FontWeight.Bold, fontSize = NutriFont.Headline)
        }
        Text(
            "Ziehe am Handle, um die Reihenfolge auf Start & im Tagebuch anzupassen.",
            fontSize = NutriFont.Body, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))

        Column(Modifier.padding(horizontal = 16.dp)) {
            items.forEachIndexed { index, meal ->
                val isDragged = index == draggedIndex
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .zIndex(if (isDragged) 1f else 0f)
                        .offset { IntOffset(0, if (isDragged) dragOffsetY.roundToInt() else 0) }
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(NutriRadius.md))
                        .background(if (isDragged) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(meal.icon(), fontSize = NutriFont.TitleLarge)
                    Spacer(Modifier.width(10.dp))
                    Text(meal.label(), fontSize = NutriFont.Subtitle, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Icon(
                        Icons.Default.DragHandle,
                        contentDescription = "Verschieben",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.pointerInput(index) {
                            detectDragGestures(
                                onDragStart = { draggedIndex = index; dragOffsetY = 0f },
                                onDragEnd   = { draggedIndex = null; dragOffsetY = 0f; persist() },
                                onDragCancel = { draggedIndex = null; dragOffsetY = 0f },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val current = draggedIndex ?: return@detectDragGestures
                                    dragOffsetY += dragAmount.y
                                    if (dragOffsetY > rowHeightPx / 2 && current < items.lastIndex) {
                                        items.add(current + 1, items.removeAt(current))
                                        draggedIndex = current + 1
                                        dragOffsetY -= rowHeightPx
                                    } else if (dragOffsetY < -rowHeightPx / 2 && current > 0) {
                                        items.add(current - 1, items.removeAt(current))
                                        draggedIndex = current - 1
                                        dragOffsetY += rowHeightPx
                                    }
                                }
                            )
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        MealSplitSection(order = items)
        Spacer(Modifier.height(32.dp))
    }
}

private fun Map<MealType, Float>.toPercent(): Map<MealType, Int> =
    MealType.entries.associateWith { ((this[it] ?: 0f) * 100f).roundToInt() }

/** Anteil am Tagesziel je Mahlzeit: automatisch, per Vorlage oder in 5-%-Schritten. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealSplitSection(order: List<MealType>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored = parseMealSplit(ch.nutrisnap.app.ui.theme.LocalUiPrefs.current?.get(KEY_MEAL_SPLIT))?.toPercent()
    // Zwischenstand, solange die Summe nicht 100 % ergibt; sonst gilt der gespeicherte Wert.
    var pending by remember { mutableStateOf<Map<MealType, Int>?>(null) }
    val current = pending ?: stored

    fun apply(percent: Map<MealType, Int>?) {
        pending = percent
        if (percent != null && percent.values.sum() != 100) return
        scope.launch {
            context.notifDataStore.edit { p ->
                if (percent == null) {
                    p.remove(KEY_MEAL_SPLIT)
                } else {
                    p[KEY_MEAL_SPLIT] = serializeMealSplit(percent)
                }
            }
            if (pending == percent) pending = null
        }
    }

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Kalorienanteil", fontWeight = FontWeight.Bold, fontSize = NutriFont.TitleLarge)
        Text(
            if (current == null) "Automatisch: Die Ziele im Tagebuch folgen deinem Essverhalten, sobald genug Tage erfasst sind."
            else "Deine Aufteilung gilt im Tagebuch und für die Bewertung der Mahlzeiten auf der Startseite.",
            fontSize = NutriFont.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = current == null,
                onClick = { apply(null) },
                label = { Text("Automatisch", fontSize = NutriFont.Small) }
            )
            MealSplitPreset.entries.forEach { preset ->
                val percent = preset.splits.toPercent()
                FilterChip(
                    selected = current == percent,
                    onClick = { apply(percent) },
                    label = { Text(preset.label, fontSize = NutriFont.Small) }
                )
            }
        }
        val shown = current ?: DEFAULT_MEAL_SPLIT.toPercent()
        if (current != null) {
            order.forEach { meal ->
                val value = shown[meal] ?: 0
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${meal.icon()} ${meal.label()}", fontSize = NutriFont.Subtitle, modifier = Modifier.weight(1f))
                    IconButton(onClick = { apply(shown + (meal to value - 5)) }, enabled = value >= 5) {
                        Icon(Icons.Default.Remove, "${meal.label()} 5 % weniger")
                    }
                    Text("$value %", fontSize = NutriFont.Subtitle, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { apply(shown + (meal to value + 5)) }, enabled = value <= 95) {
                        Icon(Icons.Default.Add, "${meal.label()} 5 % mehr")
                    }
                }
            }
            val sum = shown.values.sum()
            if (sum != 100) {
                Text(
                    "Summe $sum % – wird erst bei 100 % übernommen.",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
