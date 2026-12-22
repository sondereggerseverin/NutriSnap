package ch.nutrisnap.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import ch.nutrisnap.app.MainActivity
import ch.nutrisnap.app.R
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.domain.SharedContent

object NotificationHelper {

    const val CHANNEL_REMINDERS = "nutrisnap_reminders"
    const val CHANNEL_DAILY     = "nutrisnap_daily"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            listOf(
                NotificationChannel(CHANNEL_REMINDERS, "Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Mahlzeiten-Erinnerungen" },
                NotificationChannel(CHANNEL_DAILY, "Tagesrückblick", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Abendliche Zusammenfassung" }
            ).forEach { manager.createNotificationChannel(it) }
        }
    }

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    /** Antippen öffnet direkt das Hinzufügen für diese Mahlzeit. */
    fun showMealReminder(context: Context, meal: MealType, mealName: String, id: Int) {
        val add = Intent(Intent.ACTION_VIEW, Uri.parse(SharedContent.quickAddLink(meal)), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        notify(context, id, CHANNEL_REMINDERS,
            "Zeit für $mealName!",
            "Noch nichts erfasst – kurz eintragen?",
            PendingIntent.getActivity(context, id, add, PendingIntent.FLAG_IMMUTABLE))
    }

    fun showDailyRecap(context: Context, calories: Int, goal: Int, protein: Int, isToday: Boolean) {
        // Lob nur, wenn das Ziel getroffen ist: «Super gemacht» kam früher auch bei 0 erfassten kcal.
        val onTarget = goal > 0 && calories in (goal * 9 / 10)..(goal * 11 / 10)
        notify(context, 200, CHANNEL_DAILY,
            when {
                !isToday -> "Rückblick auf gestern"
                onTarget -> "Tagesziel getroffen"
                else     -> "Dein Tagesrückblick"
            },
            if (calories <= 0) "Noch nichts erfasst. Kurz nachtragen?"
            else "$calories von $goal kcal · $protein g Protein",
            openAppIntent(context))
    }

    /** Vorrat laeuft ab: bisher nur sichtbar, wenn man den Inventar-Tab geoeffnet hat. */
    fun showExpiryAlert(context: Context, title: String, text: String) {
        notify(context, 300, CHANNEL_REMINDERS, title, text, openAppIntent(context))
    }

    private fun notify(
        context: Context, id: Int, channel: String,
        title: String, text: String,
        pendingIntent: PendingIntent? = null
    ) {
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        pendingIntent?.let { builder.setContentIntent(it) }
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, builder.build())
    }
}
