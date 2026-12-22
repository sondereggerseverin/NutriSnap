package ch.nutrisnap.app.widget

import android.content.Context
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.repository.DailyTargetRepository
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.StatsRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/** Schlanke, einmalige Momentaufnahme der Home-Kennzahlen fürs Widget. Nutzt exakt
 *  dieselbe Zielberechnung wie [ch.nutrisnap.app.ui.screens.home.HomeViewModel] –
 *  keine eigene/duplizierte Business-Logik. */
data class WidgetSnapshot(
    val totalCalories: Float,
    val calorieGoal: Float,
    val protein: Float,
    val proteinGoal: Float,
    val carbs: Float,
    val fat: Float,
    val waterMl: Int,
    val waterGoalMl: Int,
    val streak: Int
) {
    val adjustedGoal: Float get() = calorieGoal
    val remaining: Float get() = (adjustedGoal - totalCalories).coerceAtLeast(0f)
    val proteinRemaining: Float get() = (proteinGoal - protein).coerceAtLeast(0f)
    val waterProgress: Float get() = if (waterGoalMl <= 0) 0f else (waterMl.toFloat() / waterGoalMl).coerceIn(0f, 1f)
    val progress: Float get() = if (adjustedGoal <= 0f) 0f else (totalCalories / adjustedGoal).coerceIn(0f, 1f)
}

object WidgetDataProvider {

    suspend fun load(context: Context): WidgetSnapshot {
        val db = NutriDatabase.getInstance(context)
        val diaryRepo = DiaryRepository(db)
        val statsRepo = StatsRepository(db)
        val waterDao = db.waterDao()

        val today = LocalDate.now()
        val entries = diaryRepo.getEntriesForDate(today).first()
        val target = DailyTargetRepository(context, db).forDay(today)
        val streak = statsRepo.calculateStreak()
        val waterEntry = waterDao.getForDateOnce(today.toString())
        val waterGoal = runCatching {
            val prefs = context.notifDataStore.data.first()
            prefs[ch.nutrisnap.app.ui.theme.KEY_WATER_GOAL_ML] ?: ch.nutrisnap.app.ui.theme.DEFAULT_WATER_GOAL_ML
        }.getOrDefault(ch.nutrisnap.app.ui.theme.DEFAULT_WATER_GOAL_ML)

        return WidgetSnapshot(
            totalCalories = entries.sumOf { it.calories.toDouble() }.toFloat(),
            calorieGoal = target.kcal.toFloat(),
            protein = entries.sumOf { it.protein.toDouble() }.toFloat(),
            proteinGoal = target.proteinG,
            carbs = entries.sumOf { it.carbs.toDouble() }.toFloat(),
            fat = entries.sumOf { it.fat.toDouble() }.toFloat(),
            waterMl = waterEntry?.amountMl ?: 0,
            waterGoalMl = waterGoal.coerceIn(500, 6000),
            streak = streak
        )
    }
}
