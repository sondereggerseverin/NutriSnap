package ch.nutrisnap.app.service

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import ch.nutrisnap.app.ui.screens.settings.KEY_DAILY_RECAP
import ch.nutrisnap.app.ui.screens.settings.KEY_MEAL_REMINDERS
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Erinnerungszeiten als Minuten nach Mitternacht. Früher waren die Zeiten im
 * [NotificationScheduler] hartcodiert und nicht änderbar.
 */
object NotificationPrefs {

    val KEY_TIME_BREAKFAST = intPreferencesKey("notif_time_breakfast")
    val KEY_TIME_LUNCH     = intPreferencesKey("notif_time_lunch")
    val KEY_TIME_DINNER    = intPreferencesKey("notif_time_dinner")
    val KEY_TIME_RECAP     = intPreferencesKey("notif_time_recap")
    val KEY_TIME_EXPIRY    = intPreferencesKey("notif_time_expiry")
    val KEY_EXPIRY_ALERT   = booleanPreferencesKey("expiry_alert")

    const val DEFAULT_BREAKFAST = 8 * 60          // 08:00
    const val DEFAULT_LUNCH     = 12 * 60 + 30    // 12:30
    const val DEFAULT_DINNER    = 18 * 60 + 30    // 18:30
    const val DEFAULT_RECAP     = 21 * 60         // 21:00
    const val DEFAULT_EXPIRY    = 17 * 60 + 45    // 17:45, vor dem Einkauf/Kochen

    data class Config(
        val mealReminders: Boolean = true,
        val dailyRecap: Boolean = true,
        val breakfastMinutes: Int = DEFAULT_BREAKFAST,
        val lunchMinutes: Int = DEFAULT_LUNCH,
        val dinnerMinutes: Int = DEFAULT_DINNER,
        val recapMinutes: Int = DEFAULT_RECAP,
        val expiryAlert: Boolean = true,
        val expiryMinutes: Int = DEFAULT_EXPIRY
    )

    private fun Preferences.toConfig() = Config(
        mealReminders    = this[KEY_MEAL_REMINDERS] ?: true,
        dailyRecap       = this[KEY_DAILY_RECAP] ?: true,
        breakfastMinutes = this[KEY_TIME_BREAKFAST] ?: DEFAULT_BREAKFAST,
        lunchMinutes     = this[KEY_TIME_LUNCH] ?: DEFAULT_LUNCH,
        dinnerMinutes    = this[KEY_TIME_DINNER] ?: DEFAULT_DINNER,
        recapMinutes     = this[KEY_TIME_RECAP] ?: DEFAULT_RECAP,
        expiryAlert      = this[KEY_EXPIRY_ALERT] ?: true,
        expiryMinutes    = this[KEY_TIME_EXPIRY] ?: DEFAULT_EXPIRY
    )

    fun flow(context: Context) = context.notifDataStore.data.map { it.toConfig() }

    suspend fun load(context: Context): Config = context.notifDataStore.data.first().toConfig()

    suspend fun setTime(context: Context, key: Preferences.Key<Int>, minutes: Int) {
        context.notifDataStore.edit { it[key] = minutes.coerceIn(0, 23 * 60 + 59) }
    }

    fun format(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
}
