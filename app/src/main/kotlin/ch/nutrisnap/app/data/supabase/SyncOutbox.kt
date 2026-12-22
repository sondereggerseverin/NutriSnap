package ch.nutrisnap.app.data.supabase

import android.util.Log
import androidx.room.withTransaction
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.db.entity.SyncQueueDao
import ch.nutrisnap.app.data.db.entity.SyncQueueEntry
import ch.nutrisnap.app.data.repository.humanizeSyncError
import ch.nutrisnap.app.data.repository.isBenignSyncConflict
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Arbeitet die Outbox ab. Reihenfolge nach `createdAt`, damit ein Löschen nach einem
 * Upsert auch in dieser Reihenfolge in der Cloud landet.
 *
 * Ein Eintrag verschwindet nur aus der Queue, wenn der Push erfolgreich war, der
 * Konflikt gutartig ist (Datensatz liegt bereits in der Cloud) oder der lokale
 * Datensatz inzwischen nicht mehr existiert. Alles andere bekommt exponentiellen
 * Backoff und bleibt stehen – auch über App-Neustarts hinweg.
 */
object SyncOutbox {

    private const val TAG = "NutriSync"
    private const val BACKOFF_BASE_MS = 30_000L
    private const val BACKOFF_MAX_MS = 6 * 60 * 60 * 1000L
    private const val DRAIN_LIMIT = 100

    /** Der Worker startet oft in einem frischen Prozess, dort wird das Token erst erneuert. */
    private const val SESSION_WAIT_MS = 10_000L

    /** Löschungen pro Anfrage. */
    private const val DELETE_BLOCK = 200

    /** Frist, in der ein frisch vorgemerkter Eintrag dem direkten Push gehört. */
    private const val DIRECT_PUSH_GRACE_MS = 60_000L

    /**
     * Pro Datensatz darf nur ein Push gleichzeitig laufen. Sonst kann ein noch laufender
     * Upsert ein späteres Löschen überholen und den Eintrag in der Cloud wiederbeleben.
     */
    private val locks = Array(32) { Mutex() }

    fun lockFor(entity: SyncEntity, localId: String): Mutex =
        locks[Math.floorMod("${entity.name}/$localId".hashCode(), locks.size)]

    /** In dieser Sitzung gelöschte Datensätze, auch wenn die Cloud-Löschung schon durch ist. */
    private val deletedThisSession = ConcurrentHashMap.newKeySet<String>()

    /**
     * Merkt eine Änderung vor, BEVOR sie gesendet wird. Wird die App mitten im Push beendet,
     * steht sie noch hier und wird beim nächsten Start nachgeholt.
     *
     * @return ID des Queue-Eintrags; er wird nach erfolgreichem Push wieder entfernt.
     */
    suspend fun record(
        db: NutriDatabase,
        entity: SyncEntity,
        operation: SyncOperation,
        localId: String
    ): Long {
        val key = "${entity.name}/$localId"
        if (operation == SyncOperation.DELETE) deletedThisSession.add(key) else deletedThisSession.remove(key)
        val dao = db.syncQueueDao()
        return db.withTransaction {
            dao.deleteAllFor(entity.name, localId)
            dao.upsert(
                SyncQueueEntry(
                    entity = entity.name,
                    operation = operation.name,
                    localId = localId,
                    nextAttemptAt = System.currentTimeMillis() + DIRECT_PUSH_GRACE_MS
                )
            )
        }
    }

    /**
     * Merkt viele Löschungen auf einmal vor (Aufräumen, Tagebuch leeren). Es gibt keinen direkten
     * Push dazu: sie sind sofort fällig und gehen beim nächsten [drain] gebündelt raus.
     */
    suspend fun recordDeletes(db: NutriDatabase, entity: SyncEntity, localIds: List<String>) {
        localIds.forEach { deletedThisSession.add("${entity.name}/$it") }
        val dao = db.syncQueueDao()
        db.withTransaction {
            for (block in localIds.chunked(DELETE_BLOCK)) {
                dao.deleteAllForIds(entity.name, block)
                dao.upsertAll(
                    block.map { SyncQueueEntry(entity = entity.name, operation = SyncOperation.DELETE.name, localId = it) }
                )
            }
        }
    }

    /**
     * Lokale IDs, die ein Pull weder anlegen noch überschreiben darf, weil die lokale
     * Änderung (oder Löschung) neuer ist als der Cloud-Stand.
     */
    suspend fun protectedLocalIds(db: NutriDatabase, entity: SyncEntity): Set<String> {
        val prefix = "${entity.name}/"
        return db.syncQueueDao().localIdsFor(entity.name).toSet() +
            deletedThisSession.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    }

