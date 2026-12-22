@file:OptIn(ExperimentalSerializationApi::class)

package ch.nutrisnap.app.data.supabase

import ch.nutrisnap.app.data.db.UserProfileEntity
import ch.nutrisnap.app.data.model.CustomFoodItem
import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.WeightEntry
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ─── DTOs (match Supabase table columns) ────────────────────────────────────

@Serializable
data class DiaryEntryDto(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: Long? = null, // vergibt die Cloud
    @SerialName("user_id") val userId: String? = null,
    @SerialName("food_name") val foodName: String,
    @SerialName("amount_grams") val amountGrams: Float,
    @SerialName("meal_type") val mealType: String,
    @SerialName("date_str") val dateStr: String,
    val calories: Float,
    val protein: Float,
    val carbs: Float,
    val fat: Float,
    @SerialName("local_id") val localId: Long? = null,
    // Bisher sicherte die Cloud nur Name, Menge und die vier Hauptwerte – beim
    // Wiederherstellen fehlten Ballaststoffe, Zucker, Salz, Foto und Rezeptbezug.
    val fiber: Float? = null,
    val sugar: Float? = null,
    @SerialName("saturated_fat") val saturatedFat: Float? = null,
    val salt: Float? = null,
    val sodium: Float? = null,
    @SerialName("food_item_id") val foodItemId: Int? = null,
    @SerialName("matched_recipe_id") val matchedRecipeId: Long? = null,
    @SerialName("matched_custom_food_id") val matchedCustomFoodId: Int? = null,
    @SerialName("snapshot_image_url") val snapshotImageUrl: String? = null,
    @SerialName("recipe_grams") val recipeGrams: Float? = null,
    @SerialName("sort_order") val sortOrder: Int? = null
)

@Serializable
data class RecipeDto(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: Long? = null, // vergibt die Cloud
    @SerialName("user_id") val userId: String? = null,
    val title: String,
    val description: String = "",
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("source_url") val sourceUrl: String? = null,
    val platform: String? = null,
    val ingredients: String = "",
    val instructions: String = "",
    @SerialName("total_calories") val totalCalories: Float? = null,
    @SerialName("protein_per_serving") val proteinPerServing: Float? = null,
    @SerialName("carbs_per_serving") val carbsPerServing: Float? = null,
    @SerialName("fat_per_serving") val fatPerServing: Float? = null,
    val servings: Int = 1,
    @SerialName("prep_time_minutes") val prepTimeMinutes: Int? = null,
    val tags: String = "",
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    @SerialName("saved_at") val savedAt: Long = System.currentTimeMillis(),
    @SerialName("local_id") val localId: Long? = null
)

// Partial-Update-Body zum Verlinken einer bestehenden Remote-Zeile (per id) mit
// einer neu entstandenen lokalen Row-ID. Verhindert Duplikate beim nächsten Sync.
@Serializable
private data class LocalIdPatch(@SerialName("local_id") val localId: Long)

/**
 * Nur die local_id – für den Abgleich „was fehlt der Cloud?". Ein voller Fetch der
 * Tagebuchzeilen wären bei dreistelligen Tausenden mehrere Megabyte; so ist es eine
 * Spalte.
 */
@Serializable
private data class LocalIdRow(@SerialName("local_id") val localId: Long? = null)

@Serializable
private data class DateStrRow(@SerialName("date_str") val dateStr: String)

@Serializable
data class WeightEntryDto(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("date_str") val dateStr: String,
    @SerialName("weight_kg") val weightKg: Float
)

/**
 * DTO fuer eigene Lebensmittel (custom_foods Tabelle).
 * Supabase-Tabelle benoetigt: UNIQUE (user_id, local_id).
 */
@Serializable
data class CustomFoodDto(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: Long? = null, // vergibt die Cloud
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    val calories: Float,
    val protein: Float,
    val carbs: Float,
    val fat: Float,
    val fiber: Float = 0f,
    val barcode: String? = null,
    val brand: String? = null,
    val category: String? = null,
    @SerialName("portion_size_g") val portionSizeG: Float = 100f,
    @SerialName("created_at") val createdAt: Long = System.currentTimeMillis(),
    @SerialName("local_id") val localId: Long? = null
)

