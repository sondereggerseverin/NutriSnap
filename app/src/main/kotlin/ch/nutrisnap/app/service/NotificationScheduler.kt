package ch.nutrisnap.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Plant jede Erinnerung einzeln; [NotificationReceiver] stellt beim Auslösen die nächste.
 * Ein täglich wiederholter Alarm (setRepeating) wäre einfacher, aber Android darf ihn um bis zu
 * 18 Stunden verschieben: Die Mittagserinnerung kam dann abends oder gar nicht.
 */
object NotificationScheduler {

    const val TYPE_BREAKFAST = "meal_breakfast"
    const val TYPE_LUNCH     = "meal_lunch"
    const val TYPE_DINNER    = "meal_dinner"
    const val TYPE_RECAP     = "daily_recap"
    const val TYPE_EXPIRY    = "inventory_expiry"

    const val EXTRA_TYPE = "type"
    /** Tag, für den die Erinnerung geplant war: Im Ruhezustand kann sie erst nach Mitternacht ankommen. */
    const val EXTRA_DAY = "day"

    private val codes = mapOf(
        TYPE_BREAKFAST to 10, TYPE_LUNCH to 11, TYPE_DINNER to 12, TYPE_RECAP to 16, TYPE_EXPIRY to 17
    )

    /** Genauer als zehn Minuten geht nur mit dem Sonderrecht für exakte Alarme. */
    private const val WINDOW_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Plant alles neu, passend zu den gespeicherten Einstellungen (Start, Neustart, Zeitzone, Änderung). */
    fun applyFromPrefs(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            val config = NotificationPrefs.load(appContext)
            codes.keys.forEach { plan(appContext, config, it, ZonedDateTime.now()) }
        }
    }

    /**
     * Plant nur die eben ausgelöste Erinnerung für den nächsten Tag. Die anderen bleiben, wie sie
     * sind: Eine, die gleichzeitig fällig ist, würde sonst auf morgen verschoben.
     */
    suspend fun planNext(context: Context, type: String) {
        if (type in codes) plan(context, NotificationPrefs.load(context), type, ZonedDateTime.now().plusHours(1))
    }

    private fun plan(context: Context, config: NotificationPrefs.Config, type: String, after: ZonedDateTime) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val minutes = minutesOf(type, config)
        if (minutes == null) {
            alarms.cancel(intentFor(context, type, null))
            return
        }
        val at = nextAt(minutes, after)
        alarms.setWindow(
            AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), WINDOW_MS,
            intentFor(context, type, at.toLocalDate())
        )
    }

    /** Uhrzeit in Minuten nach Mitternacht, null = ausgeschaltet. */
    private fun minutesOf(type: String, config: NotificationPrefs.Config): Int? = when (type) {
        TYPE_BREAKFAST -> config.breakfastMinutes.takeIf { config.mealReminders }
        TYPE_LUNCH     -> config.lunchMinutes.takeIf { config.mealReminders }
        TYPE_DINNER    -> config.dinnerMinutes.takeIf { config.mealReminders }
        TYPE_RECAP     -> config.recapMinutes.takeIf { config.dailyRecap }
        else           -> config.expiryMinutes.takeIf { config.expiryAlert }
    }

    /** Das nächste Mal nach [after], an dem die Uhr [minutesOfDay] zeigt – auch über die Zeitumstellung hinweg. */
    internal fun nextAt(minutesOfDay: Int, after: ZonedDateTime): ZonedDateTime {
        val time = LocalTime.of(minutesOfDay / 60, minutesOfDay % 60)
        val today = after.toLocalDate().atTime(time).atZone(after.zone)
        return if (today.isAfter(after)) today else after.toLocalDate().plusDays(1).atTime(time).atZone(after.zone)
    }

    private fun intentFor(context: Context, type: String, day: LocalDate?): PendingIntent =
        PendingIntent.getBroadcast(
            context, codes.getValue(type),
            Intent(context, NotificationReceiver::class.java)
                .putExtra(EXTRA_TYPE, type)
                .putExtra(EXTRA_DAY, day?.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
