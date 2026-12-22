package ch.nutrisnap.app.data.supabase

import android.util.Log
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.UserProfileEntity
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.model.CustomFoodItem
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.WeightEntry
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.pushSafely
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Pulls rows created on the web app (or another device) down into the local
 * Room database, and links any web-created rows back to a local_id so future
 * pushes from this device upsert instead of duplicating.
 *
 * Call [pullAll] once after login / on app start (and optionally periodically).
 */
object SyncManager {

    /**
     * Pushed ALLE lokalen Daten in die Cloud (Tagebuch, Rezepte, Custom-Foods, Gewicht, Profil).
     * Wird nach Login / Resume aufgerufen, damit selbst getrackte Einträge nicht nur lokal bleiben
     * und nach Reinstall wieder per Pull verfügbar sind.
     */
    /** @return true, wenn das Profil in der Cloud dem lokalen Stand entspricht. */
    suspend fun pushAllLocal(db: NutriDatabase): Boolean {
        SyncStatusHolder.opStarted()
        var firstError: String? = null
        fun noteFailure(label: String, t: Throwable) {
            if (ch.nutrisnap.app.data.repository.isBenignSyncConflict(t)) {
                Log.i("NutriSync", "Push $label: Konflikt/Duplikat – ok (${t.message?.take(60)})")
                return
            }
            Log.e("NutriSync", "Push $label fehlgeschlagen: ${t.message}", t)
            if (firstError == null) {
                firstError = ch.nutrisnap.app.data.repository.humanizeSyncError(t.message)
            }
        }
        // Zuerst die Outbox: dort stehen die Änderungen, die bereits einmal nicht
        // durchkamen – sie sollen nicht hinter einem Voll-Push verhungern.
        runCatching { SyncOutbox.drain(db) }
            .onFailure { noteFailure("sync_queue", it) }
        runCatching { pushDiary(db) }.onFailure { noteFailure("diary_entries", it) }
        runCatching { pushRecipes(db) }.onFailure { noteFailure("recipes", it) }
        runCatching { pushCustomFoods(db) }.onFailure { noteFailure("custom_foods", it) }
        runCatching { pushWeight(db) }.onFailure { noteFailure("weight_entries", it) }
        val profilePushed = runCatching { pushUserProfile(db) }
            .onFailure { noteFailure("user_profiles", it) }
            .isSuccess
        runCatching { SyncStatusHolder.setPending(db.syncQueueDao().failedCountOnce()) }
        if (firstError != null) SyncStatusHolder.opFailed(firstError)
        else SyncStatusHolder.opSucceeded()
        return profilePushed
    }

    private const val PULL_MIN_INTERVAL_MS = 5 * 60_000L

    @Volatile
    private var lastPullAt = 0L

    private val syncMutex = Mutex()

    /**
     * Einstieg aus `ON_RESUME`. Der Pull holt alle Tagebuchzeilen des Nutzers und
     * baut lokal für jede einen Fingerprint – bei knapp 24 000 Zeilen mehrere
     * Megabyte und merkbar Rechenzeit. Bei jedem App-Wechsel ist das nicht
     * vertretbar, also höchstens alle fünf Minuten. Der Push bleibt bei jedem
     * Resume, er kostet nach dem Umbau nur noch einen Request pro Tabelle.
     */
    suspend fun syncOnResume(db: NutriDatabase) {
        // Zwei gleichzeitige Läufe (schneller App-Wechsel) würden Web-Zeilen doppelt anlegen.
        if (!syncMutex.tryLock()) return
        try {
            val profilePushed = pushAllLocal(db)
            val now = System.currentTimeMillis()
            if (now - lastPullAt < PULL_MIN_INTERVAL_MS) return
            // Nur ein vollständiger Pull startet die Wartezeit, sonst blockiert ein Netzfehler
            // den nächsten Versuch fünf Minuten lang.
            if (pullAll(db, includeProfile = profilePushed)) lastPullAt = now
        } finally {
            syncMutex.unlock()
        }
    }

