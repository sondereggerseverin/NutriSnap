package ch.nutrisnap.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.UserProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class NotificationReceiver : BroadcastReceiver() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val type = intent.getStringExtra("type") ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                val db = NutriDatabase.getInstance(appContext)
                val entries = DiaryRepository(db).getEntriesForDateOnce(LocalDate.now())
                when (type) {
                    NotificationScheduler.TYPE_BREAKFAST ->
                        remindIfEmpty(appContext, entries, MealType.BREAKFAST, "Frühstück", 100)
                    NotificationScheduler.TYPE_LUNCH ->
                        remindIfEmpty(appContext, entries, MealType.LUNCH, "Mittagessen", 101)
                    NotificationScheduler.TYPE_DINNER ->
                        remindIfEmpty(appContext, entries, MealType.DINNER, "Abendessen", 102)
                    NotificationScheduler.TYPE_RECAP -> {
                        // Zahlen zur Laufzeit aus der DB: früher kamen sie aus Intent-Extras,
                        // die nie gesetzt wurden – der Rückblick zeigte immer 0 kcal.
                        val profile = UserProfileRepository(db).get().first()
                        NotificationHelper.showDailyRecap(
                            appContext,
                            calories = entries.sumOf { it.calories.toDouble() }.toInt(),
                            goal = profile.dailyCalorieGoal,
                            protein = entries.sumOf { it.protein.toDouble() }.toFloat()
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** Nicht erinnern, wenn die Mahlzeit heute schon erfasst ist. */
    private fun remindIfEmpty(
        context: Context,
        entries: List<ch.nutrisnap.app.data.model.DiaryEntry>,
        meal: MealType,
        label: String,
        id: Int
    ) {
        if (entries.none { it.mealType == meal }) {
            NotificationHelper.showMealReminder(context, label, id)
        }
    }
}
