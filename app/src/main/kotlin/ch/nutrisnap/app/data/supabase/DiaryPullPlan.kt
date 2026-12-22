package ch.nutrisnap.app.data.supabase

import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.MANUAL_FOOD_ITEM_ID
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.repository.DiaryRepository

/**
 * Entscheidet beim Tagebuch-Pull, was mit jeder Cloud-Zeile passiert. Reine Funktion,
 * damit sich die Regeln ohne Datenbank und Netz testen lassen.
 *
 * Massgeblich ist allein die `local_id`. Gleicher Inhalt heisst nicht gleicher Eintrag:
 * zwei identische Kaffees am selben Tag sind zwei Einträge.
 */
internal data class DiaryPullPlan(
    /** Fehlt lokal, trägt aber schon eine local_id → mit genau dieser ID anlegen. */
    val insert: List<DiaryEntry>,
    /** Web-Zeile ohne local_id → lokal neu anlegen und die neue ID zurückschreiben. */
    val insertAndLink: List<DiaryEntryDto>,
    /** Web-Zeile, deren Eintrag lokal schon liegt (Verlinken schlug fehl): remoteId → localId. */
    val linkOnly: List<Pair<Long, Long>>
) {
    companion object {
        /**
         * @param local mögliche Partner für die Web-Zeilen, also mindestens die Einträge ihrer Tage
         * @param blockedLocalIds Einträge mit ausstehender oder gerade erfolgter lokaler
         *   Löschung. Ohne diesen Schutz holt der Pull sie aus der Cloud zurück.
         * @param knownLocalIds alle Einträge, die es hier schon gibt
         * @param linkedIds alle Einträge, die schon eine eigene Cloud-Zeile haben
         */
        fun build(
            local: List<DiaryEntry>,
            remote: List<DiaryEntryDto>,
            blockedLocalIds: Set<Long>,
            knownLocalIds: Set<Long> = local.mapTo(HashSet()) { it.id },
            linkedIds: Set<Long> = remote.mapNotNullTo(HashSet()) { it.localId }
        ): DiaryPullPlan {
            // Nur lokal bekannte Einträge ohne Cloud-Zeile kommen als Partner in Frage, und
            // jeder höchstens einmal.
            val unlinked = HashMap<String, ArrayDeque<Long>>()
            for (entry in local) {
                if (entry.id in linkedIds) continue
                unlinked.getOrPut(DiaryRepository.contentFingerprint(entry)) { ArrayDeque() }.add(entry.id)
            }

            val insert = mutableListOf<DiaryEntry>()
            val insertAndLink = mutableListOf<DiaryEntryDto>()
            val linkOnly = mutableListOf<Pair<Long, Long>>()
            for (row in remote) {
                val localId = row.localId
                if (localId != null) {
                    if (localId !in knownLocalIds && localId !in blockedLocalIds) insert += row.toEntry(localId)
                    continue
                }
                val remoteId = row.id ?: continue
                val partner = unlinked[DiaryRepository.contentFingerprint(row.toEntry(0L))]?.removeFirstOrNull()
                if (partner != null) linkOnly += remoteId to partner else insertAndLink += row
            }
            return DiaryPullPlan(insert, insertAndLink, linkOnly)
        }
    }
}

internal fun DiaryEntryDto.toEntry(id: Long) = DiaryEntry(
    id = id,
    foodItemId = foodItemId ?: MANUAL_FOOD_ITEM_ID,
    foodName = foodName,
    amountGrams = amountGrams,
    mealType = runCatching { MealType.valueOf(mealType) }.getOrDefault(MealType.SNACK),
    dateStr = dateStr,
    calories = calories,
    protein = protein,
    carbs = carbs,
    fat = fat,
    fiber = fiber ?: 0f,
    sugar = sugar ?: 0f,
    saturatedFat = saturatedFat ?: 0f,
    salt = salt ?: 0f,
    sodium = sodium ?: 0f,
    sortOrder = sortOrder ?: 0,
    recipeGrams = recipeGrams,
    matchedRecipeId = matchedRecipeId,
    matchedCustomFoodId = matchedCustomFoodId,
    snapshotImageUrl = snapshotImageUrl
)