    /** @return Anzahl der Einträge, die danach noch in der Queue stehen. */
    suspend fun drain(db: NutriDatabase): Int {
        val dao = db.syncQueueDao()
        val pending = dao.pendingCountOnce()
        // Ohne gültige Anmeldung (Token abgelaufen, kein Netz) gar nicht erst versuchen: Jeder
        // Fehlschlag verlängert die Wartezeit des Eintrags, bis zu sechs Stunden.
        if (pending == 0 || SupabaseSync.awaitUserId(SESSION_WAIT_MS) == null) return pending
        // Scheitert ein Bündel, versucht es der Durchlauf unten einzeln, mit Wartezeit je Eintrag.
        runCatching { drainDiaryDeletes(dao) }
            .onFailure { Log.w(TAG, "Outbox: gebündeltes Löschen fehlgeschlagen: ${it.message}") }
        // Bündel um Bündel, solange alles durchgeht: Nach einem Import warten schnell Hunderte.
        while (sendDue(db, dao)) Unit
        return dao.pendingCountOnce()
    }

    /** @return true, wenn ein volles Bündel ohne Fehler durchging und noch mehr warten dürfte */
    private suspend fun sendDue(db: NutriDatabase, dao: SyncQueueDao): Boolean {
        val due = dao.due(System.currentTimeMillis(), DRAIN_LIMIT)
        var failed = false
        for (item in due) {
            val entity = runCatching { SyncEntity.valueOf(item.entity) }.getOrNull()
            val operation = runCatching { SyncOperation.valueOf(item.operation) }.getOrNull()
            if (entity == null || operation == null) {
                // Unbekannter Typ (z. B. nach einem Umbau) – nicht endlos mitschleppen.
                dao.deleteById(item.id)
                continue
            }
            lockFor(entity, item.localId).withLock<Unit> {
                // Inzwischen vom direkten Push erledigt oder durch eine neuere Änderung ersetzt.
                if (!dao.exists(item.id)) return@withLock
                val result = runCatching { send(db, entity, operation, item.localId) }
                when {
                    result.isSuccess && result.getOrNull() == SendResult.DONE -> dao.deleteById(item.id)
                    result.isSuccess -> {
                        // Lokaler Datensatz ist weg: nichts mehr zu pushen.
                        Log.i(TAG, "Outbox: ${item.entity}/${item.localId} lokal nicht mehr vorhanden, verworfen")
                        dao.deleteById(item.id)
                    }
                    isBenignSyncConflict(result.exceptionOrNull()) -> dao.deleteById(item.id)
                    else -> {
                        failed = true
                        val attempts = item.attempts + 1
                        val delay = (BACKOFF_BASE_MS shl (attempts - 1).coerceAtMost(10))
                            .coerceAtMost(BACKOFF_MAX_MS)
                        dao.markFailed(
                            id = item.id,
                            attempts = attempts,
                            error = humanizeSyncError(result.exceptionOrNull()?.message),
                            nextAttemptAt = System.currentTimeMillis() + delay
                        )
                        Log.w(TAG, "Outbox: ${item.entity}/${item.localId} Versuch $attempts fehlgeschlagen, nächster in ${delay / 1000}s")
                    }
                }
            }
        }
        return due.size == DRAIN_LIMIT && !failed
    }

    private suspend fun drainDiaryDeletes(dao: SyncQueueDao) {
        while (true) {
            val due = dao.dueFor(
                SyncEntity.DIARY.name, SyncOperation.DELETE.name, System.currentTimeMillis(), DELETE_BLOCK
            )
            if (due.size < 2) return
            SupabaseSync.deleteDiaryEntries(due.map { it.localId.toLong() })
            dao.deleteByIds(due.map { it.id })
        }
    }

    private enum class SendResult { DONE, GONE }

    private suspend fun send(
        db: NutriDatabase,
        entity: SyncEntity,
        operation: SyncOperation,
        localId: String
    ): SendResult {
        if (operation == SyncOperation.DELETE) {
            when (entity) {
                SyncEntity.DIARY -> SupabaseSync.deleteDiaryEntry(localId.toLong())
                SyncEntity.RECIPE -> SupabaseSync.deleteRecipe(localId.toLong())
                SyncEntity.CUSTOM_FOOD -> SupabaseSync.deleteCustomFood(localId.toInt())
                SyncEntity.WEIGHT -> SupabaseSync.deleteWeight(localId)
                SyncEntity.PROFILE -> Unit // wird nie gelöscht
            }
            return SendResult.DONE
        }
        // Upsert liest den aktuellen Stand aus Room – nicht den vom Fehlerzeitpunkt.
        when (entity) {
            SyncEntity.DIARY -> {
                val row = db.diaryDao().getById(localId.toLong()) ?: return SendResult.GONE
                SupabaseSync.upsertDiaryEntry(row)
            }
            SyncEntity.RECIPE -> {
                val row = db.recipeDao().getById(localId.toLong()) ?: return SendResult.GONE
                SupabaseSync.upsertRecipe(row)
            }
            SyncEntity.CUSTOM_FOOD -> {
                val row = db.customFoodDao().getById(localId.toInt()) ?: return SendResult.GONE
                SupabaseSync.upsertCustomFood(row)
            }
            SyncEntity.WEIGHT -> {
                val row = db.weightDao().getByDate(localId) ?: return SendResult.GONE
                SupabaseSync.upsertWeight(row)
            }
            SyncEntity.PROFILE -> {
                val row = db.userProfileDao().get() ?: return SendResult.GONE
                SupabaseSync.upsertUserProfile(row)
            }
        }
        return SendResult.DONE
    }
}
