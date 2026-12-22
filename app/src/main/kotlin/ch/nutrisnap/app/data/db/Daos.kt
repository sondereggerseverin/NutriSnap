package ch.nutrisnap.app.data.db

import androidx.room.*
import ch.nutrisnap.app.data.model.*
import kotlinx.coroutines.flow.Flow

// NOTE: FoodItemDao is defined in FoodItemDao.kt — do NOT redeclare it here.

@Dao
interface DiaryDao {
    @Query("SELECT * FROM diary_entries WHERE dateStr = :dateStr ORDER BY mealType, sortOrder, id")
    fun getEntriesForDate(dateStr: String): Flow<List<DiaryEntry>>

    @Query("SELECT * FROM diary_entries WHERE dateStr = :dateStr ORDER BY mealType, sortOrder, id")
    suspend fun getEntriesForDateOnce(dateStr: String): List<DiaryEntry>

    @Query("UPDATE diary_entries SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: Long, sortOrder: Int)

    // ── Aufräumen der Vorgeschichte ──────────────────────────────────────────
    // Der Yazio-Import lief mehrfach und hat jeden Tag erneut angelegt. Die Grenze
    // leitet sich aus den Daten ab: bis zum letzten Platzhalter-Eintrag reicht die
    // importierte Vorgeschichte, danach stammt alles aus der App selbst.

    /** Letztes Datum mit einem Platzhalter-Namen aus dem Import, sonst null. */
    @Query("SELECT MAX(dateStr) FROM diary_entries WHERE foodName IN ('product', 'recipe')")
    suspend fun lastImportPlaceholderDate(): String?

    @Query("SELECT COUNT(*) FROM diary_entries WHERE dateStr <= :upTo AND foodName IN ('product', 'recipe') AND calories <= 0")
    suspend fun countPlaceholderEntries(upTo: String): Int

    @Query("""
        SELECT COUNT(*) FROM diary_entries WHERE dateStr <= :upTo AND id NOT IN (
            SELECT MIN(id) FROM diary_entries WHERE dateStr <= :upTo
            GROUP BY dateStr, mealType, foodName, amountGrams, calories
        )
    """)
    suspend fun countDuplicateEntries(upTo: String): Int

    /** Alles, was das Aufräumen entfernt: überzählige Kopien und Platzhalter, jeder Eintrag einmal. */
    @Query("""
        SELECT id FROM diary_entries WHERE dateStr <= :upTo AND (
            (foodName IN ('product', 'recipe') AND calories <= 0)
            OR id NOT IN (
                SELECT MIN(id) FROM diary_entries WHERE dateStr <= :upTo
                GROUP BY dateStr, mealType, foodName, amountGrams, calories
            )
        )
    """)
    suspend fun removableImportIds(upTo: String): List<Long>

    /** Einträge mit absurder Kalorienzahl und ohne Mengenangabe – meist eine ganze
     *  Pfanne, die als eine Portion gebucht wurde. */
    @Query("SELECT * FROM diary_entries WHERE calories >= :minKcal AND amountGrams <= 0 ORDER BY calories DESC LIMIT :limit")
    suspend fun getImplausibleEntries(minKcal: Float, limit: Int): List<DiaryEntry>

    @Query("SELECT COUNT(*) FROM diary_entries WHERE calories >= :minKcal AND amountGrams <= 0")
    suspend fun countImplausibleEntries(minKcal: Float): Int

    /** Ältere Einträge ohne Foto: Bild vom verknüpften Rezept nachziehen (nur lokal, idempotent). */
    @Query("""
        UPDATE diary_entries
        SET snapshotImageUrl = (SELECT r.imageUrl FROM recipes r WHERE r.id = diary_entries.matchedRecipeId)
        WHERE (snapshotImageUrl IS NULL OR snapshotImageUrl = '')
          AND matchedRecipeId IS NOT NULL
          AND EXISTS (SELECT 1 FROM recipes r WHERE r.id = diary_entries.matchedRecipeId
                      AND r.imageUrl IS NOT NULL AND r.imageUrl != '')
    """)
    suspend fun backfillImagesFromRecipes(): Int

    /** Ältere Einträge ohne Foto: Produktbild des verknüpften Lebensmittels nachziehen. */
    @Query("""
        UPDATE diary_entries
        SET snapshotImageUrl = (SELECT f.imageUrl FROM food_items f WHERE f.id = diary_entries.foodItemId)
        WHERE (snapshotImageUrl IS NULL OR snapshotImageUrl = '')
          AND EXISTS (SELECT 1 FROM food_items f WHERE f.id = diary_entries.foodItemId
                      AND f.imageUrl IS NOT NULL AND f.imageUrl != '')
    """)
    suspend fun backfillImagesFromFoods(): Int

    @Query("""
        SELECT dateStr, 
               SUM(calories) as calories, 
               SUM(protein) as protein,
               SUM(carbs) as carbs,
               SUM(fat) as fat
        FROM diary_entries 
        WHERE dateStr >= :fromDate 
        GROUP BY dateStr 
        ORDER BY dateStr DESC
    """)
    fun getWeeklySummary(fromDate: String): Flow<List<DailySummary>>

    // Trotz des Namens von getWeeklySummary auch fuer Monats-/Kalenderansicht nutzbar,
    // aber ohne obere Grenze — bei alten Konten mit viel Historie unnoetig teuer.
    // Deshalb bounded Variante mit fromDate UND toDate fuer beliebige Zeitraeume.
    @Query("""
        SELECT dateStr, 
               SUM(calories) as calories, 
               SUM(protein) as protein,
               SUM(carbs) as carbs,
               SUM(fat) as fat
        FROM diary_entries 
        WHERE dateStr BETWEEN :fromDate AND :toDate
        GROUP BY dateStr 
        ORDER BY dateStr ASC
    """)
    fun getSummaryBetween(fromDate: String, toDate: String): Flow<List<DailySummary>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: DiaryEntry): Long

