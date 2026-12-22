package ch.nutrisnap.app.data.supabase

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.UserProfileEntity
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.model.CustomFoodItem
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.WeightEntry
import ch.nutrisnap.app.data.repository.RecipeRepository
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.humanizeSyncError
import ch.nutrisnap.app.data.repository.isBenignSyncConflict
import ch.nutrisnap.app.data.repository.pushSafely
import ch.nutrisnap.app.utils.NetworkMonitor
import ch.nutrisnap.app.widget.WidgetUpdater
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/**
 * Hält Room und die Cloud gleich. Eigene Änderungen gehen sofort über die [SyncOutbox] raus; hier
 * kommt dazu, was anderswo entstand (Web-App, Neuinstallation) oder liegen blieb.
 *
 * - Voller Abgleich, einmal am Tag: vergleicht die IDs beider Seiten und überträgt nur, was einer
 *   Seite fehlt. Vorher lud jeder App-Start alle Zeilen neu herunter, bei knapp 24 000
 *   Tagebucheinträgen rund 10 MB.
 * - Kleiner Abruf, höchstens alle fünf Minuten: neue Web-Einträge, Gewicht und Profil.
 */
object SyncManager {

    private const val TAG = "NutriSync"
    private const val PULL_MIN_INTERVAL_MS = 5 * 60_000L
    private const val SESSION_WAIT_MS = 2 * 60_000L
    private const val IMPORT_SESSION_WAIT_MS = 10_000L

    /** Zeilen pro Upload-Anfrage und pro Datenbank-Transaktion. */
    private const val BLOCK = 500

    /** Eigener Scope abseits des UI-Threads: Drehen oder Verlassen der App bricht keinen Lauf ab. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val mutex = Mutex()

    @Volatile
    private var lastPullAt = 0L

    /** Bei jedem Wechsel in den Vordergrund. */
    fun requestSync(context: Context) {
        val app = context.applicationContext
        // Ohne Netz gar nicht erst anfangen: Jede Abfrage würde mehrmals wiederholt, und der
        // Sync-Kreis drehte sich eine halbe Minute. MainActivity ruft beim Verbinden wieder auf.
        if (!NetworkMonitor(app).isCurrentlyOnline()) return
        scope.launch {
            // Zwei gleichzeitige Läufe (schneller App-Wechsel) würden Web-Zeilen doppelt anlegen.
            if (!mutex.tryLock()) return@launch
            try {
                runCatching { sync(NutriDatabase.getInstance(app), SyncSchedule(app)) }
                    .onFailure { Log.e(TAG, "Sync abgebrochen: ${it.message}", it) }
            } finally {
                mutex.unlock()
            }
        }
    }

    /** Nach Importen, die an der Outbox vorbei in die Datenbank schreiben: alles Fehlende hochladen. */
    fun requestFullSync(context: Context) {
        SyncSchedule(context).requestFullSync()
        requestSync(context)
    }

    /**
     * Vor jedem Import: Auf einem neuen Handy zuerst holen, was schon in der Cloud liegt. Sonst
     * erkennt der Import nicht, was es bereits gibt, und legt alles ein zweites Mal an.
     *
     * @throws IllegalStateException wenn der erste Abgleich noch aussteht und jetzt nicht möglich ist
     */
    suspend fun requireFirstSync(context: Context) {
        val app = context.applicationContext
        val schedule = SyncSchedule(app)
        val userId = SupabaseSync.awaitUserId(IMPORT_SESSION_WAIT_MS)
        if (schedule.hasSynced(userId)) return
        if (userId != null && NetworkMonitor(app).isCurrentlyOnline()) {
            // Läuft der erste Abgleich gerade, wartet das hier auf sein Ende.
            mutex.withLock {
                if (!schedule.hasSynced(userId)) sync(NutriDatabase.getInstance(app), schedule)
            }
        }
        check(schedule.hasSynced(userId)) { "Erst mit dem Internet verbinden: Der erste Cloud-Abgleich steht noch aus." }
    }