    /** Ein Eintrag-Fehler soll den Rest nicht abbrechen; echte Fehler werden geworfen. */
    private suspend fun pushOne(label: String, block: suspend () -> Unit) {
        runCatching { block() }.onFailure { t ->
            if (ch.nutrisnap.app.data.repository.isBenignSyncConflict(t)) {
                Log.i("NutriSync", "$label: Duplikat – übersprungen")
            } else {
                throw t
            }
        }
    }

    /**
     * Pusht nur, was die Cloud nicht kennt.
     *
     * Vorher ging jede lokale Zeile als eigener Upsert raus – bei knapp 24 000
     * Tagebucheinträgen also knapp 24 000 HTTP-Requests, und das bei jedem
     * Wechsel in den Vordergrund. Der Abgleich kostet jetzt einen Request pro
     * Tabelle (nur die Spalte `local_id`) und sendet in der Regel nichts.
     */
    private suspend fun pushDiary(db: NutriDatabase) {
        val known = SupabaseSync.fetchDiaryLocalIds()
        val missing = db.diaryDao().getAllOnce().filter { it.id !in known }
        if (missing.isEmpty()) return
        Log.i("NutriSync", "Push diary: ${missing.size} fehlen der Cloud")
        for (entry in missing) {
            pushOne("diary ${entry.id}") { SupabaseSync.upsertDiaryEntry(entry) }
        }
    }

    private suspend fun pushRecipes(db: NutriDatabase) {
        val known = SupabaseSync.fetchRecipeLocalIds()
        val missing = db.recipeDao().getAllOnce().filter { it.id !in known }
        if (missing.isEmpty()) return
        Log.i("NutriSync", "Push recipes: ${missing.size} fehlen der Cloud")
        for (r in missing) {
            pushOne("recipe ${r.id}") { SupabaseSync.upsertRecipe(r) }
        }
    }

    private suspend fun pushCustomFoods(db: NutriDatabase) {
        val known = SupabaseSync.fetchCustomFoodLocalIds()
        val missing = db.customFoodDao().getAllOnce().filter { it.id.toLong() !in known }
        if (missing.isEmpty()) return
        Log.i("NutriSync", "Push custom_foods: ${missing.size} fehlen der Cloud")
        for (f in missing) {
            pushOne("custom_food ${f.id}") { SupabaseSync.upsertCustomFood(f) }
        }
    }

    private suspend fun pushWeight(db: NutriDatabase) {
        val known = SupabaseSync.fetchWeightDates()
        val missing = db.weightDao().getAllOnce().filter { it.dateStr !in known }
        if (missing.isEmpty()) return
        Log.i("NutriSync", "Push weight: ${missing.size} fehlen der Cloud")
        for (e in missing) {
            pushOne("weight ${e.dateStr}") { SupabaseSync.upsertWeight(e) }
        }
    }

    private suspend fun pushUserProfile(db: NutriDatabase) {
        val local = db.userProfileDao().get() ?: return
        SupabaseSync.upsertUserProfile(local)
    }

