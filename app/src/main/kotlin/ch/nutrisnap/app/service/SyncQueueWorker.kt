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
        SyncStatusHolder.setPending(remaining)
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
         * Merkt eine fehlgeschlagene Operation dauerhaft vor und plant den Worker.
         * Die Repositories kennen dadurch weder Datenbank-Instanz noch WorkManager.
         */
        fun enqueue(
            entity: SyncEntity,
            operation: SyncOperation,
            localId: String,
            error: String?
        ) {
            val ctx = appContext ?: return
            scope.launch {
                runCatching {
                    val db = NutriDatabase.getInstance(ctx)
                    SyncOutbox.enqueue(db, entity, operation, localId, error)
                    SyncStatusHolder.setPending(db.syncQueueDao().pendingCountOnce())
                }.onFailure { Log.e(TAG, "Outbox-Eintrag fehlgeschlagen", it) }
                schedule(ctx)
            }
        }

        /**
         * Direkter Push war erfolgreich: eine eventuell noch vorgemerkte Operation für
         * denselben Datensatz ist damit erledigt. Ohne das zeigt der Chip „1 wartet",
         * bis der Worker das Nächste Mal läuft.
         */
        fun markSynced(entity: SyncEntity, operation: SyncOperation, localId: String) {
            val ctx = appContext ?: return
            scope.launch {
                runCatching {
                    val db = NutriDatabase.getInstance(ctx)
                    db.syncQueueDao().deleteFor(entity.name, localId, operation.name)
                    SyncStatusHolder.setPending(db.syncQueueDao().pendingCountOnce())
                }
            }
        }

        /** Nach einem Erfolg oder beim Start: Zähler im Sync-Chip nachziehen. */
        fun refreshPendingCount() {
            val ctx = appContext ?: return
            scope.launch {
                runCatching {
                    SyncStatusHolder.setPending(
                        NutriDatabase.getInstance(ctx).syncQueueDao().pendingCountOnce()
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