    private suspend fun sync(db: NutriDatabase, schedule: SyncSchedule) {
        // Beim Start wird das Token oft gerade erst erneuert, bei schwachem Netz dauert das.
        val userId = SupabaseSync.awaitUserId(SESSION_WAIT_MS) ?: return
        val run = Run()
        run.step("sync_queue") { SyncOutbox.drain(db) }
        SyncStatusHolder.setPending(db.syncQueueDao().failedCountOnce())

        val now = System.currentTimeMillis()
        val seen = schedule.lastFullSync(userId)
        val due = SyncSchedule.isDue(seen, now)
        if (!due && now - lastPullAt < PULL_MIN_INTERVAL_MS) return
        val diaryEmpty = db.diaryDao().isEmpty()
        val full = due || diaryEmpty

        if (full) SyncStatusHolder.opStarted()
        // Das Profil zuerst: Nach einer Neuinstallation soll es da sein, bevor es hier jemand ändert.
        run.step("user_profiles") {
            syncProfile(db, localFirst = seen == SyncSchedule.NEVER && !diaryEmpty)
        }
        run.step("weight_entries") { syncWeight(db) }
        run.step("diary_entries") { syncDiary(db, full, run) }
        run.step("recipes") { syncRecipes(db, full, run) }
        run.step("custom_foods") { syncCustomFoods(db, full, run) }

        if (run.complete) {
            lastPullAt = now
            if (full) schedule.markDone(userId, seen, now)
        }
        val error = run.firstError
        if (error == null) SyncStatusHolder.opSucceeded() else SyncStatusHolder.opFailed(error)
    }

    /** Ein Fehler in einer Tabelle hält die anderen nicht auf; gemeldet wird der erste. */
    private class Run {
        var firstError: String? = null
            private set

        /** false: Es blieb etwas liegen, der nächste App-Wechsel versucht es gleich wieder. */
        var complete = true
            private set

        suspend fun step(label: String, block: suspend () -> Unit) {
            val error = runCatching { block() }.exceptionOrNull() ?: return
            if (isBenignSyncConflict(error)) {
                Log.i(TAG, "Sync $label: Konflikt – ok (${error.message?.take(60)})")
                return
            }
            Log.e(TAG, "Sync $label fehlgeschlagen: ${error.message}", error)
            complete = false
            note(error)
        }

        fun note(error: Throwable) {
            if (firstError == null) firstError = humanizeSyncError(error.message)
        }
    }

    // ── Abgleich der IDs ─────────────────────────────────────────────────

    private class IdDiff(val cloudIds: Set<Long>, val missingHere: Set<Long>, val missingInCloud: List<Long>)

    private suspend fun diffIds(
        db: NutriDatabase,
        entity: SyncEntity,
        cloud: suspend () -> Set<Long>,
        local: suspend () -> List<Long>
    ): IdDiff {
        val cloudIds = cloud()
        val localIds = local()
        return IdDiff(
            cloudIds = cloudIds,
            missingHere = cloudIds - localIds.toHashSet() - blockedIds(db, entity),
            missingInCloud = localIds - cloudIds
        )
    }

    /** Hier geändert oder gelöscht und noch nicht in der Cloud: der Pull lässt die Finger davon. */
    private suspend fun blockedIds(db: NutriDatabase, entity: SyncEntity): Set<Long> =
        SyncOutbox.protectedLocalIds(db, entity).mapNotNullTo(HashSet()) { it.toLongOrNull() }

    private suspend fun <T> pushMissing(
        label: String,
        ids: List<Long>,
        run: Run,
        load: suspend (List<Long>) -> List<T>,
        push: suspend (List<T>) -> Unit
    ) {
        if (ids.isEmpty()) return
        Log.i(TAG, "Sync $label: ${ids.size} fehlen der Cloud")
        for (block in ids.chunked(BLOCK)) {
            val rows = load(block)
            if (rows.isEmpty()) continue
            for ((_, error) in pushBlock(rows, { isContentError(it) }, push)) {
                if (isBenignSyncConflict(error)) continue
                Log.e(TAG, "Sync $label: Zeile abgelehnt: ${error.message}", error)
                run.note(error)
            }
        }
    }

