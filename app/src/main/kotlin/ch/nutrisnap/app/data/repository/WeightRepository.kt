package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.WeightEntry
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.supabase.SupabaseSync
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

class WeightRepository(db: NutriDatabase) {
    private val dao = db.weightDao()
    fun getAll(): Flow<List<WeightEntry>> = dao.getAll()

    /** Last [days] days, ascending by date */
    fun getRecent(days: Int = 7): Flow<List<WeightEntry>> =
        dao.getSince(LocalDate.now().minusDays((days - 1).toLong()).toString())

    suspend fun getLatest(): WeightEntry? = dao.getLatest()

    suspend fun getByDate(date: LocalDate): WeightEntry? = dao.getByDate(date.toString())

    suspend fun hasWeightForToday(): Boolean =
        getByDate(LocalDate.now()) != null

    suspend fun logWeight(date: LocalDate, kg: Float) {
        val entry = WeightEntry(dateStr = date.toString(), weightKg = kg)
        dao.upsert(entry)
        pushSafely(SyncEntity.WEIGHT, SyncOperation.UPSERT, entry.dateStr) { SupabaseSync.upsertWeight(entry) }
    }

    suspend fun delete(entry: WeightEntry) {
        dao.delete(entry)
        pushSafely(SyncEntity.WEIGHT, SyncOperation.DELETE, entry.dateStr) { SupabaseSync.deleteWeight(entry.dateStr) }
    }
}
