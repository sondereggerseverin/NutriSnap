package ch.nutrisnap.app.data.repository

import android.util.Log
import ch.nutrisnap.app.data.db.HealthConnectDao
import ch.nutrisnap.app.data.model.HealthConnectCache
import ch.nutrisnap.app.domain.ActiveCalorieEstimator
import ch.nutrisnap.app.health.HealthConnectManager
import ch.nutrisnap.app.health.exerciseMets
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val TAG = "HealthConnectRepo"

class HealthConnectRepository(
    private val manager: HealthConnectManager,
    private val dao: HealthConnectDao,
    private val profileRepo: UserProfileRepository
) {
    /**
     * Entscheidet, ob ein Tag erneut von Health Connect / Samsung Health gelesen werden muss.
     * Wichtig: Früher wurde nur bei steps==0 nachgeladen — dadurch blieben Tage mit
     * Schritten, aber ohne Aktivitätskalorien (oder mit null nach Schema-Migration)
     * dauerhaft leer. Zusätzlich werden die letzten [RECENT_REFRESH_DAYS] Tage immer
     * aktualisiert, weil Samsung Health Daten oft verzögert schreibt.
     */
    private fun needsResync(existing: HealthConnectCache?, date: LocalDate, today: LocalDate): Boolean {
        if (existing == null) return true
        // Aktuelle Tage: HC/Samsung schreiben Aktivitätsdaten oft erst Stunden später
        if (!date.isBefore(today.minusDays(RECENT_REFRESH_DAYS.toLong()))) return true
        // Fehlende Aktivitätskalorien nachträglich nachziehen
        if (existing.activeCaloriesKcal == null) return true
        return false
    }

    companion object {
        /** Wie viele der letzten Tage bei jedem Sync zwingend neu gelesen werden. */
        const val RECENT_REFRESH_DAYS = 7
    }

    fun getTodayData(): Flow<HealthConnectCache?> = dao.getCacheForDate(LocalDate.now())
    fun getLast7Days(): Flow<List<HealthConnectCache>> = dao.getLast7Days()
    fun getLast30Days(): Flow<List<HealthConnectCache>> = dao.getLast30Days()

    /** Beliebiger Zeitraum aus dem lokalen Cache (Tages-/Wochen-/Monatsansicht, Kalender). */
    fun getRange(from: LocalDate, to: LocalDate): Flow<List<HealthConnectCache>> =
        dao.getRange(from, to)

    /**
     * Stellt sicher, dass [from]..[to] im Cache vorhanden ist, bevor die UI ihn liest.
     * Fragt Health Connect nur für Tage ab, die noch fehlen oder nur mit steps == 0
     * gecached sind (gleiche Heuristik wie [syncHistorical]). Braucht für Tage älter
     * als 30 Tage die PERMISSION_READ_HEALTH_DATA_HISTORY-Berechtigung — ohne sie
     * liefert Health Connect für diese Tage einfach nichts zurück (kein Crash).
     */
    suspend fun ensureRangeSynced(from: LocalDate, to: LocalDate): Result<Int> = runCatching {
        val today = LocalDate.now()
        val cappedTo = if (to.isAfter(today)) today else to
        if (from.isAfter(cappedTo)) return@runCatching 0

        val cached = dao.getRangeOnce(from, cappedTo).associateBy { it.date }
        val missingDays = generateSequence(from) { d -> d.plusDays(1) }
            .takeWhile { !it.isAfter(cappedTo) }
            .filter { needsResync(cached[it], it, today) }
            .toList()
        if (missingDays.isEmpty()) return@runCatching 0
        Log.d(TAG, "ensureRangeSynced: ${missingDays.size} day(s) to refresh in $from..$cappedTo")

        val weightFrom = from.atStartOfDay(ZoneId.systemDefault()).toInstant()
        val weightTo = cappedTo.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()
        val weightMap = runCatching { manager.getWeightForRange(weightFrom, weightTo) }
            .getOrDefault(emptyMap())

        var synced = 0
        for (date in missingDays) {
            val steps = runCatching { manager.getStepsForDay(date) }.getOrDefault(0L)
            val calories = runCatching { estimateActiveKcal(date, steps) }.getOrDefault(null)
            val sleep = runCatching { manager.getSleepForNight(date) }.getOrDefault(0L)
            val weight = weightMap[date] ?: cached[date]?.weightKg

            val prev = cached[date]
            storeIfChanged(
                prev,
                HealthConnectCache(
                    date = date,
                    steps = steps,
                    // null von HC nicht über vorhandene Werte drüberbügeln (transiente Fehler)
                    activeCaloriesKcal = calories ?: prev?.activeCaloriesKcal,
                    weightKg = weight,
                    sleepMinutes = if (sleep > 0L) sleep else (prev?.sleepMinutes ?: 0L),
                    avgHeartRateBpm = prev?.avgHeartRateBpm
                )
            )
            synced++
        }
        Log.d(TAG, "ensureRangeSynced: wrote $synced day(s)")
        synced
    }

    /**
     * Aktiv-kcal (netto, ohne Grundumsatz) eines Tages, berechnet aus Garmin-Rohdaten:
     * Training über MET, restliche Schritte (ausserhalb von Trainings) als Gehen.
     * Schritte innerhalb eines Trainings zählen nur über dessen MET (keine Doppelzählung).
     * null = Garmin hat für den Tag nichts geschrieben; wirft, wenn Gewicht/Grösse im Profil fehlen.
     */
    private suspend fun estimateActiveKcal(date: LocalDate, steps: Long): Double? {
        val profile = profileRepo.get().first()
        val sessions = manager.getExerciseSessionsForDay(date)
        if (steps == 0L && sessions.isEmpty()) return null

        val sessionSteps = sessions.sumOf { manager.getStepsBetween(it.start, it.end) }
        val walking = ActiveCalorieEstimator.walkingKcal(
            (steps - sessionSteps).coerceAtLeast(0L), profile.heightCm, profile.weightKg
        )
        val training = sessions.sumOf {
            ActiveCalorieEstimator.sessionKcal(
                exerciseMets(it.exerciseType),
                profile.weightKg,
                Duration.between(it.start, it.end).toMinutes().toDouble()
            )
        }
        return walking + training
    }

    suspend fun syncToday(): Result<HealthConnectCache> = runCatching {
        coroutineScope {
                val steps = async {
                runCatching { manager.getTodaysSteps().firstOrNull() ?: 0L }.getOrDefault(0L)
            }
            val calories = async {
                runCatching { LocalDate.now().let { estimateActiveKcal(it, manager.getStepsForDay(it)) } }
                    .onFailure { Log.e(TAG, "syncToday: calories fetch failed", it) }
                    .getOrDefault(null)
            }
            val weight = async {
                runCatching {
                    val today = LocalDate.now()
                    val start = today.atStartOfDay(ZoneId.systemDefault()).toInstant()
                    val end = java.time.Instant.now()
                    manager.getWeightForRange(start, end)[today]
                }.getOrDefault(null)
            }
            val sleep = async {
                runCatching { manager.getLastNightSleep().firstOrNull() ?: 0L }.getOrDefault(0L)
            }
            val heartRate = async {
                runCatching { manager.getTodaysAvgHeartRate().firstOrNull() }.getOrDefault(null)
            }

            val cache = HealthConnectCache(
                date = LocalDate.now(),
                steps = steps.await(),
                activeCaloriesKcal = calories.await(),
                weightKg = weight.await(),
                sleepMinutes = sleep.await(),
                avgHeartRateBpm = heartRate.await()
            )
            dao.insertOrUpdate(cache)
            // War vorher 30 Tage — der Cache ist jetzt auch die Datenquelle fuer die
            // Monats-/Kalenderansicht in der Analyse, daher deutlich laenger behalten.
            dao.deleteOlderThan(LocalDate.now().minusDays(400))
            cache
        }
    }

    /**
     * Syncs historical data for the last [days] days (default 180 ≈ 6 Monate).
     * Lädt Tage nach, bei denen Aktivitätskalorien fehlen, und aktualisiert die
     * letzten RECENT_REFRESH_DAYS immer (verspätete HC/Samsung-Writes).
     * Für Daten älter als ~30 Tage braucht der Nutzer die Health-Connect-
     * History-Permission — ohne sie liefert HC schlicht nichts.
     */
    suspend fun syncHistorical(days: Int = 180): Result<Int> = runCatching {
        val today = LocalDate.now()
        // Fetch all weight data in one API call for efficiency
        val weightFrom = today.minusDays(days.toLong())
            .atStartOfDay(ZoneId.systemDefault()).toInstant()
        val weightMap = runCatching {
            manager.getWeightForRange(weightFrom, Instant.now())
        }.getOrDefault(emptyMap())

        val cached = dao.getRangeOnce(today.minusDays(days.toLong()), today).associateBy { it.date }
        var synced = 0
        for (i in 1..days) {
            val date = today.minusDays(i.toLong())
            val existing = cached[date]
            // Nachträglich: auch Tage ohne Aktivitätskalorien oder aktuelle Tage neu laden
            if (!needsResync(existing, date, today)) continue

            val steps = runCatching { manager.getStepsForDay(date) }.getOrDefault(0L)
            val calories = runCatching { estimateActiveKcal(date, steps) }.getOrDefault(null)
            val sleep = runCatching { manager.getSleepForNight(date) }.getOrDefault(0L)
            val weight = weightMap[date] ?: existing?.weightKg

            val cache = HealthConnectCache(
                date = date,
                steps = steps,
                activeCaloriesKcal = calories ?: existing?.activeCaloriesKcal,
                weightKg = weight,
                sleepMinutes = if (sleep > 0L) sleep else (existing?.sleepMinutes ?: 0L),
                avgHeartRateBpm = existing?.avgHeartRateBpm
            )
            storeIfChanged(existing, cache)
            synced++
        }
        Log.d(TAG, "syncHistorical($days): wrote $synced day(s)")
        synced
    }

    /** Jedes Schreiben lässt alle offenen Ansichten neu rechnen, meist hat sich an alten Tagen nichts geändert. */
    private suspend fun storeIfChanged(old: HealthConnectCache?, new: HealthConnectCache) {
        if (old == null || new.copy(lastUpdated = old.lastUpdated) != old) dao.insertOrUpdate(new)
    }

    suspend fun hasPermissions(): Boolean = manager.hasAllPermissions()

    suspend fun hasHistoryPermission(): Boolean = manager.hasHistoryPermission()
}