    /**
     * @param includeProfile false, wenn das lokale Profil gerade nicht hochgeladen werden konnte:
     *   der Pull würde neue lokale Ziele mit dem alten Cloud-Stand überschreiben.
     * @return true, wenn alle Tabellen fehlerfrei geladen wurden
     */
    suspend fun pullAll(db: NutriDatabase, includeProfile: Boolean = true): Boolean {
        SyncStatusHolder.opStarted()
        var firstError: String? = null
        fun notePullFailure(label: String, t: Throwable) {
            if (ch.nutrisnap.app.data.repository.isBenignSyncConflict(t)) {
                Log.i("NutriSync", "Pull $label: Konflikt – ok (${t.message?.take(60)})")
                return
            }
            Log.e("NutriSync", "Pull $label fehlgeschlagen: ${t.message}", t)
            if (firstError == null) {
                firstError = ch.nutrisnap.app.data.repository.humanizeSyncError(t.message)
            }
        }
        runCatching { pullDiary(db) }.onFailure { notePullFailure("diary_entries", it) }
        // Bewusst keine automatische Duplikat-Bereinigung im Tagebuch: sie löschte zwei absichtlich
        // gleiche Einträge (zweimal derselbe Kaffee) lokal und in der Cloud. Der Pull legt über
        // die local_id keine Kopien mehr an, siehe [DiaryPullPlan].
        runCatching { pullRecipes(db) }.onFailure { notePullFailure("recipes", it) }
        runCatching {
            val n = deduplicateRecipesLocal(db)
            if (n > 0) Log.i("NutriSync", "Rezept-Dedup nach Pull: $n entfernt")
        }.onFailure {
            Log.e("NutriSync", "Rezept-Dedup fehlgeschlagen: ${it.message}", it)
        }
        runCatching { pullWeight(db) }.onFailure { notePullFailure("weight_entries", it) }
        if (includeProfile) runCatching { pullUserProfile(db) }.onFailure { notePullFailure("user_profiles", it) }
        runCatching { pullCustomFoods(db) }.onFailure { notePullFailure("custom_foods", it) }
        if (firstError != null) SyncStatusHolder.opFailed(firstError)
        else SyncStatusHolder.opSucceeded()
        return firstError == null
    }

    /**
     * user_profiles ist eine Singleton-Zeile pro Nutzer, kein local_id-Linking nötig.
     * NOTE: aktuell "last pull wins" — es gibt noch keinen updatedAt-Vergleich, weil das
     * eine Room-Migration bräuchte. Für Severins Ein-Geräte-Nutzung (Android ist primär,
     * Web nur gelegentlich fürs Profil) unkritisch; sollte die Web-App aktiver werden,
     * wäre ein updatedAt-Feld auf UserProfileEntity der nächste Schritt.
     */
    private suspend fun pullUserProfile(db: NutriDatabase) {
        val dao = db.userProfileDao()
        val remote = SupabaseSync.fetchUserProfile()
        if (remote == null) {
            // Kein Remote-Profil (erster Sync für diesen Nutzer) - lokalen Stand hochladen.
            val local = dao.get() ?: return
            SupabaseSync.upsertUserProfile(local)
            return
        }
        // Auf dem lokalen Stand aufsetzen: applianceModel und lastPrognosisDateStr gibt es nur
        // lokal, ein neu gebautes Entity würde sie bei jedem Pull leeren.
        val local = dao.get() ?: UserProfileEntity()
        dao.upsert(
            local.copy(
                weightKg = remote.weightKg,
                heightCm = remote.heightCm,
                ageYears = remote.ageYears,
                dailyCalorieGoal = remote.dailyCalorieGoal,
                proteinGoalG = remote.proteinGoalG,
                carbsGoalG = remote.carbsGoalG,
                fatGoalG = remote.fatGoalG,
                activityFactor = remote.activityFactor,
                sex = runCatching { Sex.valueOf(remote.sex) }.getOrDefault(Sex.UNSPECIFIED).name,
                birthDateStr = remote.birthDateStr,
                fitnessGoal = remote.fitnessGoal ?: local.fitnessGoal,
                targetWeightKg = remote.targetWeightKg,
                weeklyTargetLossKg = remote.weeklyTargetLossKg
            )
        )
    }