    private fun isContentError(error: Throwable): Boolean =
        error is SerializationException || (error is RestException && error.statusCode in setOf(400, 409, 422))

    /** Ein Eintrag-Konflikt soll den Rest nicht abbrechen; echte Fehler werden geworfen. */
    private suspend fun pushOne(label: String, block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull() ?: return
        if (!isBenignSyncConflict(error)) throw error
        Log.i(TAG, "$label: Duplikat – übersprungen")
    }

    /** Ohne Verknüpfung entstünde beim nächsten Lauf eine Kopie: zurücknehmen und neu versuchen. */
    private suspend fun linkOrUndo(link: suspend () -> Unit, undo: suspend () -> Unit) {
        try {
            link()
        } catch (t: Throwable) {
            withContext(NonCancellable) { undo() }
            throw t
        }
    }

    // ── Tagebuch ─────────────────────────────────────────────────────────

    private suspend fun syncDiary(db: NutriDatabase, full: Boolean, run: Run) {
        val dao = db.diaryDao()
        val diff = if (full) {
            diffIds(db, SyncEntity.DIARY, { SupabaseSync.fetchDiaryLocalIds() }, { dao.getAllIds() })
        } else null
        val rows = SupabaseSync.fetchDiaryEntries(diff?.missingHere.orEmpty()) + SupabaseSync.fetchWebDiaryEntries()
        if (rows.isNotEmpty()) pullDiary(db, rows, diff?.cloudIds)
        // Erst jetzt hochladen: Ein nur noch nicht verknüpfter Web-Eintrag ginge sonst doppelt raus.
        if (diff != null) {
            pushMissing("diary_entries", diff.missingInCloud, run, { dao.getByIds(it) }) {
                SupabaseSync.upsertDiaryEntries(it)
            }
        }
    }

    private suspend fun pullDiary(db: NutriDatabase, rows: List<DiaryEntryDto>, cloudIds: Set<Long>?) {
        val dao = db.diaryDao()
        // Erst nach dem Laden lesen, damit Löschungen während des Downloads mitzählen.
        val blocked = blockedIds(db, SyncEntity.DIARY)
        val twins = rows.filter { it.localId == null }.mapTo(HashSet()) { it.dateStr }
            .flatMap { dao.getEntriesForDateOnce(it) }
            .filter { it.id !in blocked }
        val plan = DiaryPullPlan.build(
            local = twins,
            remote = rows,
            blockedLocalIds = blocked,
            knownLocalIds = dao.getAllIds().toHashSet(),
            linkedIds = cloudIds ?: SupabaseSync.knownDiaryLocalIds(twins.map { it.id })
        )
        plan.insert.chunked(BLOCK).forEach { dao.insertMissing(it) }
        for ((remoteId, localId) in plan.linkOnly) {
            pushOne("link diary $localId") { SupabaseSync.linkDiaryLocalId(remoteId, localId) }
        }
        for (row in plan.insertAndLink) {
            val remoteId = row.id ?: continue
            val newId = dao.insert(row.toEntry(0L))
            linkOrUndo({ SupabaseSync.linkDiaryLocalId(remoteId, newId) }) {
                dao.getById(newId)?.let { dao.delete(it) }
            }
        }
        // Bewusst keine automatische Duplikat-Bereinigung: sie löschte zwei absichtlich gleiche
        // Einträge (zweimal derselbe Kaffee) lokal und in der Cloud.
        WidgetUpdater.requestUpdate()
    }

    // ── Rezepte ──────────────────────────────────────────────────────────

