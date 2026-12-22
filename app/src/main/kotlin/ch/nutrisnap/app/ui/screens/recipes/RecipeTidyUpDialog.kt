package ch.nutrisnap.app.ui.screens.recipes

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.ui.components.RecipeCardImage
import ch.nutrisnap.app.ui.components.recipeMetaLine
import ch.nutrisnap.app.ui.theme.NutriFont
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Warteschlange für den Aufräum-Modus: noch nie gesichtet, nie gekocht, nicht archiviert.
 * Älteste Importe zuerst – die sind am ehesten vergessen.
 */
internal fun tidyUpQueue(recipes: List<Recipe>): List<Recipe> =
    recipes.filter { !it.isArchived && it.reviewedAt == null && it.timesCooked <= 0 }
        .sortedBy { it.savedAt }

private enum class TidyAction { KEEP, FAVORITE, ARCHIVE }

/**
 * Aufräum-Modus: Rezepte einzeln durchwischen. Rechts = behalten, links = archivieren
 * (nie löschen, jederzeit unter Filter → Archiv zurückholbar). ★ = behalten + Favorit.
 * Rückgängig stellt den Originalzustand des letzten Rezepts wieder her.
 */
@Composable
internal fun RecipeTidyUpDialog(
    recipes: List<Recipe>,
    onKeep: (Recipe) -> Unit,
    onFavorite: (Recipe) -> Unit,
    onArchive: (Recipe) -> Unit,
    onUndo: (original: Recipe) -> Unit,
    onDismiss: () -> Unit
) {
    // Snapshot beim Öffnen: Updates aus der DB sollen die Reihenfolge nicht umwerfen
    val queue = remember { tidyUpQueue(recipes) }
    var index by remember { mutableIntStateOf(0) }
    val history = remember { mutableStateListOf<Pair<Recipe, TidyAction>>() }
    var keptCount by remember { mutableIntStateOf(0) }
    var archivedCount by remember { mutableIntStateOf(0) }

    fun act(action: TidyAction) {
        val r = queue.getOrNull(index) ?: return
        when (action) {
            TidyAction.KEEP -> { onKeep(r); keptCount++ }
            TidyAction.FAVORITE -> { onFavorite(r); keptCount++ }
            TidyAction.ARCHIVE -> { onArchive(r); archivedCount++ }
        }
        history.add(r to action)
        index++
    }

    fun undo() {
        val (r, action) = history.removeLastOrNull() ?: return
        onUndo(r)
        if (action == TidyAction.ARCHIVE) archivedCount-- else keptCount--
        index--
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("🧹 Aufräumen", fontWeight = FontWeight.Bold, fontSize = NutriFont.Headline)
                        Text(
                            "${index.coerceAtMost(queue.size)} / ${queue.size} · " +
                                "$keptCount behalten · $archivedCount archiviert",
                            fontSize = NutriFont.Body,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { undo() }, enabled = history.isNotEmpty()) {
                        Icon(Icons.Filled.Undo, "Rückgängig")
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Schliessen") }
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (queue.isEmpty()) 1f else index.toFloat() / queue.size },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))

                val current = queue.getOrNull(index)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (current == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🎉", fontSize = NutriFont.Hero)
                            Text(
                                if (queue.isEmpty()) "Nichts mehr aufzuräumen."
                                else "Fertig! $keptCount behalten, $archivedCount archiviert.",
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "Archivierte Rezepte findest du unter Filter → Archiv.",
                                fontSize = NutriFont.Body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = onDismiss) { Text("Schliessen") }
                        }
                    } else {
                        SwipeCard(
                            recipe = current,
                            onSwipedRight = { act(TidyAction.KEEP) },
                            onSwipedLeft = { act(TidyAction.ARCHIVE) }
                        )
                    }
                }

                if (current != null) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { act(TidyAction.ARCHIVE) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Icon(Icons.Filled.Archive, null)
                            Text(" Weg", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { act(TidyAction.FAVORITE) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Favorite, null)
                            Text(" Favorit", maxLines = 1)
                        }
                        Button(onClick = { act(TidyAction.KEEP) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Check, null)
                            Text(" Behalten", maxLines = 1)
                        }
                    }
                    Text(
                        "Tipp: nach links wischen = archivieren, nach rechts = behalten",
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeCard(
    recipe: Recipe,
    onSwipedRight: () -> Unit,
    onSwipedLeft: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val widthPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx()
    }
    val offsetX = remember(recipe.id) { Animatable(0f) }
    val threshold = widthPx * 0.28f
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy", Locale.GERMAN) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(offsetX.value.roundToInt(), 0) }
            .graphicsLayer { rotationZ = offsetX.value / widthPx * 12f }
            .pointerInput(recipe.id) {
                detectDragGestures(
                    onDragEnd = {
                        scope.launch {
                            when {
                                offsetX.value > threshold -> {
                                    offsetX.animateTo(widthPx * 1.5f)
                                    onSwipedRight()
                                }
                                offsetX.value < -threshold -> {
                                    offsetX.animateTo(-widthPx * 1.5f)
                                    onSwipedLeft()
                                }
                                else -> offsetX.animateTo(0f)
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offsetX.animateTo(0f) } }
                ) { change, drag ->
                    change.consume()
                    scope.launch { offsetX.snapTo(offsetX.value + drag.x) }
                }
            },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(4.dp)
    ) {
        Box {
            Column {
                RecipeCardImage(
                    recipe = recipe,
                    modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                )
                Column(Modifier.padding(16.dp)) {
                    Text(
                        recipe.displayTitle(),
                        fontWeight = FontWeight.Bold,
                        fontSize = NutriFont.Headline,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    val servings = recipe.servings.coerceAtLeast(1)
                    val kcal = recipe.totalCalories?.div(servings)?.toInt()
                    val prot = recipe.proteinPerServing?.toInt()
                    Text(
                        listOfNotNull(
                            kcal?.let { "$it kcal" } ?: "– kcal",
                            prot?.takeIf { it > 0 }?.let { "$it g Protein" }
                        ).joinToString(" · "),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        recipeMetaLine(recipe),
                        fontSize = NutriFont.Body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Gespeichert am ${dateFmt.format(Date(recipe.savedAt))}" +
                            (recipe.platform?.let { " · $it" } ?: ""),
                        fontSize = NutriFont.Small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Swipe-Feedback
            val progress = (abs(offsetX.value) / threshold).coerceIn(0f, 1f)
            if (progress > 0.05f) {
                val keep = offsetX.value > 0
                Text(
                    if (keep) "BEHALTEN" else "ARCHIV",
                    fontWeight = FontWeight.Black,
                    fontSize = NutriFont.DisplayLarge,
                    color = (if (keep) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        .copy(alpha = progress),
                    modifier = Modifier
                        .align(if (keep) Alignment.TopStart else Alignment.TopEnd)
                        .padding(20.dp)
                        .rotate(if (keep) -15f else 15f)
                )
            }
        }
    }
}
