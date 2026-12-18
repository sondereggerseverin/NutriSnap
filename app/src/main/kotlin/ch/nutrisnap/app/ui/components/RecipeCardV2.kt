package ch.nutrisnap.app.ui.components

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.RestaurantMenu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.ui.theme.NutriTouchTarget
import ch.nutrisnap.app.ui.theme.NutriColors
import ch.nutrisnap.app.ui.theme.NutriRadius
import coil.compose.AsyncImage
import coil.request.ImageRequest

/** Portionen, die man aus der Liste tracken will (nicht recipe.servings!). */
private val PORTION_STEPS = listOf(1f, 1.5f, 2f, 3f)

/**
 * Einheitliche Rezept-Kachel. Jede Kachel hat exakt denselben Aufbau, egal ob Import,
 * KI-Rezept oder manuell: 4:3-Foto, max. 2 Titelzeilen, Nährwertzeile (kcal + Makros
 * oder „– kcal“ als Platzhalter), Metazeile (Zeit · x× gekocht). Auf dem Foto liegt nur
 * noch EIN Aktionsbutton (+ Tagebuch); Favorit/Bearbeiten/Kopieren/Löschen per Langdruck.
 *
 * Foto-Kachel für das 2/3-Spalten-Grid: Bild oben in fester 4:3-Ratio (passt zu den
 * meisten importierten Fotos – 1:1 oder 4:3 Querformat – und croppt dadurch konsistent,
 * unabhängig von Bildschirmgrösse/Spaltenzahl), Titel + kcal pro Portion darunter auf
 * Kartenfläche statt als Overlay – bleibt lesbar egal wie hell/dunkel das Foto ist und
 * ergibt eine einheitliche Kachelhöhe. Aktionen über Overflow-Menü und schnellem „+ Tagebuch“.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecipeGridCard(
    recipe: Recipe,
    onClick: () -> Unit,
    onAddToDiary: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    /** null = kein Archiv-Eintrag im Menü. */
    onToggleArchive: (() -> Unit)? = null,
    /** Grössere Kacheln mit mehr Abstand/Schrift (Einstellungen) vs. kompakt (Standard). */
    density: Int = 6,
    /** Spaltenzahl des Grids – bei ≥3 engere Typo, damit Name + kcal noch lesbar bleiben. */
    columns: Int = 2,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val baseServings = recipe.servings.coerceAtLeast(1)
    val kcalPer = recipe.totalCalories?.div(baseServings)
    val protPer = recipe.proteinPerServing
    val carbsPer = recipe.carbsPerServing
    val fatPer = recipe.fatPerServing
    // 4 = größere Kacheln (mehr Details), 6 = kompakt (Standard)
    val largeTiles = density <= 4
    val narrow = columns >= 3
    // Bei 3 Spalten: etwas kleinere Schrift, aber 2 Titelzeilen – sonst nur „Proteinr…“
    val titleSize = when {
        largeTiles -> 14.sp
        narrow -> 12.sp
        else -> 13.sp
    }
    val titleLineHeight = when {
        largeTiles -> 18.sp
        narrow -> 15.sp
        else -> 16.sp
    }
    val kcalSize = when {
        largeTiles -> 13.sp
        narrow -> 11.sp
        else -> 12.sp
    }
    val macroSize = when {
        largeTiles -> 11.sp
        narrow -> 10.sp
        else -> 10.sp
    }
    val contentPad = when {
        largeTiles -> 10.dp
        narrow -> 6.dp
        else -> 8.dp
    }
    val btnSize = if (largeTiles) 30.dp else if (narrow) 24.dp else 26.dp
    val btnIconSize = if (largeTiles) 16.dp else if (narrow) 13.dp else 14.dp

    Card(
        modifier = modifier.fillMaxWidth().combinedClickable(
            onClick = onClick,
            onLongClick = { menuOpen = true },
            onLongClickLabel = "Aktionen"
        ),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Foto: feste 4:3-Ratio statt bildschirmabhängiger Höhe → gleichmässiger Crop
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f)) {
                RecipeCardImage(
                    recipe = recipe,
                    modifier = Modifier.fillMaxSize()
                )
                if (recipe.isFavorite) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .size(btnSize)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.38f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Favorite,
                            contentDescription = null,
                            modifier = Modifier.size(btnIconSize),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledIconButton(
                        onClick = onAddToDiary,
                        modifier = Modifier.size(btnSize),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            Icons.Filled.PlaylistAdd,
                            contentDescription = "Ins Tagebuch",
                            modifier = Modifier.size(btnIconSize),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Box {
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (recipe.isFavorite) "Favorit entfernen" else "Als Favorit")
                                },
                                onClick = {
                                    menuOpen = false
                                    onToggleFavorite()
                                },
                                leadingIcon = {
                                    Icon(
                                        if (recipe.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                        null,
                                        Modifier.size(18.dp)
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Bearbeiten") },
                                onClick = {
                                    menuOpen = false
                                    onEdit()
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.RestaurantMenu, null, Modifier.size(18.dp))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Kopieren zum Anpassen") },
                                onClick = {
                                    menuOpen = false
                                    onDuplicate()
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp))
                                }
                            )
                            onToggleArchive?.let { toggle ->
                                DropdownMenuItem(
                                    text = { Text(if (recipe.isArchived) "Aus Archiv zurückholen" else "Archivieren") },
                                    onClick = {
                                        menuOpen = false
                                        toggle()
                                    },
                                    leadingIcon = {
                                        Icon(
                                            if (recipe.isArchived) Icons.Filled.Unarchive else Icons.Filled.Archive,
                                            null,
                                            Modifier.size(18.dp)
                                        )
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Löschen", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    showDeleteConfirm = true
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        null,
                                        Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // Info-Block: immer 2 Titelzeilen → einheitliche Kachelhöhe und bei
            // 3 Spalten noch genug Zeichen für den Namen. Kein fixes height()-Clipping.
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = contentPad, vertical = contentPad)
            ) {
                Text(
                    recipe.displayTitle(),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = titleSize,
                    lineHeight = titleLineHeight,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(if (narrow) 2.dp else 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (largeTiles) 8.dp else 5.dp)
                ) {
                    if (kcalPer != null) {
                        Text(
                            "${kcalPer.toInt()} kcal",
                            fontWeight = FontWeight.Bold,
                            fontSize = kcalSize,
                            color = NutriColors.calories,
                            maxLines = 1
                        )
                        protPer?.takeIf { it > 0f }?.let {
                            Text(
                                "${it.toInt()}P",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = macroSize,
                                color = NutriColors.protein,
                                maxLines = 1
                            )
                        }
                        // Bei 3 Spalten nur kcal + Protein – KH/F machen die Zeile unlesbar eng
                        if (!narrow) {
                            carbsPer?.takeIf { it > 0f }?.let {
                                Text(
                                    "${it.toInt()}KH",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = macroSize,
                                    color = NutriColors.carbs,
                                    maxLines = 1
                                )
                            }
                            fatPer?.takeIf { it > 0f }?.let {
                                Text(
                                    "${it.toInt()}F",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = macroSize,
                                    color = NutriColors.fat,
                                    maxLines = 1
                                )
                            }
                        }
                    } else {
                        Text(
                            "– kcal",
                            fontWeight = FontWeight.Bold,
                            fontSize = kcalSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1
                        )
                    }
                }
                // Metazeile immer gerendert (auch leer) → alle Kacheln gleich hoch
                Text(
                    recipeMetaLine(recipe),
                    fontSize = macroSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Rezept löschen?") },
            text = { Text(recipe.displayTitle()) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    showDeleteConfirm = false
                }) {
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Abbrechen") }
            }
        )
    }
}

