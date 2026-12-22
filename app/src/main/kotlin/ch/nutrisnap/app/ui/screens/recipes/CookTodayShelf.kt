package ch.nutrisnap.app.ui.screens.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.domain.CookSuggestMode
import ch.nutrisnap.app.domain.MacroRemaining
import ch.nutrisnap.app.domain.RecipeCookSuggester
import ch.nutrisnap.app.domain.RecipeKind
import ch.nutrisnap.app.ui.components.RecipeGridCard
import ch.nutrisnap.app.ui.theme.NutriFont

private val SHELF_MODES = listOf(
    CookSuggestMode.SMART to "✨ Für dich",
    CookSuggestMode.QUICK to "⏱ Schnell",
    CookSuggestMode.HIGH_PROTEIN to "💪 Protein",
    CookSuggestMode.FAVORITES to "★ Favoriten",
    CookSuggestMode.NEVER_COOKED to "🆕 Neu probieren",
    CookSuggestMode.LONG_AGO to "🔁 Lange her"
)

/**
 * „Was koche ich heute?“-Regal oben in der Rezeptliste. Statt 700+ Rezepte
 * durchzuscrollen, zeigt es 8 passende Vorschläge (Tageszeit, offene Makros,
 * Inventar, lange nicht gekocht …) mit Grund. 🎲 mischt neu, „Mehr“ öffnet
 * das vollständige Vorschlags-Sheet.
 */
@Composable
internal fun CookTodayShelf(
    recipes: List<Recipe>,
    remaining: MacroRemaining?,
    inventoryNames: Set<String>,
    totalCount: Int,
    onOpenRecipe: (Recipe) -> Unit,
    onAddToDiary: (Recipe) -> Unit,
    onEdit: (Recipe) -> Unit,
    onDelete: (Recipe) -> Unit,
    onDuplicate: (Recipe) -> Unit,
    onToggleFavorite: (Recipe) -> Unit,
    onMore: () -> Unit,
    /** Anzahl noch nie gesichteter, nie gekochter Rezepte (0 = Button ausblenden). */
    tidyUpCount: Int = 0,
    onTidyUp: () -> Unit = {}
) {
    var mode by rememberSaveable { mutableStateOf(CookSuggestMode.SMART) }
    var kind by rememberSaveable { mutableStateOf(RecipeKind.ALL) }
    var seed by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    val suggestions = remember(recipes, remaining, inventoryNames, mode, seed, kind) {
        RecipeCookSuggester.suggest(
            recipes = recipes.filter { kind.matches(it) },
            remaining = remaining,
            mode = mode,
            maxResults = 8,
            seed = seed,
            inventoryNames = inventoryNames
        )
    }
    if (recipes.isEmpty()) return

    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Was koche ich heute?",
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.TitleLarge,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { seed = System.currentTimeMillis() }) { Text("🎲 Würfeln") }
            TextButton(onClick = onMore) { Text("Mehr") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RecipeKind.entries.forEach { k ->
                FilterChip(
                    selected = kind == k,
                    onClick = { kind = k },
                    label = { Text(k.label, fontSize = NutriFont.Small) },
                    modifier = Modifier.height(30.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(SHELF_MODES, key = { it.first.name }) { (m, label) ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m },
                    label = { Text(label, fontSize = NutriFont.Small) },
                    modifier = Modifier.height(30.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (suggestions.isEmpty()) {
            Text(
                "Keine passenden Rezepte – probier eine andere Auswahl.",
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 8.dp)
            ) {
                items(suggestions, key = { it.recipe.id }) { s ->
                    Column(Modifier.width(150.dp)) {
                        RecipeGridCard(
                            recipe = s.recipe,
                            onClick = { onOpenRecipe(s.recipe) },
                            onAddToDiary = { onAddToDiary(s.recipe) },
                            onEdit = { onEdit(s.recipe) },
                            onDelete = { onDelete(s.recipe) },
                            onDuplicate = { onDuplicate(s.recipe) },
                            onToggleFavorite = { onToggleFavorite(s.recipe) },
                            columns = 3
                        )
                        s.reasons.firstOrNull()?.let {
                            Text(
                                it,
                                fontSize = NutriFont.Caption,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 4.dp, top = 3.dp)
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Alle Rezepte · $totalCount",
                fontWeight = FontWeight.SemiBold,
                fontSize = NutriFont.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (tidyUpCount > 0) {
                TextButton(onClick = onTidyUp) { Text("🧹 Aufräumen · $tidyUpCount") }
            }
        }
    }
}
