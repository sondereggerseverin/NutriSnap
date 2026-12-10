package ch.nutrisnap.app.ui.screens.shopping

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.ShoppingListItem
import ch.nutrisnap.app.data.repository.InventoryRepository
import ch.nutrisnap.app.data.repository.ShoppingListRepository
import ch.nutrisnap.app.domain.RecipeNutritionAnalyzer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Eine über alle Rezepte/manuellen Einträge zusammengefasste Zutat. */
data class AggregatedShoppingItem(
    val name: String,
    val totalGrams: Float,
    val checked: Boolean,
    val itemIds: List<Int>,
    /** Geschätzte Menge aus dem Inventar (g), die diese Position abdeckt. */
    val inventoryGrams: Float = 0f,
    /** Noch zu kaufen nach Inventar-Abzug (g). */
    val stillNeededGrams: Float = totalGrams
)

/** Ereignis für die «Rückgängig»-Snackbar nach dem Entfernen von Einträgen. */
data class ShoppingUndoEvent(val message: String, val removed: List<ShoppingListItem>)

class ShoppingListViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val repo = ShoppingListRepository(db)
    private val inventoryRepo = InventoryRepository(db)

    private val _undoEvents = MutableSharedFlow<ShoppingUndoEvent>(extraBufferCapacity = 4)
    val undoEvents: SharedFlow<ShoppingUndoEvent> = _undoEvents.asSharedFlow()

    val items: StateFlow<List<ShoppingListItem>> = repo.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Normalisierter Name → Inventar-Gramm (g/ml/kg/l). Für Hinweise in der
     * «Nach Rezept»-Liste.
     */
    val inventoryGramsByName: StateFlow<Map<String, Float>> = inventoryRepo.getAll()
        .map { inventory ->
            val map = mutableMapOf<String, Float>()
            inventory.forEach { item ->
                val key = normalizeName(item.name)
                val grams = inventoryToGrams(item.quantity, item.unit)
                if (key.isNotBlank() && grams > 0f) {
                    map[key] = (map[key] ?: 0f) + grams
                }
            }
            map.toMap()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /**
     * Gleiche Zutat aus mehreren Rezepten wird addiert. Zusätzlich: Inventar-Match
     * (Name, case-insensitive) zieht vorhandene Mengen (g/ml ≈ g) vom Bedarf ab.
     */
    val aggregated: StateFlow<List<AggregatedShoppingItem>> =
        combine(repo.observeAll(), inventoryRepo.getAll()) { list, inventory ->
            // Inventar-Name → geschätzte Gramm (nur g/ml/l; Stück ohne Referenz bleibt 0)
            val invByNorm = mutableMapOf<String, Float>()
            inventory.forEach { item ->
                val key = normalizeName(item.name)
                val grams = inventoryToGrams(item.quantity, item.unit)
                if (key.isNotBlank() && grams > 0f) {
                    invByNorm[key] = (invByNorm[key] ?: 0f) + grams
                }
            }
            list.groupBy { normalize(it) }
                .map { (key, group) ->
                    val totalGrams = group.sumOf { effectiveGrams(it).toDouble() }.toFloat()
                    val invKey = normalizeName(key)
                    val invG = invByNorm[invKey] ?: 0f
                    val covered = if (totalGrams > 0f) invG.coerceAtMost(totalGrams) else 0f
                    AggregatedShoppingItem(
                        name = key,
                        totalGrams = totalGrams,
                        checked = group.all { it.checked },
                        itemIds = group.map { it.id },
                        inventoryGrams = covered,
                        stillNeededGrams = (totalGrams - covered).coerceAtLeast(0f)
                    )
                }
                .sortedWith(
                    compareBy<AggregatedShoppingItem> { it.stillNeededGrams <= 0f && it.totalGrams > 0f }
                        .thenBy { it.name }
                )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun inventoryToGrams(quantity: Float, unit: String): Float {
        val u = unit.trim().lowercase()
        return when {
            u in setOf("g", "gramm", "gr") -> quantity
            u in setOf("kg") -> quantity * 1000f
            u in setOf("ml") -> quantity // 1 ml ≈ 1 g Näherung
            u in setOf("l", "liter") -> quantity * 1000f
            else -> 0f // Stk/Packung ohne Referenzgewicht nicht abziehbar
        }
    }

    private fun effectiveGrams(item: ShoppingListItem): Float {
        val line = if (item.amount != null) "${item.amount} ${item.unit ?: ""} ${item.name}" else item.name
        return RecipeNutritionAnalyzer.parseIngredientLine(line)?.amountG ?: 0f
    }

    private fun normalizeName(raw: String): String =
        raw.lowercase()
            .replace(Regex("""\(null\)"""), "")
            .replace(Regex("""\([^)]*\)"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /** Bereinigter, vergleichbarer Name (ohne Menge/Einheit/Marken-Klammern/"(null)"). */
    private fun normalize(item: ShoppingListItem): String {
        val line = if (item.amount != null) "${item.amount} ${item.unit ?: ""} ${item.name}" else item.name
        val parsedName = RecipeNutritionAnalyzer.parseIngredientLine(line)?.name ?: item.name
        return parsedName
            .replace(Regex("""\(null\)"""), "")
            .replace(Regex("""\([^)]*\)"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .replaceFirstChar { it.uppercase() }
            .ifBlank { item.name }
    }

    fun toggleAggregated(agg: AggregatedShoppingItem) {
        val targetChecked = !agg.checked
        viewModelScope.launch {
            items.value.filter { it.id in agg.itemIds }.forEach { item ->
                if (item.checked != targetChecked) repo.toggle(item)
            }
        }
    }

    fun addItem(name: String, amount: Float? = null, unit: String? = null) {
        if (name.isBlank()) return
        viewModelScope.launch { repo.add(name, amount, unit) }
    }

    /**
     * Fügt Rezept-Zutaten hinzu. Mengen in g/ml werden um vorhandenes Inventar
     * reduziert; vollständig abgedeckte Positionen entfallen.
     * @return Anzahl tatsächlich hinzugefügter Zeilen
     */
    fun addRecipeIngredients(
        recipeTitle: String,
        ingredients: List<Triple<String, Float?, String?>>,
        onResult: ((added: Int, skipped: Int) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val inv = inventoryRepo.getAllOnce()
            val invMap = mutableMapOf<String, Float>()
            inv.forEach { item ->
                val key = normalizeName(item.name)
                val g = inventoryToGrams(item.quantity, item.unit)
                if (key.isNotBlank() && g > 0f) invMap[key] = (invMap[key] ?: 0f) + g
            }
            val toAdd = mutableListOf<ShoppingListItem>()
            var skipped = 0
            for ((name, amount, unit) in ingredients) {
                val key = normalizeName(name)
                val unitStr = unit?.trim().orEmpty()
                val canReduce = unitStr.lowercase() in setOf("g", "gramm", "gr", "kg", "ml", "l", "liter")
                if (amount != null && canReduce && key.isNotBlank()) {
                    val needG = when (unitStr.lowercase()) {
                        "kg", "l", "liter" -> amount * 1000f
                        else -> amount
                    }
                    val have = invMap[key] ?: 0f
                    if (have >= needG && needG > 0f) {
                        invMap[key] = have - needG
                        skipped++
                        continue
                    }
                    if (have > 0f && needG > have) {
                        val remainG = needG - have
                        invMap[key] = 0f
                        val (newAmount, newUnit) = when (unitStr.lowercase()) {
                            "kg" -> (remainG / 1000f) to "kg"
                            "l", "liter" -> (remainG / 1000f) to unitStr
                            else -> remainG to unitStr.ifBlank { "g" }
                        }
                        toAdd.add(
                            ShoppingListItem(
                                name = name,
                                amount = newAmount,
                                unit = newUnit,
                                recipeTitle = recipeTitle
                            )
                        )
                        continue
                    }
                }
                toAdd.add(
                    ShoppingListItem(name = name, amount = amount, unit = unit, recipeTitle = recipeTitle)
                )
            }
            if (toAdd.isNotEmpty()) repo.addAll(toAdd)
            onResult?.invoke(toAdd.size, skipped)
        }
    }

    fun inventoryCoveredGrams(item: ShoppingListItem): Float {
        val key = normalizeName(
            RecipeNutritionAnalyzer.parseIngredientLine(
                if (item.amount != null) "${item.amount} ${item.unit ?: ""} ${item.name}" else item.name
            )?.name ?: item.name
        )
        return inventoryGramsByName.value[key] ?: 0f
    }

    fun toggle(item: ShoppingListItem) = viewModelScope.launch { repo.toggle(item) }

    fun delete(item: ShoppingListItem) = viewModelScope.launch {
        repo.delete(item)
        _undoEvents.tryEmit(ShoppingUndoEvent("«${item.name}» entfernt", listOf(item)))
    }

    /**
     * Erledigte Posten wandern in den Vorrat (gleicher Name -> Menge addieren) und
     * verschwinden aus der Liste. Vorher war Einkauf und Inventar nicht verbunden.
     */
    fun moveCheckedToInventory(onDone: (Int) -> Unit = {}) = viewModelScope.launch {
        val done = items.value.filter { it.checked }
        if (done.isEmpty()) { onDone(0); return@launch }
        val existing = inventoryRepo.getAllOnce()
        done.forEach { item ->
            val match = existing.firstOrNull { it.name.equals(item.name.trim(), ignoreCase = true) }
            val amount = item.amount ?: 1f
            val unit = item.unit?.ifBlank { null } ?: match?.unit ?: "Stk"
            inventoryRepo.upsert(
                ch.nutrisnap.app.data.model.InventoryItem(
                    id = match?.id ?: 0L,
                    name = match?.name ?: item.name.trim(),
                    // Nur addieren, wenn die Einheit passt – sonst bleibt die bekannte Menge stehen.
                    quantity = if (match != null && match.unit.equals(unit, ignoreCase = true))
                        match.quantity + amount else amount,
                    unit = unit,
                    notes = match?.notes ?: "",
                    barcode = match?.barcode,
                    foodItemId = match?.foodItemId,
                    location = match?.location ?: "",
                    createdAt = match?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    expiresAt = match?.expiresAt
                )
            )
        }
        repo.clearChecked()
        onDone(done.size)
    }

    fun clearChecked() = viewModelScope.launch {
        val gone = items.value.filter { it.checked }
        if (gone.isEmpty()) return@launch
        repo.clearChecked()
        _undoEvents.tryEmit(ShoppingUndoEvent("${gone.size} erledigte Einträge entfernt", gone))
    }

    fun clearAll() = viewModelScope.launch {
        val gone = items.value
        if (gone.isEmpty()) return@launch
        repo.clearAll()
        _undoEvents.tryEmit(ShoppingUndoEvent("Liste geleert (${gone.size} Einträge)", gone))
    }

    /** «Rückgängig»: Einträge mit ihren ursprünglichen IDs/Zeitstempeln wiederherstellen. */
    fun restore(removed: List<ShoppingListItem>) = viewModelScope.launch { repo.addAll(removed) }

    /** Text zum Teilen/Kopieren: offene Positionen, nach Supermarkt-Gang sortiert. */
    fun buildShareText(): String {
        val lines = aggregated.value
            .filter { !it.checked && !(it.totalGrams > 0f && it.stillNeededGrams <= 0f) }
            .map { agg ->
                val grams = if (agg.totalGrams > 0f) agg.stillNeededGrams.toInt() else 0
                ch.nutrisnap.app.domain.ShoppingListText.Line(
                    agg.name,
                    if (grams > 0) "$grams g" else null
                )
            }
        return ch.nutrisnap.app.domain.ShoppingListText.build(lines)
    }
}
