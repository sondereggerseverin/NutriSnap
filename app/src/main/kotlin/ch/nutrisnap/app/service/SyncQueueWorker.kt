package ch.nutrisnap.app.service

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.supabase.SyncOutbox
import ch.nutrisnap.app.data.supabase.SyncStatusHolder
import ch.nutrisnap.app.data.db.entity.SyncEntity
import ch.nutrisnap.app.data.db.entity.SyncOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Arbeitet die Sync-Outbox ab, sobald wieder Netz da ist – auch wenn die App
 * zwischenzeitlich geschlossen wurde. Absichtlich ohne Hilt-Injection: die App
 * konfiguriert keine `HiltWorkerFactory`, und der Worker braucht nur die Datenbank.
 */
class SyncQueueWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val db = NutriDatabase.getInstance(applicationContext)
        val remaining = runCatching { SyncOutbox.drain(db) }
            .onFailure { Log.e(TAG, "Outbox-Durchlauf abgebrochen", it) }
            .getOrElse { return Result.retry() }
        runCatching { SyncStatusHolder.setPending(db.syncQueueDao().failedCountOnce()) }
        return if (remaining > 0) Result.retry() else Result.success()
    }

    companion object {
        private const val TAG = "NutriSync"
        private const val WORK_NAME = "sync_outbox"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var appContext: Context? = null

        /** Aus `NutriSnapApplication.onCreate`. Ohne das kann die Outbox nichts vormerken. */
        fun init(context: Context) {
            appContext = context.applicationContext
            refreshPendingCount()
            schedule(context)
        }

        /**
         * Merkt eine Änderung dauerhaft vor, bevor sie gesendet wird.
         * Die Repositories kennen dadurch weder Datenbank-Instanz noch WorkManager.
         * @return Queue-ID, oder null wenn die App noch nicht initialisiert ist
         */
        suspend fun record(entity: SyncEntity, operation: SyncOperation, localId: String): Long? {
            val ctx = appContext ?: return null
            return runCatching { SyncOutbox.record(NutriDatabase.getInstance(ctx), entity, operation, localId) }
                .onFailure { Log.e(TAG, "Outbox-Eintrag fehlgeschlagen", it) }
                .getOrNull()
        }

        /**
         * Merkt viele Löschungen auf einmal vor und startet den Worker. Vor dem lokalen Löschen
         * aufrufen: sonst holt ein Abgleich dazwischen die Einträge aus der Cloud zurück.
         */
        suspend fun recordDeletes(entity: SyncEntity, localIds: List<String>) {
            val ctx = appContext ?: return
            if (localIds.isEmpty()) return
            SyncOutbox.recordDeletes(NutriDatabase.getInstance(ctx), entity, localIds)
            scheduleImmediate(ctx)
        }

        /** false: bereits gesendet oder durch eine neuere Änderung am selben Datensatz ersetzt. */
        suspend fun isQueued(queueId: Long): Boolean {
            val ctx = appContext ?: return true
            return NutriDatabase.getInstance(ctx).syncQueueDao().exists(queueId)
        }

        /** Direkter Push war erfolgreich. */
        suspend fun complete(queueId: Long) {
            val ctx = appContext ?: return
            runCatching {
                val dao = NutriDatabase.getInstance(ctx).syncQueueDao()
                dao.deleteById(queueId)
                SyncStatusHolder.setPending(dao.failedCountOnce())
            }
        }

        /** Direkter Push endgültig gescheitert: ab jetzt übernimmt der Worker. */
        suspend fun fail(queueId: Long, message: String) {
            val ctx = appContext ?: return
            runCatching {
                val dao = NutriDatabase.getInstance(ctx).syncQueueDao()
                dao.markFailed(queueId, attempts = 1, error = message, nextAttemptAt = 0L)
                SyncStatusHolder.setPending(dao.failedCountOnce())
            }.onFailure { Log.e(TAG, "Outbox-Eintrag konnte nicht aktualisiert werden", it) }
            schedule(ctx)
        }

        /** Nach einem Erfolg oder beim Start: Zähler im Sync-Chip nachziehen. */
        fun refreshPendingCount() {
            val ctx = appContext ?: return
            scope.launch {
                runCatching {
                    SyncStatusHolder.setPending(
                        NutriDatabase.getInstance(ctx).syncQueueDao().failedCountOnce()
                    )
                }
            }
        }

        /** Tap auf „N warten" im Sync-Chip. */
        fun retryNow() {
            val ctx = appContext ?: return
            scope.launch {
                runCatching {
                    NutriDatabase.getInstance(ctx).syncQueueDao().forceAllDue()
                }
                scheduleImmediate(ctx)
            }
        }

        /**
         * KEEP statt REPLACE: jeder einzelne fehlgeschlagene Push würde sonst den
         * laufenden Backoff zurücksetzen und die Queue in einer Dauerschleife halten.
         */
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncQueueWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            runCatching {
                WorkManager.getInstance(context)
                    .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
            }.onFailure { Log.e(TAG, "Outbox-Worker konnte nicht geplant werden", it) }
        }

        /** „Jetzt erneut versuchen“: laufenden Backoff verwerfen und sofort starten. */
        fun scheduleImmediate(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncQueueWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            runCatching {
                WorkManager.getInstance(context)
                    .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
            }.onFailure { Log.e(TAG, "Outbox-Worker konnte nicht gestartet werden", it) }
        }
    }
}