    private suspend fun pullDiary(db: NutriDatabase) {
        val dao = db.diaryDao()
        val remoteRows = SupabaseSync.fetchDiaryEntries()
        // Erst nach dem Laden lesen, damit Löschungen während des Downloads mitzählen.
        val plan = DiaryPullPlan.build(
            local = dao.getAllOnce(),
            remote = remoteRows,
            blockedLocalIds = SyncOutbox.protectedLocalIds(db, SyncEntity.DIARY)
                .mapNotNullTo(HashSet()) { it.toLongOrNull() }
        )
        plan.insert.forEach { dao.insert(it) }
        for ((remoteId, localId) in plan.linkOnly) {
            pushOne("link diary $localId") { SupabaseSync.linkDiaryLocalId(remoteId, localId) }
        }
        for (row in plan.insertAndLink) {
            val remoteId = row.id ?: continue
            val newId = dao.insert(row.toEntry(0L))
            try {
                SupabaseSync.linkDiaryLocalId(remoteId, newId)
            } catch (t: Throwable) {
                // Ohne Verknüpfung entstünde beim nächsten Lauf eine Kopie – lieber neu versuchen.
                withContext(NonCancellable) { dao.getById(newId)?.let { dao.delete(it) } }
                throw t
            }
        }
    }

    private suspend fun pullRecipes(db: NutriDatabase) {
        val dao = db.recipeDao()
        val remoteRows = SupabaseSync.fetchRecipes()
        // Fingerprints bereits vorhandener lokaler Rezepte — analog Diary-Pull.
        val localFingerprints = dao.getAllOnce()
            .map { ch.nutrisnap.app.data.repository.RecipeRepository.contentFingerprint(it) }
            .toMutableSet()
        // localId → schon gesehen (verhindert Doppel-Insert bei kaputten Remote-Daten)
        val seenLocalIds = mutableSetOf<Long>()
        val protectedIds = SyncOutbox.protectedLocalIds(db, SyncEntity.RECIPE)

        for (row in remoteRows) {
            val fp = ch.nutrisnap.app.data.repository.RecipeRepository.contentFingerprint(
                title = row.title,
                sourceUrl = row.sourceUrl,
                ingredients = row.ingredients,
                totalCalories = row.totalCalories,
                servings = row.servings
            )
            val recipeFromRow = Recipe(
                id = row.localId ?: 0L,
                title = row.title,
                description = row.description,
                imageUrl = row.imageUrl,
                sourceUrl = row.sourceUrl,
                platform = row.platform,
                ingredients = row.ingredients,
                instructions = row.instructions,
                totalCalories = row.totalCalories,
                proteinPerServing = row.proteinPerServing,
                carbsPerServing = row.carbsPerServing,
                fatPerServing = row.fatPerServing,
                servings = row.servings,
                prepTimeMinutes = row.prepTimeMinutes,
                tags = row.tags,
                isFavorite = row.isFavorite,
                savedAt = row.savedAt
            )

            if (row.localId != null) {
                // Lokal gelöscht, Cloud-Löschung steht noch aus: nicht zurückholen.
                if (row.localId.toString() in protectedIds) continue
                if (row.localId in seenLocalIds) continue
                seenLocalIds.add(row.localId)
                val existing = dao.getById(row.localId)
                if (existing != null) {
                    localFingerprints.add(fp)
                    continue
                }
                // Inhalt schon unter anderer ID vorhanden → nur verlinken, nicht nochmal inserten
                if (fp in localFingerprints) {
                    if (row.id != null) SupabaseSync.linkRecipeLocalId(row.id, findLocalIdByFingerprint(dao, fp) ?: row.localId)
                    continue
                }
                dao.insert(recipeFromRow.copy(id = row.localId).withGuessedCategoryIfEmpty())
                localFingerprints.add(fp)
            } else {
                // Web-Zeile ohne local_id: nicht erneut einfügen, wenn Inhalt schon lokal da ist
                if (fp in localFingerprints) {
                    val localId = findLocalIdByFingerprint(dao, fp)
                    if (row.id != null && localId != null) {
                        SupabaseSync.linkRecipeLocalId(row.id, localId)
                    }
                    continue
                }
                val newId = dao.insert(recipeFromRow.copy(id = 0).withGuessedCategoryIfEmpty())
                localFingerprints.add(fp)
                if (row.id != null) SupabaseSync.linkRecipeLocalId(row.id, newId)
            }
        }
    }