    @Update
    suspend fun update(entry: DiaryEntry)

    @Delete
    suspend fun delete(entry: DiaryEntry)

    @Query("SELECT SUM(calories) FROM diary_entries WHERE dateStr = :dateStr")
    suspend fun totalCaloriesForDate(dateStr: String): Float?

    @Query("SELECT EXISTS(SELECT 1 FROM diary_entries WHERE dateStr = :dateStr)")
    suspend fun hasEntriesForDate(dateStr: String): Boolean

    @Query("SELECT * FROM diary_entries ORDER BY dateStr, mealType")
    suspend fun getAllOnce(): List<DiaryEntry>

    /** Rohe (nicht aggregierte) Einträge ab [fromDate], u.a. für die Mustererkennung
     *  wiederkehrender Mahlzeiten (Feature 5), die pro Eintrag foodItemId/mealType braucht. */
    @Query("SELECT * FROM diary_entries WHERE dateStr >= :fromDate ORDER BY dateStr, mealType")
    suspend fun getEntriesSince(fromDate: String): List<DiaryEntry>

    @Query("SELECT * FROM diary_entries WHERE id = :id")
    suspend fun getById(id: Long): DiaryEntry?

    // ── Cloud-Abgleich ──
    // Listen von IDs höchstens in Blöcken von ein paar hundert, SQLite begrenzt die Parameterzahl.

    @Query("SELECT id FROM diary_entries")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT NOT EXISTS(SELECT 1 FROM diary_entries)")
    suspend fun isEmpty(): Boolean

    @Query("SELECT * FROM diary_entries WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<DiaryEntry>

    @Query("DELETE FROM diary_entries WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** Was hier schon liegt, bleibt unangetastet. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(entries: List<DiaryEntry>)
}

data class DailySummary(
    val dateStr: String,
    val calories: Float,
    val protein: Float,
    val carbs: Float,
    val fat: Float
)

@Dao
interface RecipeDao {

    /** Rezepte, die denselben Titel mehrfach tragen – bis auf das jeweils älteste und
     *  solche, die im Tagebuch verwendet werden. */
    @Query("""
        SELECT * FROM recipes WHERE id NOT IN (SELECT MIN(id) FROM recipes GROUP BY lower(trim(title)))
          AND id NOT IN (SELECT DISTINCT matchedRecipeId FROM diary_entries WHERE matchedRecipeId IS NOT NULL)
        ORDER BY lower(trim(title))
    """)
    suspend fun getRemovableDuplicateRecipes(): List<Recipe>

    @Query("SELECT * FROM recipes ORDER BY savedAt DESC")
    fun getAll(): Flow<List<Recipe>>

    @Query(
        """
        SELECT * FROM recipes WHERE
            title LIKE '%' || :query || '%'
            OR tags LIKE '%' || :query || '%'
            OR ingredients LIKE '%' || :query || '%'
            OR description LIKE '%' || :query || '%'
            OR mealCategory LIKE '%' || :query || '%'
        ORDER BY savedAt DESC
        """
    )
    fun search(query: String): Flow<List<Recipe>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recipe: Recipe): Long

    @Update
    suspend fun update(recipe: Recipe)

    @Delete
    suspend fun delete(recipe: Recipe)

    @Query("SELECT * FROM recipes WHERE id = :id")
    suspend fun getById(id: Long): Recipe?

    @Query("SELECT * FROM recipes ORDER BY savedAt DESC")
    suspend fun getAllOnce(): List<Recipe>

    @Query("SELECT id FROM recipes")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT * FROM recipes WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<Recipe>

    /** Exact sourceUrl lookup (Normalisierung erfolgt im Repository). */
    @Query("SELECT * FROM recipes WHERE sourceUrl = :url LIMIT 1")
    suspend fun findBySourceUrlExact(url: String): Recipe?
}

@Dao
interface RecipeComponentDao {
    @Query("SELECT * FROM recipe_components WHERE recipeId = :recipeId ORDER BY sortOrder ASC, id ASC")
    fun getForRecipe(recipeId: Long): Flow<List<RecipeComponent>>

