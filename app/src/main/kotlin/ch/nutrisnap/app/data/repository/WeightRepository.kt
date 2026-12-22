package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.WeightEntry
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.supabase.SupabaseSync
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.LocalDate

class WeightRepository(private val db: NutriDatabase) {
    private val dao = db.weightDao()
    fun getAll(): Flow<List<WeightEntry>> = dao.getAll()

    /** Last [days] days, ascending by date */
    fun getRecent(days: Int = 7): Flow<List<WeightEntry>> =
        dao.getSince(LocalDate.now().minusDays((days - 1).toLong()).toString())

    suspend fun getLatest(): WeightEntry? = dao.getLatest()

    suspend fun getByDate(date: LocalDate): WeightEntry? = dao.getByDate(date.toString())

    /** true, wenn heute schon gewogen wurde – von Hand oder über Health Connect (Waage). */
    suspend fun hasWeightForToday(): Boolean {
        val today = LocalDate.now()
        return getByDate(today) != null ||
            (db.healthConnectDao().getCacheForDateOnce(today)?.weightKg ?: 0.0) > 0.0
    }

    suspend fun logWeight(date: LocalDate, kg: Float) {
        val entry = WeightEntry(dateStr = date.toString(), weightKg = kg)
        dao.upsert(entry)
        pushSafely(SyncEntity.WEIGHT, SyncOperation.UPSERT, entry.dateStr) { SupabaseSync.upsertWeight(entry) }
        // Profilgewicht nachführen, sonst rechnet die Formel mit einem veralteten Wert.
        // Nur beim jüngsten Eintrag: Nachträge für früher dürfen es nicht zurückdrehen.
        if (kg > 0f && dao.getLatest()?.dateStr == entry.dateStr) {
            val profileRepo = UserProfileRepository(db)
            val profile = profileRepo.get().first()
            if (profile.weightKg != kg) profileRepo.update(profile.copy(weightKg = kg))
        }
    }

    suspend fun delete(entry: WeightEntry) {
        val wasLatest = dao.getLatest()?.dateStr == entry.dateStr
        dao.delete(entry)
        // Das Profil zeigt das Gewicht der letzten Wägung – nach dem Löschen also der vorherigen.
        if (wasLatest) dao.getLatest()?.let { previous ->
            val profileRepo = UserProfileRepository(db)
            val profile = profileRepo.get().first()
            if (previous.weightKg > 0f && profile.weightKg != previous.weightKg) {
                profileRepo.update(profile.copy(weightKg = previous.weightKg))
            }
        }
        pushSafely(SyncEntity.WEIGHT, SyncOperation.DELETE, entry.dateStr) { SupabaseSync.deleteWeight(entry.dateStr) }
    }
}
