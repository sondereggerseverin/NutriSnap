@file:OptIn(ExperimentalSerializationApi::class)

package ch.nutrisnap.app.data.supabase

import ch.nutrisnap.app.data.db.UserProfileEntity
import ch.nutrisnap.app.data.model.CustomFoodItem
import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.HealthConnectCache
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.WeightEntry
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
    private const val SESSION_WAIT_MS = 3_000L

    /** So viele local_ids passen bequem in eine Adresszeile. */
    private const val ID_CHUNK = 200

    /** Fehlen mehr Zeilen als das (Neuinstallation), ist das seitenweise Laden der Tabelle günstiger. */
    private const val BULK_FETCH_FROM = 2000

    private val sb get() = SupabaseClient.client

    /** Wartet kurz auf Session (nach Login oft noch null beim ersten Push). */
    private suspend fun requireUserId(what: String): String =
        awaitUserId(SESSION_WAIT_MS)
            // Angemeldet, aber das Token liess sich nicht erneuern: meist fehlt nur das Netz.
            ?: error("${if (AuthRepository.hasStoredSession()) "Keine Verbindung" else "Keine Session"} – $what")

    /** Angemeldeter Nutzer, sobald das Token gültig ist; null, wenn das länger als [timeoutMs] dauert. */
    suspend fun awaitUserId(timeoutMs: Long): String? = withTimeoutOrNull(timeoutMs) {
        val status = sb.auth.sessionStatus.first { it is SessionStatus.Authenticated }
        (status as SessionStatus.Authenticated).session.user?.id
    }

    /**
     * Holt alle Zeilen des Nutzers seitenweise. PostgREST schneidet eine Antwort je nach
     * Projekteinstellung ab (Standard: 1000 Zeilen), ohne einen Fehler zu melden – der Rest galt dann
     * als «fehlt in der Cloud» und wurde bei jedem App-Wechsel neu hochgeladen.
     * [orderBy] muss eindeutig sein, sonst überspringen oder doppeln die Seiten Zeilen.
     * @param webOnly nur Zeilen ohne local_id: in der Web-App angelegt, hier noch unbekannt
     */
    private suspend inline fun <reified T : Any> fetchAll(
        table: String,
        orderBy: String,
        columns: Columns = Columns.ALL,
        webOnly: Boolean = false
    ): List<T> {
        val uid = requireUserId("$table nicht geladen")
        val rows = mutableListOf<T>()
        while (true) {
            val from = rows.size.toLong()
            val page = sb.postgrest[table].select(columns) {
                filter {
                    eq("user_id", uid)
                    if (webOnly) exact("local_id", null)
                }
                order(orderBy, Order.ASCENDING)
                range(from, from + PAGE_SIZE - 1)
            }.decodeList<T>()
            rows += page
            if (page.size < PAGE_SIZE) return rows
        }
    }

    /** Nur die Zeilen mit diesen local_ids. */
    private suspend inline fun <reified T : Any> fetchByLocalIds(
        table: String,
        localIds: Collection<Long>,
        columns: Columns = Columns.ALL,
        localIdOf: (T) -> Long?
    ): List<T> {
        if (localIds.isEmpty()) return emptyList()
        if (localIds.size >= BULK_FETCH_FROM) {
            val wanted = localIds.toHashSet()
            return fetchAll<T>(table, orderBy = "id", columns = columns).filter { localIdOf(it) in wanted }
        }
        val uid = requireUserId("$table nicht geladen")
        val rows = mutableListOf<T>()
        for (chunk in localIds.chunked(ID_CHUNK)) {
            rows += sb.postgrest[table].select(columns) {
                filter {
                    eq("user_id", uid)
                    isIn("local_id", chunk)
                }
            }.decodeList<T>()
        }
        return rows
    }

    // ── Diary ────────────────────────────────────────────────────────────
    /**
     * Speichert einen Tagebuch-Eintrag in der Cloud.
     * Bei fehlender Session oder API-Fehler: Exception (kein stilles return),
     * damit pushSafely retryen und den Fehler anzeigen kann.
     */
    suspend fun upsertDiaryEntry(entry: DiaryEntry) {
        val uid = requireUserId("„${entry.foodName}“ nicht in Cloud gespeichert")
        sb.postgrest["diary_entries"].upsert(entry.toDto(uid)) { onConflict = "user_id,local_id" }
    }

    suspend fun upsertDiaryEntries(entries: List<DiaryEntry>) {
        val uid = requireUserId("Einträge nicht gespeichert")
        sb.postgrest["diary_entries"].upsert(entries.map { it.toDto(uid) }) { onConflict = "user_id,local_id" }
    }

    private fun DiaryEntry.toDto(uid: String) = DiaryEntryDto(
        userId = uid,
        foodName = foodName,
        amountGrams = amountGrams,
        mealType = mealType.name,
        dateStr = dateStr,
        calories = calories,
        protein = protein,
        carbs = carbs,
        fat = fat,
        localId = id,
        fiber = fiber,
        sugar = sugar,
        saturatedFat = saturatedFat,
        salt = salt,
        sodium = sodium,
        foodItemId = foodItemId,
        matchedRecipeId = matchedRecipeId,
        matchedCustomFoodId = matchedCustomFoodId,
        snapshotImageUrl = snapshotImageUrl,
        recipeGrams = recipeGrams,
        sortOrder = sortOrder
    )

    suspend fun deleteDiaryEntry(localId: Long) {
        val uid = requireUserId("Cloud-Löschung local_id=$localId übersprungen")
        sb.postgrest["diary_entries"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    /** Löscht viele Einträge mit einer Anfrage. */
    suspend fun deleteDiaryEntries(localIds: List<Long>) {
        val uid = requireUserId("Einträge nicht gelöscht")
        sb.postgrest["diary_entries"].delete {
            filter {
                eq("user_id", uid)
                isIn("local_id", localIds)
            }
        }
    }

    suspend fun fetchDiaryEntries(localIds: Collection<Long>): List<DiaryEntryDto> =
        fetchByLocalIds("diary_entries", localIds) { it.localId }

    suspend fun fetchWebDiaryEntries(): List<DiaryEntryDto> =
        fetchAll("diary_entries", orderBy = "id", webOnly = true)

    /** Welche dieser Einträge die Cloud schon kennt. */
    suspend fun knownDiaryLocalIds(localIds: Collection<Long>): Set<Long> =
        fetchByLocalIds<LocalIdRow>("diary_entries", localIds, Columns.list("local_id")) { it.localId }
            .mapNotNullTo(mutableSetOf()) { it.localId }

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
    suspend fun upsertRecipe(recipe: Recipe) = upsertRecipes(listOf(recipe))

    suspend fun upsertRecipes(recipes: List<Recipe>) {
        val uid = requireUserId("Rezept nicht gespeichert")
        sb.postgrest["recipes"].upsert(recipes.map { it.toDto(uid) }) { onConflict = "user_id,local_id" }
    }

    private fun Recipe.toDto(uid: String) = RecipeDto(
        userId = uid,
        title = title,
        description = description,
        imageUrl = imageUrl,
        sourceUrl = sourceUrl,
        platform = platform,
        ingredients = ingredients,
        instructions = instructions,
        totalCalories = totalCalories,
        proteinPerServing = proteinPerServing,
        carbsPerServing = carbsPerServing,
        fatPerServing = fatPerServing,
        servings = servings,
        prepTimeMinutes = prepTimeMinutes,
        tags = tags,
        isFavorite = isFavorite,
        savedAt = savedAt,
        localId = id
    )

    suspend fun deleteRecipe(localId: Long) {
        val uid = requireUserId("Rezept nicht gelöscht")
        sb.postgrest["recipes"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    suspend fun fetchRecipes(localIds: Collection<Long>): List<RecipeDto> =
        fetchByLocalIds("recipes", localIds) { it.localId }

    suspend fun fetchWebRecipes(): List<RecipeDto> = fetchAll("recipes", orderBy = "id", webOnly = true)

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
    suspend fun upsertCustomFood(food: CustomFoodItem) = upsertCustomFoods(listOf(food))

    suspend fun upsertCustomFoods(foods: List<CustomFoodItem>) {
        val uid = requireUserId("Lebensmittel nicht gespeichert")
        sb.postgrest["custom_foods"].upsert(foods.map { it.toDto(uid) }) { onConflict = "user_id,local_id" }
    }

    private fun CustomFoodItem.toDto(uid: String) = CustomFoodDto(
        userId = uid,
        name = name,
        calories = calories,
        protein = protein,
        carbs = carbs,
        fat = fat,
        fiber = fiber,
        barcode = barcode,
        brand = brand,
        category = category,
        portionSizeG = portionSizeG,
        createdAt = createdAt,
        localId = id.toLong()
    )

    suspend fun deleteCustomFood(localId: Int) {
        val uid = requireUserId("Lebensmittel nicht gelöscht")
        sb.postgrest["custom_foods"].delete {
            filter {
                eq("user_id", uid)
                eq("local_id", localId)
            }
        }
    }

    suspend fun fetchCustomFoods(localIds: Collection<Long>): List<CustomFoodDto> =
        fetchByLocalIds("custom_foods", localIds) { it.localId }

    suspend fun fetchWebCustomFoods(): List<CustomFoodDto> = fetchAll("custom_foods", orderBy = "id", webOnly = true)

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
    suspend fun upsertHealthDaily(days: List<HealthConnectCache>) {
        val uid = requireUserId("Health-Daten nicht gespeichert")
        days.map {
            HealthDailyDto(
                userId = uid,
                dateStr = it.date.toString(),
                activeCaloriesKcal = it.activeCaloriesKcal,
                steps = it.steps,
                weightKg = it.weightKg
            )
        }
            // Ein Block braucht in jeder Zeile dieselben Spalten, fehlende Werte werden weggelassen.
            .groupBy { (it.activeCaloriesKcal == null) to (it.weightKg == null) }.values
            .forEach { sb.postgrest["health_daily"].upsert(it) { onConflict = "user_id,date_str" } }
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
