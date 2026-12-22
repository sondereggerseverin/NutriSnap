package ch.nutrisnap.app.data.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import ch.nutrisnap.app.data.model.*
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.UserProfile

@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val id: Int = 1,
    val weightKg: Float = 0f,
    val heightCm: Int = 0,
    val ageYears: Int = 0,
    val dailyCalorieGoal: Int = 2000,
    val proteinGoalG: Float = 120f,
    val carbsGoalG: Float = 220f,
    val fatGoalG: Float = 65f,
    val activityFactor: Float = 1.55f,
    @ColumnInfo(defaultValue = "'UNSPECIFIED'") val sex: String = "UNSPECIFIED",
    @ColumnInfo(defaultValue = "") val applianceModel: String = "",
    // Feature 3 (Ziel-Prognose): alle drei optional, solange kein Zielgewicht in den
    // Settings gesetzt ist, liefert GoalPrognosisCalculator bewusst keine Prognose.
    @ColumnInfo(defaultValue = "NULL") val targetWeightKg: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val weeklyTargetLossKg: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val lastPrognosisDateStr: String? = null,
    /** Geburtsdatum (yyyy-MM-dd); gesetzt, altert das Alter von selbst mit. */
    @ColumnInfo(defaultValue = "NULL") val birthDateStr: String? = null,
    /** Ziel-Art; bestimmt, ob das Tagesziel ein Defizit oder einen Aufschlag bekommt. */
    @ColumnInfo(defaultValue = "'MAINTAIN'") val fitnessGoal: String = "MAINTAIN",
    @ColumnInfo(defaultValue = "NULL") val bodyFatPercent: Float? = null,
    @ColumnInfo(defaultValue = "30") val fiberGoalG: Float = 30f,
    @ColumnInfo(defaultValue = "0") val calorieGoalFixed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val proteinGoalFixed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val fatGoalFixed: Boolean = false
)

fun UserProfileEntity.toDomain() = UserProfile(
    weightKg = weightKg, heightCm = heightCm, ageYears = ageYears,
    dailyCalorieGoal = dailyCalorieGoal, proteinGoalG = proteinGoalG,
    carbsGoalG = carbsGoalG, fatGoalG = fatGoalG, activityFactor = activityFactor,
    sex = runCatching { Sex.valueOf(sex) }.getOrDefault(Sex.UNSPECIFIED),
    applianceModel = applianceModel,
    targetWeightKg = targetWeightKg, weeklyTargetLossKg = weeklyTargetLossKg,
    lastPrognosisDateStr = lastPrognosisDateStr,
    birthDateStr = birthDateStr,
    fitnessGoal = runCatching { ch.nutrisnap.app.data.repository.FitnessGoal.valueOf(fitnessGoal) }
        .getOrDefault(ch.nutrisnap.app.data.repository.FitnessGoal.MAINTAIN),
    bodyFatPercent = bodyFatPercent, fiberGoalG = fiberGoalG,
    calorieGoalFixed = calorieGoalFixed, proteinGoalFixed = proteinGoalFixed, fatGoalFixed = fatGoalFixed
)

fun UserProfile.toEntity() = UserProfileEntity(
    weightKg = weightKg, heightCm = heightCm, ageYears = ageYears,
    dailyCalorieGoal = dailyCalorieGoal, proteinGoalG = proteinGoalG,
    carbsGoalG = carbsGoalG, fatGoalG = fatGoalG, activityFactor = activityFactor,
    sex = sex.name, applianceModel = applianceModel,
    targetWeightKg = targetWeightKg, weeklyTargetLossKg = weeklyTargetLossKg,
    lastPrognosisDateStr = lastPrognosisDateStr,
    birthDateStr = birthDateStr,
    fitnessGoal = fitnessGoal.name,
    bodyFatPercent = bodyFatPercent, fiberGoalG = fiberGoalG,
    calorieGoalFixed = calorieGoalFixed, proteinGoalFixed = proteinGoalFixed, fatGoalFixed = fatGoalFixed
)

@Dao
interface UserProfileDao {
    @Query("SELECT * FROM user_profile WHERE id = 1") suspend fun get(): UserProfileEntity?
    @Query("SELECT * FROM user_profile WHERE id = 1") fun observe(): kotlinx.coroutines.flow.Flow<UserProfileEntity?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(profile: UserProfileEntity)
}