@Serializable
data class UserProfileDto(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("weight_kg") val weightKg: Float = 0f,
    @SerialName("height_cm") val heightCm: Int = 0,
    @SerialName("age_years") val ageYears: Int = 0,
    @SerialName("daily_calorie_goal") val dailyCalorieGoal: Int = 2000,
    @SerialName("protein_goal_g") val proteinGoalG: Float = 120f,
    @SerialName("carbs_goal_g") val carbsGoalG: Float = 220f,
    @SerialName("fat_goal_g") val fatGoalG: Float = 65f,
    @SerialName("activity_factor") val activityFactor: Float = 1.55f,
    val sex: String = "UNSPECIFIED",
    @SerialName("birth_date_str") val birthDateStr: String? = null,
    @SerialName("fitness_goal") val fitnessGoal: String? = null,
    @SerialName("target_weight_kg") val targetWeightKg: Float? = null,
    @SerialName("weekly_target_loss_kg") val weeklyTargetLossKg: Float? = null,
    @SerialName("updated_at") val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class HealthDailyDto(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("date_str") val dateStr: String,
    // null = Health Connect lieferte nichts: vorhandene Cloud-Werte stehen lassen.
    @EncodeDefault(EncodeDefault.Mode.NEVER) @SerialName("active_calories_kcal") val activeCaloriesKcal: Double? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val steps: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) @SerialName("weight_kg") val weightKg: Double? = null
)

// ─── Sync functions ──────────────────────────────────────────────────────────
// NOTE: upsert onConflict requires matching UNIQUE constraints in Supabase:
//   diary_entries:  UNIQUE (user_id, local_id)
//   recipes:        UNIQUE (user_id, local_id)
//   custom_foods:   UNIQUE (user_id, local_id)   ← NEU
//   weight_entries: UNIQUE (user_id, date_str)
//   user_profiles:  UNIQUE (user_id)

object SupabaseSync {
    private const val PAGE_SIZE = 1000


    private val sb get() = SupabaseClient.client
    private fun userId() = sb.auth.currentUserOrNull()?.id

    /** Wartet kurz auf Session (nach Login oft noch null beim ersten Push). */
    private suspend fun userIdReady(retries: Int = 8): String? {
        repeat(retries) {
            userId()?.let { return it }
            kotlinx.coroutines.delay(250)
        }
        return userId()
    }

    private suspend fun requireUserId(what: String): String =
        userIdReady() ?: error("Keine Session – $what")

    /**
     * Holt alle Zeilen des Nutzers seitenweise. PostgREST schneidet eine Antwort je nach
     * Projekteinstellung ab (Standard: 1000 Zeilen), ohne einen Fehler zu melden – der Rest galt dann
     * als «fehlt in der Cloud» und wurde bei jedem App-Wechsel neu hochgeladen.
     * [orderBy] muss eindeutig sein, sonst überspringen oder doppeln die Seiten Zeilen.
     */
    private suspend inline fun <reified T : Any> fetchAll(
        table: String,
        orderBy: String,
        columns: Columns = Columns.ALL
    ): List<T> {
        val uid = requireUserId("$table nicht geladen")
        val rows = mutableListOf<T>()
        while (true) {
            val from = rows.size.toLong()
            val page = sb.postgrest[table].select(columns) {
                filter { eq("user_id", uid) }
                order(orderBy, Order.ASCENDING)
                range(from, from + PAGE_SIZE - 1)
            }.decodeList<T>()
            rows += page
            if (page.size < PAGE_SIZE) return rows
        }
    }

    // ── Diary ────────────────────────────────────────────────────────────
    /**
     * Speichert einen Tagebuch-Eintrag in der Cloud.
     * Bei fehlender Session oder API-Fehler: Exception (kein stilles return),
     * damit pushSafely retryen und den Fehler anzeigen kann.
     */
    suspend fun upsertDiaryEntry(entry: DiaryEntry) {
        val uid = userIdReady(retries = 12)
            ?: error("Keine Session – „${entry.foodName}“ nicht in Cloud gespeichert")
        sb.postgrest["diary_entries"].upsert(
            DiaryEntryDto(
                userId = uid,
                foodName = entry.foodName,
                amountGrams = entry.amountGrams,
                mealType = entry.mealType.name,
                dateStr = entry.dateStr,
                calories = entry.calories,
                protein = entry.protein,
                carbs = entry.carbs,
                fat = entry.fat,
                localId = entry.id,
                fiber = entry.fiber,
                sugar = entry.sugar,
                saturatedFat = entry.saturatedFat,
                salt = entry.salt,
                sodium = entry.sodium,
                foodItemId = entry.foodItemId,
                matchedRecipeId = entry.matchedRecipeId,
                matchedCustomFoodId = entry.matchedCustomFoodId,
                snapshotImageUrl = entry.snapshotImageUrl,
                recipeGrams = entry.recipeGrams,
                sortOrder = entry.sortOrder
            )
        ) { onConflict = "user_id,local_id" }
    }

