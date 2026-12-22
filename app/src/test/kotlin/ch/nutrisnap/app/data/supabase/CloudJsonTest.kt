package ch.nutrisnap.app.data.supabase

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudJsonTest {

    @Test
    fun `Profilwerte gleich dem Standard gehen mit in die Cloud`() {
        val json = cloudJson.encodeToString(
            UserProfileDto(userId = "u", dailyCalorieGoal = 2000, activityFactor = 1.55f, targetWeightKg = null)
        )
        assertTrue(json, "\"daily_calorie_goal\":2000" in json)
        assertTrue(json, "\"activity_factor\":1.55" in json)
        assertTrue("geleertes Zielgewicht muss die Cloud leeren: $json", "\"target_weight_kg\":null" in json)
    }

    @Test
    fun `entfernter Favorit und eine Portion werden gesendet`() {
        val json = cloudJson.encodeToString(RecipeDto(title = "Suppe", isFavorite = false, servings = 1))
        assertTrue(json, "\"is_favorite\":false" in json)
        assertTrue(json, "\"servings\":1" in json)
    }

    @Test
    fun `die Zeilen-ID vergibt die Cloud`() {
        val entry = DiaryEntryDto(
            foodName = "Kaffee", amountGrams = 200f, mealType = "SNACK", dateStr = "2026-12-01",
            calories = 4f, protein = 0f, carbs = 0f, fat = 0f, localId = 7
        )
        assertFalse("\"id\"" in cloudJson.encodeToString(entry))
        assertFalse("\"id\"" in cloudJson.encodeToString(RecipeDto(title = "Suppe")))
    }

    @Test
    fun `fehlende Gesundheitswerte ueberschreiben nichts`() {
        val json = cloudJson.encodeToString(HealthDailyDto(userId = "u", dateStr = "2026-12-01", steps = 5000))
        assertTrue(json, "\"steps\":5000" in json)
        assertFalse(json, "active_calories_kcal" in json || "weight_kg" in json)
    }
}
