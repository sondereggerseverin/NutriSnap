package ch.nutrisnap.app.data.db.entity

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** Welche Tabelle eine ausstehende Cloud-Operation betrifft. */
enum class SyncEntity { DIARY, RECIPE, CUSTOM_FOOD, WEIGHT }

enum class SyncOperation { UPSERT, DELETE }

/**
 * Dauerhafte Outbox für Supabase-Pushes.
 *
 * Vorher galt ein Push nach vier Versuchen (zusammen ~2,4 s) als endgültig verloren –
 * bei Flugmodus oder abgelaufener Session war die Änderung nur lokal vorhanden, ohne
 * dass es jemand erfuhr. Geheilt wurde das erst beim nächsten App-Start, und zwar
 * indem stumpf *alle* Einträge neu gepusht wurden.
 *
 * Eine Zeile pro ausstehender Änderung, eindeutig über (entity, localId, operation):
 * mehrfaches Bearbeiten desselben Eintrags sammelt keine Duplikate an. Der tatsächliche
 * Datensatz wird erst beim Senden aus Room gelesen – gepusht wird also immer der
 * aktuelle Stand, nicht ein Schnappschuss vom Zeitpunkt des Fehlers.
 */
@Entity(
    tableName = "sync_queue",
    indices = [Index(value = ["entity", "localId", "operation"], unique = true)]
)
data class SyncQueueEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entity: String,
    val operation: String,
    /** Lokale ID als Text – Gewichtseinträge sind über ihr Datum identifiziert. */
    val localId: String,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Frühester nächster Versuch (epoch ms). 0 = sofort fällig. */
    val nextAttemptAt: Long = 0L
)

@Dao
interface SyncQueueDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: SyncQueueEntry)

    @Query("SELECT * FROM sync_queue WHERE nextAttemptAt <= :now ORDER BY createdAt LIMIT :limit")
    suspend fun due(now: Long, limit: Int): List<SyncQueueEntry>

    @Query("SELECT COUNT(*) FROM sync_queue")
    suspend fun pendingCountOnce(): Int

    @Query("DELETE FROM sync_queue WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sync_queue WHERE entity = :entity AND localId = :localId AND operation = :operation")
    suspend fun deleteFor(entity: String, localId: String, operation: String)

    /** Beim Löschen eines Datensatzes werden ältere Upserts dafür gegenstandslos. */
    @Query("DELETE FROM sync_queue WHERE entity = :entity AND localId = :localId AND operation = 'UPSERT'")
    suspend fun dropPendingUpserts(entity: String, localId: String)

    @Query("UPDATE sync_queue SET attempts = :attempts, lastError = :error, nextAttemptAt = :nextAttemptAt WHERE id = :id")
    suspend fun markFailed(id: Long, attempts: Int, error: String?, nextAttemptAt: Long)

    /** „Jetzt erneut versuchen“ aus dem Sync-Chip: alle Backoffs verwerfen. */
    @Query("UPDATE sync_queue SET nextAttemptAt = 0")
    suspend fun forceAllDue()
}