    private suspend fun findLocalIdByFingerprint(
        dao: ch.nutrisnap.app.data.db.RecipeDao,
        fp: String
    ): Long? = dao.getAllOnce()
        .firstOrNull { ch.nutrisnap.app.data.repository.RecipeRepository.contentFingerprint(it) == fp }
        ?.id

    /**
     * Entfernt lokale Rezept-Duplikate (gleicher Inhalts-Fingerprint).
     * Behält die kleinste id, löscht den Rest inkl. Remote-Delete.
     */
    private suspend fun deduplicateRecipesLocal(db: NutriDatabase): Int {
        val dao = db.recipeDao()
        val all = dao.getAllOnce()
        val keep = linkedMapOf<String, Recipe>()
        val toDelete = mutableListOf<Recipe>()
        for (r in all.sortedBy { it.id }) {
            val key = ch.nutrisnap.app.data.repository.RecipeRepository.contentFingerprint(r)
            if (key in keep) toDelete.add(r) else keep[key] = r
        }
        for (r in toDelete) {
            dao.delete(r)
            pushSafely(SyncEntity.RECIPE, SyncOperation.DELETE, r.id.toString()) { SupabaseSync.deleteRecipe(r.id) }
        }
        return toDelete.size
    }

    private suspend fun pullWeight(db: NutriDatabase) {
        val dao = db.weightDao()
        val remoteRows = SupabaseSync.fetchWeightEntries()
        val protectedDates = SyncOutbox.protectedLocalIds(db, SyncEntity.WEIGHT)
        for (row in remoteRows) {
            // Lokale Korrektur oder Löschung ist neuer als der Cloud-Stand.
            if (row.dateStr in protectedDates) continue
            // weight_entries uses dateStr as the primary key, so a plain upsert
            // (REPLACE on conflict) is enough — no local_id linking needed.
            val existing = dao.getByDate(row.dateStr)
            if (existing == null || existing.weightKg != row.weightKg) {
                dao.upsert(WeightEntry(dateStr = row.dateStr, weightKg = row.weightKg))
            }
        }
    }

    /**
     * Zieht eigene Lebensmittel von Supabase herunter (custom_foods).
     * - Bereits verlinkte Eintraege (local_id != null): nur einfuegen falls lokal fehlt.
     * - Unverlinkte Eintraege (von Web-App): lokal anlegen, dann local_id zurueckschreiben.
     * Bestehende lokale Eintraege werden NICHT ueberschrieben (lokal = Quelle der Wahrheit).
     */
    private suspend fun pullCustomFoods(db: NutriDatabase) {
        val dao = db.customFoodDao()
        val remoteRows = SupabaseSync.fetchCustomFoods()
        val protectedIds = SyncOutbox.protectedLocalIds(db, SyncEntity.CUSTOM_FOOD)
        for (row in remoteRows) {
            if (row.localId != null && row.localId.toString() in protectedIds) continue
            if (row.localId != null) {
                val existing = dao.getById(row.localId.toInt())
                if (existing == null) {
                    dao.insert(
                        CustomFoodItem(
                            id = row.localId.toInt(),
                            name = row.name,
                            calories = row.calories,
                            protein = row.protein,
                            carbs = row.carbs,
                            fat = row.fat,
                            fiber = row.fiber,
                            barcode = row.barcode,
                            brand = row.brand,
                            category = row.category,
                            portionSizeG = row.portionSizeG,
                            createdAt = row.createdAt
                        )
                    )
                }
            } else {
                val newId = dao.insert(
                    CustomFoodItem(
                        name = row.name,
                        calories = row.calories,
                        protein = row.protein,
                        carbs = row.carbs,
                        fat = row.fat,
                        fiber = row.fiber,
                        barcode = row.barcode,
                        brand = row.brand,
                        category = row.category,
                        portionSizeG = row.portionSizeG,
                        createdAt = row.createdAt
                    )
                )
                if (row.id != null) SupabaseSync.linkCustomFoodLocalId(row.id, newId.toInt())
            }
        }
    }
}
