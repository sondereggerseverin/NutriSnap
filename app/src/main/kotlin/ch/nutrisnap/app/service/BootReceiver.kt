package ch.nutrisnap.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.nutrisnap.app.widget.WidgetUpdater

/** Alarme gehen beim Neustart verloren und stehen nach einem Wechsel der Zeitzone falsch. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
            NotificationScheduler.applyFromPrefs(context)
            WidgetUpdater.scheduleMidnightRefresh(context)
            WidgetUpdater.requestUpdate(context)
        }
    }
}
