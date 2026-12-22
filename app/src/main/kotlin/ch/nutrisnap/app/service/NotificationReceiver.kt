package ch.nutrisnap.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.data.repository.DailyTargetRepository
import ch.nutrisnap.app.data.repository.DiaryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class NotificationReceiver : BroadcastReceiver() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val type = intent.getStringExtra(NotificationScheduler.EXTRA_TYPE) ?: return
        val today = LocalDate.now()
        val day = intent.getStringExtra(NotificationScheduler.EXTRA_DAY)?.let(LocalDate::parse) ?: today
        val appContext = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                // Zuerst, damit die Kette auch dann weiterläuft, wenn unten etwas schiefgeht.
                NotificationScheduler.planNext(appContext, type)
                // Eine Mahlzeit von gestern braucht keine Erinnerung mehr.
                if (day != today && type != NotificationScheduler.TYPE_RECAP && type != NotificationScheduler.TYPE_EXPIRY) return@launch
                val db = NutriDatabase.getInstance(appContext)
                // Der Ablauf-Hinweis braucht das Tagebuch nicht.
                val entries = if (type == NotificationScheduler.TYPE_EXPIRY) emptyList()
                else DiaryRepository(db).getEntriesForDateOnce(day)
                when (type) {
                    NotificationScheduler.TYPE_BREAKFAST ->
                        remindIfEmpty(appContext, entries, MealType.BREAKFAST, "Frühstück", 100)
                    NotificationScheduler.TYPE_LUNCH ->
                        remindIfEmpty(appContext, entries, MealType.LUNCH, "Mittagessen", 101)
                    NotificationScheduler.TYPE_DINNER ->
                        remindIfEmpty(appContext, entries, MealType.DINNER, "Abendessen", 102)
                    NotificationScheduler.TYPE_EXPIRY -> notifyExpiring(appContext, db)
                    NotificationScheduler.TYPE_RECAP -> {
                        // Zahlen zur Laufzeit aus der DB: früher kamen sie aus Intent-Extras,
                        // die nie gesetzt wurden – der Rückblick zeigte immer 0 kcal.
                        val target = DailyTargetRepository(appContext, db).forDay(day)
                        NotificationHelper.showDailyRecap(
                            appContext,
                            calories = entries.sumOf { it.calories.toDouble() }.toInt(),
                            goal = target.kcal,
                            protein = entries.sumOf { it.protein.toDouble() }.toInt(),
                            isToday = day == today
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** Positionen, die heute/in den naechsten Tagen ablaufen – eine Meldung fuer alle. */
    private suspend fun notifyExpiring(context: Context, db: NutriDatabase) {
        val now = System.currentTimeMillis()
        val soon = ch.nutrisnap.app.data.repository.InventoryRepository(db).getAllOnce()
            .filter {
                val g = ch.nutrisnap.app.domain.InventoryExpiry.groupOf(it.expiresAt, now)
                g == ch.nutrisnap.app.domain.InventoryExpiry.Group.SOON ||
                    g == ch.nutrisnap.app.domain.InventoryExpiry.Group.EXPIRED
            }
        if (soon.isEmpty()) return
        val names = soon.take(3).joinToString(", ") { it.name }
        NotificationHelper.showExpiryAlert(
            context,
            title = if (soon.size == 1) "1 Position läuft ab" else "${soon.size} Positionen laufen ab",
            text = names + if (soon.size > 3) " und ${soon.size - 3} weitere" else ""
        )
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
            NotificationHelper.showMealReminder(context, meal, label, id)
        }
    }
}
