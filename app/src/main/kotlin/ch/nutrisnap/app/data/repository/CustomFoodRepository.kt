package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.data.db.CustomFoodDao
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import ch.nutrisnap.app.data.model.CustomFoodItem
import ch.nutrisnap.app.data.supabase.SupabaseSync
import kotlinx.coroutines.flow.Flow

class CustomFoodRepository(private val dao: CustomFoodDao) {
    fun getAll(): Flow<List<CustomFoodItem>> = dao.getAll()
    fun search(query: String): Flow<List<CustomFoodItem>> = dao.search(query)
    suspend fun getById(id: Int): CustomFoodItem? = dao.getById(id)

    /** Neue Zeilen nimmt der nächste Voll-Sync mit; nur das Ersetzen muss sofort gemeldet werden. */
    suspend fun insert(item: CustomFoodItem): Long {
        val id = dao.insert(item)
        if (item.id != 0) push(item)
        return id
    }

    suspend fun update(item: CustomFoodItem) {
        dao.update(item)
        push(item)
    }

    /** Ohne Cloud-Löschung holte der nächste Pull das Lebensmittel wieder zurück. */
    suspend fun delete(item: CustomFoodItem) {
        dao.delete(item)
        pushSafely(SyncEntity.CUSTOM_FOOD, SyncOperation.DELETE, item.id.toString()) {
            SupabaseSync.deleteCustomFood(item.id)
        }
    }

    private fun push(item: CustomFoodItem) =
        pushSafely(SyncEntity.CUSTOM_FOOD, SyncOperation.UPSERT, item.id.toString()) {
            SupabaseSync.upsertCustomFood(item)
        }
}