/** „⏱ 25 Min · 🍳 3×“ – leer (ein Leerzeichen) wenn nichts bekannt, damit die Höhe gleich bleibt. */
internal fun recipeMetaLine(recipe: Recipe): String {
    val parts = buildList {
        ch.nutrisnap.app.domain.RecipePrepTimeEstimator.estimate(recipe)?.let { add("⏱ ${it.label()}") }
        if (recipe.timesCooked > 0) add("🍳 ${recipe.timesCooked}× gekocht")
        else add("Noch nie gekocht")
    }
    return parts.joinToString(" · ")
}

@Composable
fun RecipeCardImage(recipe: Recipe, modifier: Modifier = Modifier) {
    var loadFailed by remember(recipe.imageUrl) { mutableStateOf(false) }
    val url = recipe.imageUrl
    val showImage = !url.isNullOrBlank() && !loadFailed
    val context = LocalContext.current

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (showImage) {
            // Thumbnails auf ~400px begrenzen – volle Rezeptfotos sonst zu teuer fürs Grid
            val data: Any = if (url.startsWith("file://") || (url.startsWith("/") && !url.startsWith("http"))) {
                val f = java.io.File(url.removePrefix("file://"))
                if (f.exists()) f else url
            } else url
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(data)
                    .size(400)
                    .crossfade(false)
                    .build(),
                contentDescription = recipe.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { loadFailed = true }
            )
        } else {
            // Sichtbarer Fallback statt leerer dunkler Fläche
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF2D6A4F).copy(alpha = 0.85f),
                                Color(0xFF40916C).copy(alpha = 0.7f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.RestaurantMenu,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = Color.White.copy(alpha = 0.85f)
                )
            }
        }
    }
}
