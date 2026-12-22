package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.RestaurantMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.domain.SharedContent
import ch.nutrisnap.app.ui.screens.recipegen.RecipeGeneratorScreen
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_INVENTORY_TAB_ENABLED
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing

private enum class RecipeTab(
    val label: String,
    val icon: ImageVector
) {
    SAVED("Rezepte", Icons.Default.RestaurantMenu),
    FREEZER("Gefrierer", Icons.Default.AcUnit),
    INVENTORY("Inventar", Icons.Default.Kitchen),
    AI("KI-Koch", Icons.Default.AutoAwesome)
}

/** Fasst Rezepte, Gefrierer und KI-Koch unter einem Bottom-Nav-Eintrag zusammen. */
@Composable
fun RecipesHubScreen(
    shared: SharedContent = SharedContent.EMPTY,
    onSharedConsumed: () -> Unit = {},
    openCookSheet: Boolean = false
) {
    val prefs = ch.nutrisnap.app.ui.theme.LocalUiPrefs.current
    val inventoryEnabled = prefs?.get(KEY_INVENTORY_TAB_ENABLED) ?: true

    val visibleTabs = remember(inventoryEnabled) {
        RecipeTab.entries.filter { tab ->
            tab != RecipeTab.INVENTORY || inventoryEnabled
        }
    }

    // rememberSaveable: Tab-Auswahl ueberlebt Rotation und Tab-Wechsel im Bottom-Nav.
    var tabName by rememberSaveable { mutableStateOf(RecipeTab.SAVED.name) }
    val tab = runCatching { RecipeTab.valueOf(tabName) }.getOrDefault(RecipeTab.SAVED)

    // Geteiltes landet immer bei den Rezepten, auch wenn zuletzt z. B. der KI-Koch offen war.
    LaunchedEffect(shared) { if (shared.isRecipeShare) tabName = RecipeTab.SAVED.name }

    // Wenn Inventar ausgeschaltet wird und gerade aktiv war → zurück zu Rezepte
    LaunchedEffect(inventoryEnabled, tab) {
        if (!inventoryEnabled && tab == RecipeTab.INVENTORY) {
            tabName = RecipeTab.SAVED.name
        }
    }

    Column(Modifier.fillMaxSize()) {
        RecipeHubSegmentedControl(
            tabs = visibleTabs,
            selected = tab,
            onSelect = { tabName = it.name },
            modifier = Modifier
                .fillMaxWidth()
                // Leicht mehr Top-Luft (~3mm); Bottom 0 – Abstand zur Suche kommt
                // das Screen-Padding am Suchfeld.
                .padding(start = NutriSpacing.md, end = NutriSpacing.md, top = 6.dp, bottom = 0.dp)
        )
        when (tab) {
            RecipeTab.SAVED -> RecipesScreen(
                shared = shared,
                onSharedConsumed = onSharedConsumed,
                openCookSheet = openCookSheet
            )
            RecipeTab.FREEZER -> FreezerScreen()
            RecipeTab.INVENTORY -> {
                if (inventoryEnabled) InventoryScreen()
                else RecipesScreen(
                    shared = shared,
                    onSharedConsumed = onSharedConsumed,
                    openCookSheet = openCookSheet
                )
            }
            RecipeTab.AI -> RecipeGeneratorScreen()
        }
    }
}

@Composable
private fun RecipeHubSegmentedControl(
    tabs: List<RecipeTab>,
    selected: RecipeTab,
    onSelect: (RecipeTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(NutriRadius.lg)

    Row(
        modifier = modifier
            .height(40.dp)
            .clip(trackShape)
            .background(scheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        tabs.forEach { item ->
            val isSelected = item == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.surfaceVariant.copy(alpha = 0f),
                animationSpec = tween(180),
                label = "tabBg"
            )
            val content by animateColorAsState(
                targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                animationSpec = tween(180),
                label = "tabContent"
            )
            val interaction = remember { MutableInteractionSource() }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(NutriRadius.md))
                    .background(bg)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(bounded = true),
                        onClick = { onSelect(item) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        item.icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = content
                    )
                    Text(
                        text = item.label,
                        fontSize = NutriFont.Small,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = content,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
