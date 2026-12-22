package ch.nutrisnap.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

/** Zentrale Stelle, um alle NutriSnap-Widget-Instanzen neu zu laden. Sicher aufrufbar,
 *  auch wenn kein Widget auf dem Homescreen liegt (dann ist updateAll ein No-Op). */
object WidgetUpdater {
    // Eigener Scope statt viewModelScope: wird auch von BroadcastReceivern (Mitternacht,
    // Boot) ausserhalb jeder ViewModel-Lebensdauer aufgerufen.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    /** Einmal aus [ch.nutrisnap.app.NutriSnapApplication] aufrufen. */
    fun init(context: Context) {
        appContext = context.applicationContext
        scheduleMidnightRefresh(context.applicationContext)
        requestUpdate(context.applicationContext)
    }

    fun requestUpdate(context: Context? = null) {
        val appCtx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching { NutriSnapWidget().updateAll(appCtx) }
        }
    }

    private const val MIDNIGHT_ALARM_CODE = 20

    /** Aktualisiert das Widget kurz nach Mitternacht, auch wenn die App nicht offen ist: neuer Tag,
     *  neues Tagesziel. Jeder Alarm plant den nächsten; setRepeating dürfte Android um bis zu
     *  18 Stunden verschieben, und das Widget zeigte den halben Tag die Werte von gestern.
     *  Ohne Aufwecken: Schläft das Handy, genügt es, sobald der Bildschirm wieder angeht. */
    fun scheduleMidnightRefresh(context: Context) {
        val intent = Intent(context, MidnightRefreshReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context, MIDNIGHT_ALARM_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 5)
        }
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            .setWindow(AlarmManager.RTC, cal.timeInMillis, 10 * 60_000L, pi)
    }
}

class MidnightRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WidgetUpdater.scheduleMidnightRefresh(context)
        WidgetUpdater.requestUpdate(context)
    }
}
