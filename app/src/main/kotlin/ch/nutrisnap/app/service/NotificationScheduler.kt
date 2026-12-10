package ch.nutrisnap.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

object NotificationScheduler {

    const val TYPE_BREAKFAST = "meal_breakfast"
    const val TYPE_LUNCH     = "meal_lunch"
    const val TYPE_DINNER    = "meal_dinner"
    const val TYPE_RECAP     = "daily_recap"
    const val TYPE_EXPIRY    = "inventory_expiry"

    private const val CODE_BREAKFAST = 10
    private const val CODE_LUNCH     = 11
    private const val CODE_DINNER    = 12
    private const val CODE_RECAP     = 16
    private const val CODE_EXPIRY    = 17

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Setzt alle Alarme passend zu den gespeicherten Einstellungen neu: Mahlzeiten und
     * Tagesrückblick sind getrennt schaltbar, die Zeiten kommen aus [NotificationPrefs].
     */
    fun apply(context: Context, config: NotificationPrefs.Config) {
        if (config.mealReminders) {
            schedule(context, config.breakfastMinutes, TYPE_BREAKFAST, CODE_BREAKFAST)
            schedule(context, config.lunchMinutes, TYPE_LUNCH, CODE_LUNCH)
            schedule(context, config.dinnerMinutes, TYPE_DINNER, CODE_DINNER)
        } else {
            cancel(context, CODE_BREAKFAST); cancel(context, CODE_LUNCH); cancel(context, CODE_DINNER)
        }
        if (config.dailyRecap) schedule(context, config.recapMinutes, TYPE_RECAP, CODE_RECAP)
        else cancel(context, CODE_RECAP)
        if (config.expiryAlert) schedule(context, config.expiryMinutes, TYPE_EXPIRY, CODE_EXPIRY)
        else cancel(context, CODE_EXPIRY)
    }

    /** Liest die Einstellungen im Hintergrund und wendet sie an (Boot, App-Start, Toggle). */
    fun applyFromPrefs(context: Context) {
        val appContext = context.applicationContext
        scope.launch { apply(appContext, NotificationPrefs.load(appContext)) }
    }

    private fun intentFor(context: Context, type: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, NotificationReceiver::class.java).apply { putExtra("type", type) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun schedule(context: Context, minutesOfDay: Int, type: String, code: Int) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutesOfDay / 60)
            set(Calendar.MINUTE, minutesOfDay % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (before(Calendar.getInstance())) add(Calendar.DAY_OF_YEAR, 1)
        }
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            .setRepeating(
                AlarmManager.RTC_WAKEUP, cal.timeInMillis,
                AlarmManager.INTERVAL_DAY, intentFor(context, type, code)
            )
    }

    private fun cancel(context: Context, code: Int) {
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            .cancel(intentFor(context, "", code))
    }

    fun cancelAll(context: Context) {
        listOf(CODE_BREAKFAST, CODE_LUNCH, CODE_DINNER, CODE_RECAP, CODE_EXPIRY)
            .forEach { cancel(context, it) }
    }
}
