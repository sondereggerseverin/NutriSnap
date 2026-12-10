package ch.nutrisnap.app.data.supabase

import android.util.Log
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.db.entity.SyncQueueEntry
import ch.nutrisnap.app.data.repository.humanizeSyncError
import ch.nutrisnap.app.data.repository.isBenignSyncConflict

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

    suspend fun enqueue(
        db: NutriDatabase,
        entity: SyncEntity,
        operation: SyncOperation,
        localId: String,
        error: String? = null
    ) {
        val dao = db.syncQueueDao()
        if (operation == SyncOperation.DELETE) {
            dao.dropPendingUpserts(entity.name, localId)
        }
        dao.upsert(
            SyncQueueEntry(
                entity = entity.name,
                operation = operation.name,
                localId = localId,
                lastError = error
            )
        )
        Log.w(TAG, "Outbox: ${entity.name}/${operation.name}/$localId vorgemerkt (${error ?: "kein Fehlertext"})")
    }

    /** @return Anzahl der Einträge, die danach noch in der Queue stehen. */
    suspend fun drain(db: NutriDatabase): Int {
        val dao = db.syncQueueDao()
        val now = System.currentTimeMillis()
        val due = dao.due(now, DRAIN_LIMIT)
        if (due.isEmpty()) return dao.pendingCountOnce()

        for (item in due) {
            val entity = runCatching { SyncEntity.valueOf(item.entity) }.getOrNull()
            val operation = runCatching { SyncOperation.valueOf(item.operation) }.getOrNull()
            if (entity == null || operation == null) {
                // Unbekannter Typ (z. B. nach einem Umbau) – nicht endlos mitschleppen.
                dao.deleteById(item.id)
                continue
            }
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
        return dao.pendingCountOnce()
    }

    /** Backoffs verwerfen – für „jetzt erneut versuchen“ aus dem Sync-Chip. */
    suspend fun retryNow(db: NutriDatabase): Int {
        db.syncQueueDao().forceAllDue()
        return drain(db)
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
        }
        return SendResult.DONE
    }
}