    suspend fun deleteDiaryEntry(localId: Long) {
        val uid = userIdReady(retries = 8)
            ?: error("Keine Session – Cloud-Löschung local_id=$localId übersprungen")
        sb.postgrest["diary_entries"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    /** Fetch all remote diary entries for the current user. */
    suspend fun fetchDiaryEntries(): List<DiaryEntryDto> = fetchAll("diary_entries", orderBy = "id")

    /** local_ids, die die Cloud für diesen Nutzer schon kennt. */
    suspend fun fetchDiaryLocalIds(): Set<Long> =
        fetchAll<LocalIdRow>("diary_entries", orderBy = "id", columns = Columns.list("local_id"))
            .mapNotNullTo(mutableSetOf()) { it.localId }

    suspend fun fetchRecipeLocalIds(): Set<Long> =
        fetchAll<LocalIdRow>("recipes", orderBy = "id", columns = Columns.list("local_id"))
            .mapNotNullTo(mutableSetOf()) { it.localId }

    suspend fun fetchCustomFoodLocalIds(): Set<Long> =
        fetchAll<LocalIdRow>("custom_foods", orderBy = "id", columns = Columns.list("local_id"))
            .mapNotNullTo(mutableSetOf()) { it.localId }

    suspend fun fetchWeightDates(): Set<String> =
        fetchAll<DateStrRow>("weight_entries", orderBy = "date_str", columns = Columns.list("date_str"))
            .mapTo(mutableSetOf()) { it.dateStr }

    suspend fun linkDiaryLocalId(remoteId: Long, localId: Long) {
        val uid = requireUserId("Eintrag nicht verknüpft")
        sb.postgrest["diary_entries"].update(LocalIdPatch(localId)) {
            filter {
                eq("id", remoteId)
                eq("user_id", uid)
            }
        }
    }

    // ── Recipes ──────────────────────────────────────────────────────────
    suspend fun upsertRecipe(recipe: Recipe) {
        val uid = requireUserId("Rezept nicht gespeichert")
        sb.postgrest["recipes"].upsert(
            RecipeDto(
                userId = uid,
                title = recipe.title,
                description = recipe.description,
                imageUrl = recipe.imageUrl,
                sourceUrl = recipe.sourceUrl,
                platform = recipe.platform,
                ingredients = recipe.ingredients,
                instructions = recipe.instructions,
                totalCalories = recipe.totalCalories,
                proteinPerServing = recipe.proteinPerServing,
                carbsPerServing = recipe.carbsPerServing,
                fatPerServing = recipe.fatPerServing,
                servings = recipe.servings,
                prepTimeMinutes = recipe.prepTimeMinutes,
                tags = recipe.tags,
                isFavorite = recipe.isFavorite,
                savedAt = recipe.savedAt,
                localId = recipe.id
            )
        ) { onConflict = "user_id,local_id" }
    }

    suspend fun deleteRecipe(localId: Long) {
        val uid = requireUserId("Rezept nicht gelöscht")
        sb.postgrest["recipes"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    /** Fetch all remote recipes for the current user. */
    suspend fun fetchRecipes(): List<RecipeDto> = fetchAll("recipes", orderBy = "id")

    suspend fun linkRecipeLocalId(remoteId: Long, localId: Long) {
        val uid = requireUserId("Rezept nicht verknüpft")
        sb.postgrest["recipes"].update(LocalIdPatch(localId)) {
            filter {
                eq("id", remoteId)
                eq("user_id", uid)
            }
        }
    }

    // ── Custom Foods ──────────────────────────────────────────────────────
    /**
     * Pushed ein eigenes Lebensmittel zu Supabase.
     * Supabase-Tabelle: custom_foods mit UNIQUE (user_id, local_id).
     */
    suspend fun upsertCustomFood(food: CustomFoodItem) {
        val uid = requireUserId("Lebensmittel nicht gespeichert")
        sb.postgrest["custom_foods"].upsert(
            CustomFoodDto(
                userId = uid,
                name = food.name,
                calories = food.calories,
                protein = food.protein,
                carbs = food.carbs,
                fat = food.fat,
                fiber = food.fiber,
                barcode = food.barcode,
                brand = food.brand,
                category = food.category,
                portionSizeG = food.portionSizeG,
                createdAt = food.createdAt,
                localId = food.id.toLong()
            )
        ) { onConflict = "user_id,local_id" }
    }

    suspend fun deleteCustomFood(localId: Int) {
        val uid = requireUserId("Lebensmittel nicht gelöscht")
        sb.postgrest["custom_foods"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    /** Fetch all remote custom foods for the current user. */
    suspend fun fetchCustomFoods(): List<CustomFoodDto> = fetchAll("custom_foods", orderBy = "id")

    // ── Weight ───────────────────────────────────────────────────────────
    suspend fun upsertWeight(entry: WeightEntry) {
        val uid = requireUserId("Gewicht nicht gespeichert")
        sb.postgrest["weight_entries"].upsert(
            WeightEntryDto(userId = uid, dateStr = entry.dateStr, weightKg = entry.weightKg)
        ) { onConflict = "user_id,date_str" }
    }

    suspend fun deleteWeight(dateStr: String) {
        val uid = requireUserId("Gewicht nicht gelöscht")
        sb.postgrest["weight_entries"].delete {
            filter {
                eq("user_id", uid)
                eq("date_str", dateStr)
            }
        }
    }

    /** Fetch all remote weight entries for the current user. */
    suspend fun fetchWeightEntries(): List<WeightEntryDto> = fetchAll("weight_entries", orderBy = "date_str")

    // ── User Profile ─────────────────────────────────────────────────────
    suspend fun upsertUserProfile(profile: UserProfileEntity) {
        val uid = requireUserId("Profil nicht gespeichert")
        sb.postgrest["user_profiles"].upsert(
            UserProfileDto(
                userId = uid,
                weightKg = profile.weightKg,
                heightCm = profile.heightCm,
                ageYears = profile.ageYears,
                dailyCalorieGoal = profile.dailyCalorieGoal,
                proteinGoalG = profile.proteinGoalG,
                carbsGoalG = profile.carbsGoalG,
                fatGoalG = profile.fatGoalG,
                activityFactor = profile.activityFactor,
                sex = profile.sex,
                birthDateStr = profile.birthDateStr,
                fitnessGoal = profile.fitnessGoal,
                targetWeightKg = profile.targetWeightKg,
                weeklyTargetLossKg = profile.weeklyTargetLossKg
            )
        ) { onConflict = "user_id" }
    }

    /** Fetch the remote profile row for the current user, if any. */
    suspend fun fetchUserProfile(): UserProfileDto? {
        val uid = requireUserId("Profil nicht geladen")
        return sb.postgrest["user_profiles"].select {
            filter { eq("user_id", uid) }
        }.decodeSingleOrNull()
    }

    // ── Health (Aktivkalorien / Schritte pro Tag) ─────────────────────────
    suspend fun upsertHealthDaily(
        dateStr: String,
        activeCaloriesKcal: Double?,
        steps: Long?,
        weightKg: Double? = null
    ) {
        val uid = userId() ?: return
        sb.postgrest["health_daily"].upsert(
            HealthDailyDto(
                userId = uid,
                dateStr = dateStr,
                activeCaloriesKcal = activeCaloriesKcal,
                steps = steps,
                weightKg = weightKg
            )
        ) { onConflict = "user_id,date_str" }
    }

    /** Verlinkt eine bestehende Remote-custom_food-Zeile mit der neu erzeugten lokalen ID.
     *  Verhindert Duplikate beim naechsten Sync (analog zu linkDiaryLocalId). */
    suspend fun linkCustomFoodLocalId(remoteId: Long, localId: Int) {
        val uid = requireUserId("Lebensmittel nicht verknüpft")
        sb.postgrest["custom_foods"].update(
            mapOf("local_id" to localId)
        ) {
            filter {
                eq("id", remoteId)
                eq("user_id", uid)
            }
        }
    }
}