    private suspend fun syncRecipes(db: NutriDatabase, full: Boolean, run: Run) {
        val dao = db.recipeDao()
        val diff = if (full) {
            diffIds(db, SyncEntity.RECIPE, { SupabaseSync.fetchRecipeLocalIds() }, { dao.getAllIds() })
        } else null
        val rows = SupabaseSync.fetchRecipes(diff?.missingHere.orEmpty()) + SupabaseSync.fetchWebRecipes()
        if (rows.isNotEmpty()) pullRecipes(db, rows)
        if (diff != null) {
            pushMissing("recipes", diff.missingInCloud, run, { dao.getByIds(it) }) { SupabaseSync.upsertRecipes(it) }
        }
    }

    private suspend fun pullRecipes(db: NutriDatabase, rows: List<RecipeDto>) {
        val dao = db.recipeDao()
        val blocked = blockedIds(db, SyncEntity.RECIPE)
        val links = mutableListOf<Pair<Long, Long>>()
        var inserted = 0
        db.withTransaction {
            val idByContent = HashMap<String, Long>()
            for (recipe in dao.getAllOnce()) idByContent[RecipeRepository.contentFingerprint(recipe)] = recipe.id
            for (row in rows) {
                val remoteId = row.id ?: continue
                val localId = row.localId
                if (localId != null && (localId in blocked || dao.getById(localId) != null)) continue
                val recipe = row.toRecipe(localId ?: 0L)
                val content = RecipeRepository.contentFingerprint(recipe)
                val twin = idByContent[content]
                if (twin != null) {
                    // Gleicher Inhalt liegt schon hier: nur verknüpfen, nicht nochmals anlegen.
                    links += remoteId to twin
                    continue
                }
                val newId = dao.insert(recipe.withGuessedCategoryIfEmpty())
                idByContent[content] = newId
                inserted++
                if (localId == null) links += remoteId to newId
            }
        }
        // Hat das Rezept hier schon seine eigene Cloud-Zeile, ist das ein Konflikt und bleibt so.
        for ((remoteId, localId) in links) {
            pushOne("link recipe $localId") { SupabaseSync.linkRecipeLocalId(remoteId, localId) }
        }
        if (inserted > 0) {
            val removed = deduplicateRecipesLocal(db)
            if (removed > 0) Log.i(TAG, "Rezept-Dedup nach Pull: $removed entfernt")
        }
    }

    /**
     * Entfernt lokale Rezept-Duplikate (gleicher Inhalts-Fingerprint).
     * Behält die kleinste id, löscht den Rest inkl. Remote-Delete.
     */
    private suspend fun deduplicateRecipesLocal(db: NutriDatabase): Int {
        val dao = db.recipeDao()
        val seen = HashSet<String>()
        val extra = dao.getAllOnce().sortedBy { it.id }.filterNot { seen.add(RecipeRepository.contentFingerprint(it)) }
        for (r in extra) {
            dao.delete(r)
            pushSafely(SyncEntity.RECIPE, SyncOperation.DELETE, r.id.toString()) { SupabaseSync.deleteRecipe(r.id) }
        }
        return extra.size
    }

    // ── Eigene Lebensmittel ──────────────────────────────────────────────

    /** Bestehende lokale Einträge werden nicht überschrieben, das Gerät ist die Quelle der Wahrheit. */
    private suspend fun syncCustomFoods(db: NutriDatabase, full: Boolean, run: Run) {
        val dao = db.customFoodDao()
        val diff = if (full) {
            diffIds(db, SyncEntity.CUSTOM_FOOD, { SupabaseSync.fetchCustomFoodLocalIds() }, { dao.getAllIds() })
        } else null
        val missingRows = SupabaseSync.fetchCustomFoods(diff?.missingHere.orEmpty())
        val blocked = blockedIds(db, SyncEntity.CUSTOM_FOOD)
        for (block in missingRows.chunked(BLOCK)) {
            db.withTransaction {
                for (row in block) {
                    val localId = row.localId ?: continue
                    if (localId !in blocked && dao.getById(localId.toInt()) == null) dao.insert(row.toItem(localId.toInt()))
                }
            }
        }
        for (row in SupabaseSync.fetchWebCustomFoods()) {
            val remoteId = row.id ?: continue
            val newId = dao.insert(row.toItem(0)).toInt()
            linkOrUndo({ SupabaseSync.linkCustomFoodLocalId(remoteId, newId) }) {
                dao.getById(newId)?.let { dao.delete(it) }
            }
        }
        if (diff != null) {
            pushMissing("custom_foods", diff.missingInCloud, run, { dao.getByIds(it) }) {
                SupabaseSync.upsertCustomFoods(it)
            }
        }
    }

