package ch.nutrisnap.app.data.db

import androidx.room.*
import ch.nutrisnap.app.data.model.FoodItem
import kotlinx.coroutines.flow.Flow

/**
 * Primary FoodItem DAO — single source of truth.
 *
 * Combines the original simple API (search, getAllCustom, insert, delete, getById)
 * with the extended API (searchFoods, searchByBarcode, getRecentFoods,
 * getFrequentFoods, incrementUsage, insertAll).
 */
@Dao
interface FoodItemDao {

    // ── Basic search (LIKE, Fallback / kurze Queries) ─────────────────────────
    @Query("SELECT * FROM food_items WHERE ${SearchSql.NORM_NAME} LIKE '%' || ${SearchSql.NORM_QUERY} || '%' OR ${SearchSql.NORM_BRAND} LIKE '%' || ${SearchSql.NORM_QUERY} || '%' ORDER BY timesUsed DESC LIMIT 50")
    suspend fun search(query: String): List<FoodItem>

    // ── FTS-Suche (schnell bei grosser food_items-Tabelle) ───────────────────
    @Query("""
        SELECT fi.* FROM food_items_fts
        JOIN food_items fi ON fi.id = food_items_fts.rowid
        WHERE food_items_fts MATCH :ftsQuery
        ORDER BY fi.timesUsed DESC
        LIMIT 50
    """)
    suspend fun searchFts(ftsQuery: String): List<FoodItem>

    // ── Normalisierter Suchindex (FoodSearchIndex) – Tabelle ist Room unbekannt → RawQuery ──
    @RawQuery
    suspend fun rawFoodQuery(query: androidx.sqlite.db.SupportSQLiteQuery): List<FoodItem>

    // ── Extended search (used by FoodSearchRepository) ────────────────────────
    @Query("SELECT * FROM food_items WHERE ${SearchSql.NORM_NAME} LIKE '%' || ${SearchSql.NORM_QUERY} || '%' ORDER BY timesUsed DESC LIMIT 50")
    suspend fun searchFoods(query: String): List<FoodItem>

    // ── Katalog-Import (Dedup-Schlüssel vorab laden statt 60k Einzelabfragen) ──
    @Query("SELECT barcode FROM food_items WHERE barcode IS NOT NULL AND barcode != ''")
    suspend fun getAllBarcodes(): List<String>

    @Query("SELECT lower(name) || '|' || lower(COALESCE(brand, '')) FROM food_items")
    suspend fun getAllNameBrandKeys(): List<String>

    // ── Barcode lookup ────────────────────────────────────────────────────────
    @Query("SELECT * FROM food_items WHERE barcode = :barcode LIMIT 1")
    suspend fun searchByBarcode(barcode: String): FoodItem?

    // ── Custom foods (source = MANUAL) ────────────────────────────────────────
    @Query("SELECT * FROM food_items WHERE source = 'MANUAL' ORDER BY name")
    fun getAllCustom(): Flow<List<FoodItem>>

    // ── Recently used (joined via diary_entries on dateStr) ───────────────────
    @Query("""
        SELECT fi.* FROM food_items fi
        INNER JOIN diary_entries de ON fi.id = de.foodItemId
        GROUP BY fi.id
        ORDER BY MAX(de.dateStr) DESC
        LIMIT 20
    """)
    fun getRecentFoods(): Flow<List<FoodItem>>

    // ── Frequently used ───────────────────────────────────────────────────────
    @Query("""
        SELECT fi.* FROM food_items fi
        INNER JOIN diary_entries de ON fi.id = de.foodItemId
        GROUP BY fi.id
        ORDER BY COUNT(de.id) DESC
        LIMIT 10
    """)
    fun getFrequentFoods(): Flow<List<FoodItem>>

    /** Snapshot-Variante für einmalige Rankings (z. B. Rest-Makro-Vorschläge). */
    @Query("""
        SELECT fi.* FROM food_items fi
        INNER JOIN diary_entries de ON fi.id = de.foodItemId
        GROUP BY fi.id
        ORDER BY COUNT(de.id) DESC
        LIMIT :limit
    """)
    suspend fun getFrequentFoodsOnce(limit: Int = 15): List<FoodItem>

    // ── Single item by id ─────────────────────────────────────────────────────
    @Query("SELECT * FROM food_items WHERE id = :id")
    suspend fun getById(id: Int): FoodItem?

    @Query("SELECT * FROM food_items ORDER BY id DESC LIMIT 1")
    suspend fun getLastInserted(): FoodItem?

    // ── Writes ────────────────────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(foodItem: FoodItem): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(foods: List<FoodItem>)

    @Update
    suspend fun update(foodItem: FoodItem)

    @Delete
    suspend fun delete(foodItem: FoodItem)

    // ── Usage counter ─────────────────────────────────────────────────────────
    @Query("UPDATE food_items SET timesUsed = timesUsed + 1 WHERE id = :id")
    suspend fun incrementUsage(id: Int)

    /**
     * Produkte mit Strichcode, die im Tagebuch vorkommen, aber noch kein Bild haben.
     * Grundlage für das Nachladen fehlender Produktfotos – zuletzt getrackte zuerst,
     * damit der sichtbare Teil des Tagebuchs zuerst Bilder bekommt.
     */
    @Query("""
        SELECT fi.* FROM food_items fi
        INNER JOIN diary_entries de ON fi.id = de.foodItemId
        WHERE (fi.imageUrl IS NULL OR fi.imageUrl = '')
          AND fi.barcode IS NOT NULL AND fi.barcode != ''
        GROUP BY fi.id
        ORDER BY MAX(de.dateStr) DESC
        LIMIT :limit
    """)
    suspend fun getTrackedFoodsMissingImage(limit: Int): List<FoodItem>
}