    @Query("SELECT * FROM recipe_components WHERE recipeId = :recipeId ORDER BY sortOrder ASC, id ASC")
    suspend fun getForRecipeOnce(recipeId: Long): List<RecipeComponent>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(component: RecipeComponent): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(components: List<RecipeComponent>)

    @Update
    suspend fun update(component: RecipeComponent)

    @Delete
    suspend fun delete(component: RecipeComponent)

    @Query("DELETE FROM recipe_components WHERE recipeId = :recipeId")
    suspend fun deleteForRecipe(recipeId: Long)
}

@Dao
interface FrozenMealDao {
    @Query("SELECT * FROM frozen_meals WHERE quantity > 0 ORDER BY frozenAt DESC")
    fun getAllActive(): Flow<List<FrozenMeal>>

    @Query("SELECT * FROM frozen_meals ORDER BY frozenAt DESC")
    fun getAll(): Flow<List<FrozenMeal>>

    @Query("SELECT * FROM frozen_meals WHERE id = :id")
    suspend fun getById(id: Long): FrozenMeal?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(meal: FrozenMeal): Long

    @Update
    suspend fun update(meal: FrozenMeal)

    @Delete
    suspend fun delete(meal: FrozenMeal)

    @Query("UPDATE frozen_meals SET quantity = :quantity WHERE id = :id")
    suspend fun updateQuantity(id: Long, quantity: Int)
}

@Dao
interface WeightDao {
    @Query("SELECT * FROM weight_entries ORDER BY dateStr ASC")
    fun getAll(): Flow<List<WeightEntry>>

    @Query("SELECT * FROM weight_entries WHERE dateStr >= :fromDate ORDER BY dateStr ASC")
    fun getSince(fromDate: String): Flow<List<WeightEntry>>

    @Query("SELECT * FROM weight_entries ORDER BY dateStr DESC LIMIT 1")
    suspend fun getLatest(): WeightEntry?

    @Query("SELECT * FROM weight_entries WHERE dateStr = :dateStr LIMIT 1")
    suspend fun getByDate(dateStr: String): WeightEntry?

    @Query("SELECT * FROM weight_entries ORDER BY dateStr ASC")
    suspend fun getAllOnce(): List<WeightEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WeightEntry)

    @Delete
    suspend fun delete(entry: WeightEntry)
}

@Dao
interface ManualActivityDao {
    @Query("SELECT * FROM manual_activity WHERE dateStr = :dateStr LIMIT 1")
    fun getForDate(dateStr: String): Flow<ManualActivityEntry?>

    @Query("SELECT * FROM manual_activity WHERE dateStr >= :fromDate ORDER BY dateStr ASC")
    fun getSince(fromDate: String): Flow<List<ManualActivityEntry>>

    @Query("SELECT * FROM manual_activity WHERE dateStr >= :fromDate ORDER BY dateStr ASC")
    suspend fun getSinceOnce(fromDate: String): List<ManualActivityEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ManualActivityEntry)

    @Query("DELETE FROM manual_activity WHERE dateStr = :dateStr")
    suspend fun delete(dateStr: String)
}

@Dao
interface WaterDao {
    @Query("SELECT * FROM water_entries WHERE dateStr = :dateStr LIMIT 1")
    fun getForDate(dateStr: String): Flow<WaterEntry?>

    @Query("SELECT * FROM water_entries WHERE dateStr = :dateStr LIMIT 1")
    suspend fun getForDateOnce(dateStr: String): WaterEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WaterEntry)

    @Query("DELETE FROM water_entries WHERE dateStr = :dateStr")
    suspend fun delete(dateStr: String)
}

@Dao
interface FavoriteFoodDao {
    @Query("SELECT * FROM favorite_foods ORDER BY addedAt DESC")
    fun getAll(): Flow<List<FavoriteFoodEntity>>

    @Query("SELECT * FROM favorite_foods WHERE foodKey = :key LIMIT 1")
    suspend fun getByKey(key: String): FavoriteFoodEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_foods WHERE foodKey = :key)")
    fun isFavoriteFlow(key: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: FavoriteFoodEntity)

    @Query("DELETE FROM favorite_foods WHERE foodKey = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface InventoryDao {
    @Query("SELECT * FROM inventory_items ORDER BY name COLLATE NOCASE ASC")
    fun getAll(): Flow<List<InventoryItem>>

    @Query("SELECT * FROM inventory_items ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllOnce(): List<InventoryItem>

    @Query("SELECT * FROM inventory_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): InventoryItem?

    @Query("SELECT * FROM inventory_items WHERE barcode = :barcode LIMIT 1")
    suspend fun getByBarcode(barcode: String): InventoryItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: InventoryItem): Long

    @Delete
    suspend fun delete(item: InventoryItem)

    @Query("DELETE FROM inventory_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE inventory_items SET quantity = :quantity, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateQuantity(id: Long, quantity: Float, updatedAt: Long = System.currentTimeMillis())
}