    // ── Gewicht und Profil ───────────────────────────────────────────────

    /** Wenige Zeilen mit dem Datum als Schlüssel: immer ganz holen und in beide Richtungen angleichen. */
    private suspend fun syncWeight(db: NutriDatabase) {
        val dao = db.weightDao()
        val remote = SupabaseSync.fetchWeightEntries()
        // Lokale Korrektur oder Löschung ist neuer als der Cloud-Stand.
        val blocked = SyncOutbox.protectedLocalIds(db, SyncEntity.WEIGHT)
        val local = dao.getAllOnce().associateBy { it.dateStr }
        for (row in remote) {
            if (row.dateStr in blocked || local[row.dateStr]?.weightKg == row.weightKg) continue
            dao.upsert(WeightEntry(dateStr = row.dateStr, weightKg = row.weightKg))
        }
        val cloudDates = remote.mapTo(HashSet()) { it.dateStr }
        for (entry in local.values) {
            if (entry.dateStr in cloudDates || entry.dateStr in blocked) continue
            pushOne("weight ${entry.dateStr}") { SupabaseSync.upsertWeight(entry) }
        }
    }

    /**
     * Eigene Änderungen gehen über die Outbox raus. Solange keine wartet, gilt der Cloud-Stand:
     * Vorher überschrieb jeder App-Wechsel, was in der Web-App am Profil geändert wurde.
     *
     * @param localFirst erster Abgleich eines schon benutzten Geräts: Der lokale Stand ist massgeblich.
     */
    private suspend fun syncProfile(db: NutriDatabase, localFirst: Boolean) {
        val dao = db.userProfileDao()
        val before = dao.get()
        val remote = if (localFirst && before != null) null else SupabaseSync.fetchUserProfile()
        if (remote == null) {
            before?.let { SupabaseSync.upsertUserProfile(it) }
            return
        }
        db.withTransaction {
            // Während der Anfrage geändert oder noch nicht gesendet: hier liegt der neuere Stand.
            if (dao.get() != before || SyncOutbox.protectedLocalIds(db, SyncEntity.PROFILE).isNotEmpty()) {
                return@withTransaction
            }
            // Auf dem lokalen Stand aufsetzen, sonst gingen die nur lokalen Felder verloren.
            val merged = (before ?: UserProfileEntity()).withCloudValues(remote)
            if (merged != before) dao.upsert(merged)
        }
    }
}

private fun UserProfileEntity.withCloudValues(remote: UserProfileDto) = copy(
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
    fitnessGoal = remote.fitnessGoal ?: fitnessGoal,
    targetWeightKg = remote.targetWeightKg,
    weeklyTargetLossKg = remote.weeklyTargetLossKg
)

private fun RecipeDto.toRecipe(id: Long) = Recipe(
    id = id,
    title = title,
    description = description,
    imageUrl = imageUrl,
    sourceUrl = sourceUrl,
    platform = platform,
    ingredients = ingredients,
    instructions = instructions,
    totalCalories = totalCalories,
    proteinPerServing = proteinPerServing,
    carbsPerServing = carbsPerServing,
    fatPerServing = fatPerServing,
    servings = servings,
    prepTimeMinutes = prepTimeMinutes,
    tags = tags,
    isFavorite = isFavorite,
    savedAt = savedAt
)

private fun CustomFoodDto.toItem(id: Int) = CustomFoodItem(
    id = id,
    name = name,
    calories = calories,
    protein = protein,
    carbs = carbs,
    fat = fat,
    fiber = fiber,
    barcode = barcode,
    brand = brand,
    category = category,
    portionSizeG = portionSizeG,
    createdAt = createdAt
)