@Database(
    entities = [
        FoodItem::class,
        FoodItemFts::class,
        DiaryEntry::class,
        Recipe::class,
        UserProfileEntity::class,
        WeightEntry::class,
        FavoriteFoodEntity::class,
        RecipeCollection::class,
        HealthConnectCache::class,
        IngredientMatch::class,
        // Phase 1 new entities:
        CustomFoodItem::class,
        MealTemplate::class,
        MealTemplateItem::class,
        GeneratedRecipeEntity::class,
        ShoppingListItem::class,
        // Neue Entities (9-Feature-Patch):
        ch.nutrisnap.app.data.db.entity.GlobalIngredientMatch::class,       // Feature 2
        ch.nutrisnap.app.data.db.entity.FoodUsageContext::class,            // Feature 7
        ch.nutrisnap.app.data.db.entity.DetectedMealPatternEntity::class,   // Feature 5
        ManualActivityEntry::class,
        WaterEntry::class,
        Supplement::class,
        RecipeComponent::class,
        FrozenMeal::class,
        InventoryItem::class,
        ch.nutrisnap.app.data.db.entity.SyncQueueEntry::class
    ],
    version = 50,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class NutriDatabase : RoomDatabase() {
    abstract fun foodItemDao(): FoodItemDao
    abstract fun diaryDao(): DiaryDao
    abstract fun recipeDao(): RecipeDao
    abstract fun recipeComponentDao(): RecipeComponentDao
    abstract fun frozenMealDao(): FrozenMealDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun weightDao(): WeightDao
    abstract fun favoriteFoodDao(): FavoriteFoodDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun recipeCollectionDao(): RecipeCollectionDao
    abstract fun healthConnectDao(): HealthConnectDao
    abstract fun ingredientMatchDao(): IngredientMatchDao
    abstract fun customFoodDao(): CustomFoodDao
    abstract fun mealTemplateDao(): MealTemplateDao
    abstract fun generatedRecipeDao(): GeneratedRecipeDao
    abstract fun shoppingListDao(): ShoppingListDao
    abstract fun globalIngredientMatchDao(): GlobalIngredientMatchDao
    abstract fun foodUsageContextDao(): FoodUsageContextDao
    abstract fun detectedMealPatternDao(): DetectedMealPatternDao
    abstract fun manualActivityDao(): ManualActivityDao
    abstract fun waterDao(): WaterDao
    abstract fun supplementDao(): SupplementDao
    abstract fun syncQueueDao(): ch.nutrisnap.app.data.db.entity.SyncQueueDao

    companion object {
        @Volatile private var INSTANCE: NutriDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS user_profile (id INTEGER NOT NULL PRIMARY KEY, weightKg REAL NOT NULL DEFAULT 0, heightCm INTEGER NOT NULL DEFAULT 0, ageYears INTEGER NOT NULL DEFAULT 0, dailyCalorieGoal INTEGER NOT NULL DEFAULT 2000, proteinGoalG REAL NOT NULL DEFAULT 120, activityFactor REAL NOT NULL DEFAULT 1.55)")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN carbsGoalG REAL NOT NULL DEFAULT 220")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN fatGoalG REAL NOT NULL DEFAULT 65")
                db.execSQL("""CREATE TABLE IF NOT EXISTS weight_entries (dateStr TEXT NOT NULL PRIMARY KEY, weightKg REAL NOT NULL)""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS favorite_foods (foodKey TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, brand TEXT, caloriesPer100g REAL NOT NULL, proteinPer100g REAL NOT NULL, carbsPer100g REAL NOT NULL, fatPer100g REAL NOT NULL, fiberPer100g REAL NOT NULL DEFAULT 0, addedAt INTEGER NOT NULL)""")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS food_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, brand TEXT, barcode TEXT, calories REAL NOT NULL, protein REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL, servingSize REAL NOT NULL DEFAULT 100, servingUnit TEXT NOT NULL DEFAULT 'g', fiber REAL, sugar REAL, saturatedFat REAL, sodium REAL, potassium REAL, calcium REAL, iron REAL, vitaminC REAL, vitaminD REAL, vitaminB12 REAL, source TEXT NOT NULL DEFAULT 'MANUAL', completenessScore INTEGER NOT NULL DEFAULT 0, timesUsed INTEGER NOT NULL DEFAULT 0)""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS water_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, date TEXT NOT NULL, amountMl INTEGER NOT NULL, timestamp TEXT NOT NULL)""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS fasting_sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startTime TEXT NOT NULL, endTime TEXT, goalHours INTEGER NOT NULL DEFAULT 16, isCompleted INTEGER NOT NULL DEFAULT 0)""")
            }
        }
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS recipe_collections (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, emoji TEXT NOT NULL DEFAULT '📁', createdAt INTEGER NOT NULL DEFAULT 0)""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS health_connect_cache (date TEXT NOT NULL PRIMARY KEY, steps INTEGER NOT NULL DEFAULT 0, activeCaloriesKcal REAL NOT NULL DEFAULT 0.0, weightKg REAL, sleepMinutes INTEGER NOT NULL DEFAULT 0, avgHeartRateBpm INTEGER, lastUpdated INTEGER NOT NULL DEFAULT 0)""")
            }
        }
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS ingredient_matches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, recipeId INTEGER NOT NULL, ingredientRaw TEXT NOT NULL, ingredientName TEXT NOT NULL, amountGrams REAL NOT NULL DEFAULT 0.0, matchedFoodItemId INTEGER, matchedFoodName TEXT, matchedCalories REAL, matchedProtein REAL, matchedCarbs REAL, matchedFat REAL, matchSource TEXT NOT NULL DEFAULT 'UNMATCHED')""")
            }
        }
        // Phase 1: Custom Foods + Meal Templates
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS custom_foods (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        calories REAL NOT NULL,
                        protein REAL NOT NULL,
                        carbs REAL NOT NULL,
                        fat REAL NOT NULL,
                        fiber REAL NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL DEFAULT 0,
                        userId TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS meal_templates (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        mealType TEXT NOT NULL DEFAULT 'LUNCH',
                        createdAt INTEGER NOT NULL DEFAULT 0,
                        userId TEXT NOT NULL DEFAULT ''
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS meal_template_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        templateId INTEGER NOT NULL,
                        foodName TEXT NOT NULL,
                        calories REAL NOT NULL,
                        protein REAL NOT NULL,
                        carbs REAL NOT NULL,
                        fat REAL NOT NULL,
                        quantityGrams REAL NOT NULL,
                        FOREIGN KEY(templateId) REFERENCES meal_templates(id) ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }
        // Phase 2: KI-Rezeptgenerator history
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS generated_recipes (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        description TEXT NOT NULL DEFAULT '',
                        ingredients TEXT NOT NULL DEFAULT '',
                        steps TEXT NOT NULL DEFAULT '',
                        servings INTEGER NOT NULL DEFAULT 2,
                        prepTimeMinutes INTEGER NOT NULL DEFAULT 30,
                        calories INTEGER NOT NULL DEFAULT 0,
                        protein REAL NOT NULL DEFAULT 0,
                        carbs REAL NOT NULL DEFAULT 0,
                        fat REAL NOT NULL DEFAULT 0,
                        generatedAt INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        // Phase 3: activeCaloriesKcal nullable machen (null = "Health Connect hat
        // noch keine Daten", statt es mit 0.0 = "wirklich 0 kcal" zu verwechseln).
        // SQLite kennt kein ALTER COLUMN -> Tabelle neu anlegen + Daten kopieren.
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS health_connect_cache_new (
                        date TEXT NOT NULL PRIMARY KEY,
                        steps INTEGER NOT NULL DEFAULT 0,
                        activeCaloriesKcal REAL,
                        weightKg REAL,
                        sleepMinutes INTEGER NOT NULL DEFAULT 0,
                        avgHeartRateBpm INTEGER,
                        lastUpdated INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO health_connect_cache_new
                    SELECT date, steps, activeCaloriesKcal, weightKg, sleepMinutes, avgHeartRateBpm, lastUpdated
                    FROM health_connect_cache
                """.trimIndent())
                db.execSQL("DROP TABLE health_connect_cache")
                db.execSQL("ALTER TABLE health_connect_cache_new RENAME TO health_connect_cache")
            }
        }

        // Phase 4: Geschlecht am Profil - Mifflin-St-Jeor BMR braucht den
        // geschlechtsabhaengigen Term (+5 Maenner / -161 Frauen), der vorher komplett
        // fehlte. Bestehende Profile bekommen 'UNSPECIFIED' (neutraler Mittelwert -78).
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN sex TEXT NOT NULL DEFAULT 'UNSPECIFIED'")
            }
        }

        // Phase 5: Geräteprofil (Backofen/Kombi-Dampfgarer-Modell) fürs Rezept-Feature -
        // Grundlage, um Rezepte/Backprogramme direkt aufs vorhandene Gerät zuzuschneiden.
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN applianceModel TEXT NOT NULL DEFAULT ''")
            }
        }

        // Phase 6: manuelle Reihenfolge der Diary-Einträge (Drag-Handle-Reorder).
        // sortOrder = 0 fuer Bestandsdaten -> stabiler Fallback auf Einfuegereihenfolge (id).
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Phase 7: voller Mikronaehrstoff-Ausbau (Yazio-Parität) - Vitamine,
        // Mineralstoffe und Spurenelemente pro 100g an food_items.
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val newColumns = listOf(
                    "monoFat", "polyFat", "transFat", "salt", "alcohol", "cholesterol", "water",
                    "vitaminA", "vitaminB1", "vitaminB2", "vitaminB3", "vitaminB5", "vitaminB6",
                    "vitaminB7", "vitaminB11", "vitaminE", "vitaminK",
                    "magnesium", "zinc", "phosphorus", "copper", "manganese", "fluoride", "iodine",
                    "selenium", "chromium", "molybdenum", "chloride", "choline",
                    "arsenic", "boron", "cobalt", "rubidium", "silicon", "sulfur", "tin", "vanadium"
                )
                newColumns.forEach { col ->
                    db.execSQL("ALTER TABLE food_items ADD COLUMN $col REAL")
                }
            }
        }

        // Phase 8: Wassertracking und Fasten entfernt - zugehoerige Tabellen
        // werden verworfen statt still stehenzubleiben.
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS water_entries")
                db.execSQL("DROP TABLE IF EXISTS fasting_sessions")
            }
        }

        // Phase 9: Einkaufsliste-Feature
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS shopping_list_items (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                        "name TEXT NOT NULL, " +
                        "amount REAL, " +
                        "unit TEXT, " +
                        "checked INTEGER NOT NULL DEFAULT 0, " +
                        "recipeTitle TEXT, " +
                        "createdAt INTEGER NOT NULL DEFAULT 0)"
                )
            }
        }

        // Ballaststoff-Tracking: fiber-Spalte auf Tagebuch-Eintraegen
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN fiber REAL NOT NULL DEFAULT 0")
            }
        }

        // Phase 10: erweiterte Nährwert-Aufschlüsselung (Ballaststoffe/Zucker/
        // gesättigte Fettsäuren/Salz/Natrium) auf diary_entries und recipes,
        // damit Detailseite und Tagebuch dieselbe Tiefe wie Yazio zeigen können.
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN sugar REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN saturatedFat REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN salt REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN sodium REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recipes ADD COLUMN sugarPerServing REAL")
                db.execSQL("ALTER TABLE recipes ADD COLUMN saturatedFatPerServing REAL")
                db.execSQL("ALTER TABLE recipes ADD COLUMN saltPerServing REAL")
                db.execSQL("ALTER TABLE recipes ADD COLUMN sodiumPerServing REAL")
            }
        }

        // Portionsanzeige-Fix: recipeGrams speichert die vom Nutzer eingegebene
        // Gramm-Menge bei Rezept-Einträgen, damit das Tagebuch "180 g" statt einer
        // irreführenden Portionszahl anzeigen kann, wenn in Gramm erfasst wurde.
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN recipeGrams REAL")
            }
        }

        // Phase 11: direkte Makro-Korrektur ohne Zutaten-Umweg - globaler Override
        // der Endsumme (Kalorien/Protein/Kohlenhydrate/Fett/Ballaststoffe) je Eintrag,
        // unabhaengig von der bestehenden Zutaten-Korrektur.
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN isGloballyOverridden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN originalCalories REAL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN originalProtein REAL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN originalCarbs REAL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN originalFat REAL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN originalFiber REAL")
            }
        }

        // Phase 12: Naehrwertdaten-Qualitaet - calories/protein/carbs/fat auf food_items
        // werden nullable (fehlender Wert von OFF/BLV/USDA/Nutritionix ist "unbekannt",
        // nicht "0"). SQLite kennt kein ALTER COLUMN -> Tabelle neu anlegen + Daten kopieren
        // (gleiches Muster wie MIGRATION_8_9). Zusaetzlich: addedSugars-Spalte fuer
        // zugesetzten Zucker (aktuell nur zuverlaessig von USDA FDC geliefert).
        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS food_items_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        brand TEXT,
                        barcode TEXT,
                        calories REAL,
                        protein REAL,
                        carbs REAL,
                        fat REAL,
                        servingSize REAL NOT NULL DEFAULT 100,
                        servingUnit TEXT NOT NULL DEFAULT 'g',
                        fiber REAL,
                        sugar REAL,
                        addedSugars REAL,
                        saturatedFat REAL,
                        monoFat REAL,
                        polyFat REAL,
                        transFat REAL,
                        salt REAL,
                        sodium REAL,
                        alcohol REAL,
                        cholesterol REAL,
                        water REAL,
                        vitaminA REAL,
                        vitaminB1 REAL,
                        vitaminB2 REAL,
                        vitaminB3 REAL,
                        vitaminB5 REAL,
                        vitaminB6 REAL,
                        vitaminB7 REAL,
                        vitaminB11 REAL,
                        vitaminB12 REAL,
                        vitaminC REAL,
                        vitaminD REAL,
                        vitaminE REAL,
                        vitaminK REAL,
                        potassium REAL,
                        calcium REAL,
                        iron REAL,
                        magnesium REAL,
                        zinc REAL,
                        phosphorus REAL,
                        copper REAL,
                        manganese REAL,
                        fluoride REAL,
                        iodine REAL,
                        selenium REAL,
                        chromium REAL,
                        molybdenum REAL,
                        chloride REAL,
                        choline REAL,
                        arsenic REAL,
                        boron REAL,
                        cobalt REAL,
                        rubidium REAL,
                        silicon REAL,
                        sulfur REAL,
                        tin REAL,
                        vanadium REAL,
                        source TEXT NOT NULL DEFAULT 'MANUAL',
                        completenessScore INTEGER NOT NULL DEFAULT 0,
                        timesUsed INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO food_items_new
                    SELECT id, name, brand, barcode, calories, protein, carbs, fat,
                        servingSize, servingUnit, fiber, sugar, NULL, saturatedFat,
                        monoFat, polyFat, transFat, salt, sodium, alcohol, cholesterol, water,
                        vitaminA, vitaminB1, vitaminB2, vitaminB3, vitaminB5, vitaminB6,
                        vitaminB7, vitaminB11, vitaminB12, vitaminC, vitaminD, vitaminE, vitaminK,
                        potassium, calcium, iron, magnesium, zinc, phosphorus, copper, manganese,
                        fluoride, iodine, selenium, chromium, molybdenum, chloride, choline,
                        arsenic, boron, cobalt, rubidium, silicon, sulfur, tin, vanadium,
                        source, completenessScore, timesUsed
                    FROM food_items
                """.trimIndent())
                db.execSQL("DROP TABLE food_items")
                db.execSQL("ALTER TABLE food_items_new RENAME TO food_items")

                // favorite_foods: gleiche Nullable-Korrektur fuer konsistente Semantik
                // ueber Favoriten hinweg (kann Werte aus einem FoodItem mit Luecken uebernehmen).
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS favorite_foods_new (
                        foodKey TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        brand TEXT,
                        caloriesPer100g REAL,
                        proteinPer100g REAL,
                        carbsPer100g REAL,
                        fatPer100g REAL,
                        fiberPer100g REAL,
                        addedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO favorite_foods_new
                    SELECT foodKey, name, brand, caloriesPer100g, proteinPer100g, carbsPer100g,
                        fatPer100g, fiberPer100g, addedAt
                    FROM favorite_foods
                """.trimIndent())
                db.execSQL("DROP TABLE favorite_foods")
                db.execSQL("ALTER TABLE favorite_foods_new RENAME TO favorite_foods")
            }
        }

        // Phase: vollständiger Yazio-Import. custom_foods bekommt sugar/salt (bisher aus
        // yazio_foods.json verworfen) und eine source-Spalte zur Herkunftskennzeichnung.
        // diary_entries bekommt matchedCustomFoodId/matchedRecipeId, damit importierte
        // Tagebuch-Zeilen mit bereits importierten Foods/Rezepten verknüpft werden können.
        private val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE custom_foods ADD COLUMN sugar REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE custom_foods ADD COLUMN salt REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE custom_foods ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN matchedCustomFoodId INTEGER")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN matchedRecipeId INTEGER")
            }
        }

        // 9-Feature-Patch: neue Tabellen für Feature 2 (globales Zutaten-Wörterbuch),
        // Feature 7 (tageszeit-bewusstes Favoriten-Ranking), Feature 5 (automatisch
        // erkannte wiederkehrende Mahlzeiten) sowie neue optionale Spalten auf user_profile
        // für Feature 3 (Ziel-Prognose).
        private val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS global_ingredient_matches (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        normalizedName TEXT NOT NULL,
                        originalName TEXT NOT NULL,
                        offProductId TEXT NOT NULL,
                        offProductName TEXT NOT NULL,
                        kcalPer100g REAL NOT NULL,
                        proteinPer100g REAL NOT NULL,
                        carbsPer100g REAL NOT NULL,
                        fatPer100g REAL NOT NULL,
                        matchConfidence REAL NOT NULL DEFAULT 1.0,
                        usageCount INTEGER NOT NULL DEFAULT 1,
                        lastUsedAt INTEGER NOT NULL,
                        isVerifiedByUser INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_global_ingredient_matches_normalizedName ON global_ingredient_matches(normalizedName)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS food_usage_context (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        foodId TEXT NOT NULL,
                        foodName TEXT NOT NULL,
                        hourBucket INTEGER NOT NULL,
                        dayOfWeek INTEGER NOT NULL,
                        usageCount INTEGER NOT NULL DEFAULT 1,
                        lastUsedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_food_usage_context_foodId_hourBucket_dayOfWeek ON food_usage_context(foodId, hourBucket, dayOfWeek)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS detected_meal_patterns (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        fingerprint TEXT NOT NULL,
                        label TEXT NOT NULL,
                        mealType TEXT NOT NULL,
                        foodItemIds TEXT NOT NULL,
                        avgKcal REAL NOT NULL,
                        occurrences INTEGER NOT NULL,
                        lastSeenAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_detected_meal_patterns_fingerprint ON detected_meal_patterns(fingerprint)")

                db.execSQL("ALTER TABLE user_profile ADD COLUMN targetWeightKg REAL")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN weeklyTargetLossKg REAL")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN lastPrognosisDateStr TEXT")
            }
        }

        private val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipes ADD COLUMN totalIngredientWeightG REAL")
                db.execSQL("ALTER TABLE recipes ADD COLUMN cookedWeightG REAL")
            }
        }

        private val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS manual_activity (
                        dateStr TEXT NOT NULL PRIMARY KEY,
                        activeCaloriesKcal REAL NOT NULL
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS supplements (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        brand TEXT NOT NULL DEFAULT '',
                        category TEXT NOT NULL DEFAULT 'SONSTIGES',
                        activeIngredients TEXT NOT NULL DEFAULT '',
                        servingSize TEXT NOT NULL DEFAULT '',
                        effects TEXT NOT NULL DEFAULT '',
                        pros TEXT NOT NULL DEFAULT '',
                        cons TEXT NOT NULL DEFAULT '',
                        dosageRecommendation TEXT NOT NULL DEFAULT '',
                        warnings TEXT NOT NULL DEFAULT '',
                        expiryDateStr TEXT,
                        status TEXT NOT NULL DEFAULT 'AKTIV',
                        conflictGroup TEXT NOT NULL DEFAULT 'NONE',
                        preferredTiming TEXT NOT NULL DEFAULT 'MORGENS',
                        requiresMedicalConfirmation INTEGER NOT NULL DEFAULT 0,
                        isSeedData INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipes ADD COLUMN mealCategory TEXT NOT NULL DEFAULT ''")
            }
        }

        // Multi-Komponenten-Rezepte: Beilage und Sauce/Fleisch getrennt speichern
        // und beim Tracken unabhängig abwiegen (oder per Knopf gleichmässig aufteilen).
        private val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS recipe_components (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        recipeId INTEGER NOT NULL,
                        name TEXT NOT NULL,
                        cookedWeightG REAL NOT NULL,
                        totalCalories REAL NOT NULL,
                        proteinG REAL NOT NULL DEFAULT 0,
                        carbsG REAL NOT NULL DEFAULT 0,
                        fatG REAL NOT NULL DEFAULT 0,
                        fiberG REAL NOT NULL DEFAULT 0,
                        sortOrder INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(recipeId) REFERENCES recipes(id) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_recipe_components_recipeId ON recipe_components(recipeId)"
                )
            }
        }

        // Gefrierschrank: eingefrorene Menüs mit Portions-Snapshot und Anzahl.
        private val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS frozen_meals (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        recipeId INTEGER,
                        name TEXT NOT NULL,
                        quantity INTEGER NOT NULL DEFAULT 1,
                        frozenAt INTEGER NOT NULL,
                        notes TEXT NOT NULL DEFAULT '',
                        portionJson TEXT NOT NULL DEFAULT '[]'
                    )
                    """.trimIndent()
                )
            }
        }

        // Zutaten-Match: Beilage/Sauce-Zuordnung aus Verify-Sheet
        private val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE ingredient_matches ADD COLUMN componentGroup TEXT DEFAULT NULL"
                )
            }
        }

        // Custom-Foods: Nutzer-Verifizierung (Yazio-Import / manuell / Label-Scan)
        private val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE custom_foods ADD COLUMN verified INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // Diary-Snapshot: Brand/Barcode/pro-100g zum Log-Zeitpunkt (Historie stabil)
        private val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotBrand TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotBarcode TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotCaloriesPer100g REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotProteinPer100g REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotCarbsPer100g REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotFatPer100g REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotSource TEXT DEFAULT NULL")
            }
        }

        // IngredientMatch: manuelle Overrides persistent (amount/fiber/deleted)
        private val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ingredient_matches ADD COLUMN manualAmountG REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE ingredient_matches ADD COLUMN manualFiberG REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE ingredient_matches ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Performance-Indizes für Tagebuch-, Food- und Custom-Food-Queries

        /** FTS5-Volltextindex über food_items (name, brand) – spürbar schnellere lokale Suche. */
        private val MIGRATION_33_34 = object : Migration(33, 34) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Room @Fts4(contentEntity=FoodItem) erwartet FTS4 mit content=food_items
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `food_items_fts` USING FTS4(" +
                        "`name` TEXT, `brand` TEXT, content=`food_items`)"
                )
                // External-Content: Änderungen an food_items in den Index spiegeln
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_food_items_fts_insert
                    AFTER INSERT ON food_items BEGIN
                        INSERT INTO food_items_fts(docid, name, brand)
                        VALUES (new.id, new.name, new.brand);
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_food_items_fts_delete
                    AFTER DELETE ON food_items BEGIN
                        DELETE FROM food_items_fts WHERE docid = old.id;
                    END
                """.trimIndent())
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_food_items_fts_update
                    AFTER UPDATE OF name, brand ON food_items BEGIN
                        UPDATE food_items_fts SET name = new.name, brand = new.brand
                        WHERE docid = new.id;
                    END
                """.trimIndent())
                // Bestehende Daten indexieren
                db.execSQL(
                    "INSERT INTO food_items_fts(docid, name, brand) " +
                        "SELECT id, name, brand FROM food_items"
                )
            }
        }


        private val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_diary_entries_dateStr ON diary_entries(dateStr)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_diary_entries_foodItemId ON diary_entries(foodItemId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_diary_entries_dateStr_mealType ON diary_entries(dateStr, mealType)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_food_items_barcode ON food_items(barcode)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_food_items_name ON food_items(name)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_custom_foods_barcode ON custom_foods(barcode)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_custom_foods_name ON custom_foods(name)")
            }
        }

        // IngredientMatch: gematchte Ballaststoffe persistent speichern (nicht nur manuell)
        private val MIGRATION_34_35 = object : Migration(34, 35) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ingredient_matches ADD COLUMN matchedFiber REAL DEFAULT NULL")
            }
        }

        // Rezept: Koch-Zähler, Bewertung und „Nächstes Mal“-Notiz
        private val MIGRATION_35_36 = object : Migration(35, 36) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipes ADD COLUMN timesCooked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recipes ADD COLUMN lastCookedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE recipes ADD COLUMN cookRating INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recipes ADD COLUMN nextTimeNote TEXT NOT NULL DEFAULT ''")
                // Backfill aus Tagebuch: negative foodItemId = -recipeId oder matchedRecipeId
                db.execSQL("""
                    UPDATE recipes SET timesCooked = (
                        SELECT COUNT(*) FROM diary_entries
                        WHERE matchedRecipeId = recipes.id
                           OR foodItemId = -recipes.id
                    )
                """.trimIndent())
                db.execSQL("""
                    UPDATE recipes SET lastCookedAt = (
                        SELECT MAX(
                            CASE
                                WHEN length(dateStr) = 10 THEN
                                    CAST(strftime('%s', dateStr) AS INTEGER) * 1000
                                ELSE NULL
                            END
                        ) FROM diary_entries
                        WHERE matchedRecipeId = recipes.id
                           OR foodItemId = -recipes.id
                    )
                    WHERE timesCooked > 0
                """.trimIndent())
            }
        }


        // Rezept: Vitamine/Mineralstoffe pro Portion als JSON persistieren
        // (wurden bisher von RecipeNutritionAnalyzer berechnet, aber nie gespeichert/angezeigt).
        private val MIGRATION_36_37 = object : Migration(36, 37) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipes ADD COLUMN microNutrientsJson TEXT DEFAULT NULL")
            }
        }

        // foodItemId-Bug: `-(id).coerceAtMost(-1)` speicherte wegen Operator-Precedenz
        // immer 1 statt -recipeId → Rezepte/Komponenten als FOOD mit „0 g“/„1 g“.
        private val MIGRATION_37_38 = object : Migration(37, 38) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Komponenten / Rezepte mit matchedRecipeId → negatives foodItemId
                db.execSQL("""
                    UPDATE diary_entries
                    SET foodItemId = -CAST(matchedRecipeId AS INTEGER)
                    WHERE matchedRecipeId IS NOT NULL
                      AND matchedRecipeId > 0
                      AND foodItemId > 0
                      AND foodItemId != -999
                """.trimIndent())
                // Gramm-getrackte Rezepte ohne matchedRecipeId → generisch als RECIPE markieren
                db.execSQL("""
                    UPDATE diary_entries
                    SET foodItemId = -1
                    WHERE recipeGrams IS NOT NULL
                      AND recipeGrams >= 1
                      AND foodItemId > 0
                      AND foodItemId != -999
                      AND matchedRecipeId IS NULL
                """.trimIndent())
            }
        }

        // Zutaten-Standards: Ballaststoffe pro 100 g speichern (Export/Korrektur)
        private val MIGRATION_38_39 = object : Migration(38, 39) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE global_ingredient_matches ADD COLUMN fiberPer100g REAL NOT NULL DEFAULT 0")
            }
        }

        // Produktbilder: OFF-Front-URL an FoodItem + Snapshot am Tagebuch-Eintrag
        private val MIGRATION_39_40 = object : Migration(39, 40) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE food_items ADD COLUMN imageUrl TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE diary_entries ADD COLUMN snapshotImageUrl TEXT DEFAULT NULL")
            }
        }

        private val MIGRATION_40_41 = object : Migration(40, 41) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS water_entries (
                        dateStr TEXT NOT NULL PRIMARY KEY,
                        amountMl INTEGER NOT NULL
                    )""".trimIndent()
                )
            }
        }

        private val MIGRATION_41_42 = object : Migration(41, 42) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE meal_template_items ADD COLUMN fiber REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE meal_template_items ADD COLUMN imageUrl TEXT DEFAULT NULL")
            }
        }

        // Lebensmittel-Suche: Beliebtheits-Spalte + normalisierter FTS4-Index (siehe FoodSearchIndex)
        private val MIGRATION_44_45 = object : Migration(44, 45) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE food_items ADD COLUMN popularity INTEGER NOT NULL DEFAULT 0")
                // Index ist nice-to-have: scheitert er, darf die Migration nicht scheitern
                // (die App fällt dann auf die bisherige Suche zurück, ensure() versucht es beim Öffnen erneut).
                runCatching {
                    FoodSearchIndex.createStructure(db)
                    FoodSearchIndex.rebuild(db)
                }
            }
        }

        // Rezepte: Archiv (ohne Löschen) + Aussortieren-Status
        private val MIGRATION_43_44 = object : Migration(43, 44) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipes ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recipes ADD COLUMN reviewedAt INTEGER DEFAULT NULL")
            }
        }

        // Inventar / Pantry (ohne Ablaufdatum)
        private val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS inventory_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        quantity REAL NOT NULL DEFAULT 1,
                        unit TEXT NOT NULL DEFAULT 'Stk',
                        notes TEXT NOT NULL DEFAULT '',
                        barcode TEXT,
                        foodItemId INTEGER,
                        location TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )""".trimIndent()
                )
            }
        }

        // Inventar: Ablaufdatum (null = ohne Datum)
        private val MIGRATION_45_46 = object : Migration(45, 46) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE inventory_items ADD COLUMN expiresAt INTEGER DEFAULT NULL")
            }
        }

        private val MIGRATION_46_47 = object : Migration(46, 47) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recipe_components ADD COLUMN factorHistory TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_47_48 = object : Migration(47, 48) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sync_queue (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                        "entity TEXT NOT NULL, " +
                        "operation TEXT NOT NULL, " +
                        "localId TEXT NOT NULL, " +
                        "attempts INTEGER NOT NULL, " +
                        "lastError TEXT, " +
                        "createdAt INTEGER NOT NULL, " +
                        "nextAttemptAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_sync_queue_entity_localId_operation " +
                        "ON sync_queue (entity, localId, operation)"
                )
            }
        }

        private val MIGRATION_48_49 = object : Migration(48, 49) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN birthDateStr TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN fitnessGoal TEXT NOT NULL DEFAULT 'MAINTAIN'")
            }
        }

        /** Körperfett, Ballaststoffziel und Schlösser für von Hand gesetzte Ziele. */
        private val MIGRATION_49_50 = object : Migration(49, 50) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN bodyFatPercent REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN fiberGoalG REAL NOT NULL DEFAULT 30")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN calorieGoalFixed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN proteinGoalFixed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN fatGoalFixed INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Eine Neuinstallation nummeriert ab der aktuellen Zeit statt ab 1. Was vor dem ersten
         * Abgleich erfasst wird, bekäme sonst eine Nummer, unter der in der Cloud schon ein
         * alter Eintrag steht, und würde ihn überschreiben.
         */
        private fun startIdsAbovePreviousInstalls(db: SupportSQLiteDatabase) {
            val secondsSince2020 = (System.currentTimeMillis() / 1000 - 1_577_836_800L).coerceAtLeast(0L)
            // Rezepte und eigene Lebensmittel müssen in einen Int passen, das Tagebuch nicht:
            // Dort trennen Millisekunden auch einen Import von 20 000 Einträgen von der nächsten Installation.
            mapOf(
                "diary_entries" to secondsSince2020 * 1000,
                "recipes" to secondsSince2020,
                "custom_foods" to secondsSince2020
            ).forEach { (table, last) ->
                db.execSQL("INSERT INTO sqlite_sequence(name, seq) VALUES (?, ?)", arrayOf<Any>(table, last))
            }
        }

        fun getInstance(context: Context): NutriDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    NutriDatabase::class.java,
                    "nutrisnap.db"
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                        MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                        MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
                        MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                        MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20,
                        MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24,
                        MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28,
                        MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32,
                        MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36,
                        MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_40, MIGRATION_40_41,
                        MIGRATION_41_42, MIGRATION_42_43, MIGRATION_43_44, MIGRATION_44_45, MIGRATION_45_46, MIGRATION_46_47, MIGRATION_47_48, MIGRATION_48_49, MIGRATION_49_50
                    )
                    .addCallback(object : RoomDatabase.Callback() {
                        // Neuinstallation: keine Migration → Index hier anlegen
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            FoodSearchIndex.ensure(db)
                            startIdsAbovePreviousInstalls(db)
                        }

                        // Selbstheilung: Index fehlt/ist leer trotz vorhandener Produkte
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            FoodSearchIndex.ensure(db)
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
