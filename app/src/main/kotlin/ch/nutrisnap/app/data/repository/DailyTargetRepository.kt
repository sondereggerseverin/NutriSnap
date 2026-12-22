package ch.nutrisnap.app.data.repository

import android.content.Context
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.domain.AdaptiveTdeeCalculator
import ch.nutrisnap.app.domain.DailyTargetCalculator
import ch.nutrisnap.app.domain.DayTarget
import ch.nutrisnap.app.domain.GoalMode
import ch.nutrisnap.app.domain.TargetHistory
import ch.nutrisnap.app.domain.TargetSettings
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.KEY_AGGRESSIVE_SPORT_DAY
import ch.nutrisnap.app.ui.theme.KEY_GOAL_MODE
import ch.nutrisnap.app.ui.theme.KEY_MIN_TARGET_KCAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * Einzige Quelle für das Tagesziel. Früher rechneten Start, Tagebuch, Widget, Analyse,
 * Statistik, Coach, Rückblick und PDF jeweils selbst und zeigten verschiedene Zahlen.
 */
class DailyTargetRepository(context: Context, private val db: NutriDatabase) {
    private val appContext = context.applicationContext
    private val diaryRepo = DiaryRepository(db)
    private val profileRepo = UserProfileRepository(db)

    private val settings: Flow<TargetSettings> = appContext.notifDataStore.data
        .map { p ->
            TargetSettings(
                mode = p[KEY_GOAL_MODE]?.let { runCatching { GoalMode.valueOf(it) }.getOrNull() }
                    ?: GoalMode.ADAPTIVE,
                minTargetKcal = (p[KEY_MIN_TARGET_KCAL] ?: AdaptiveTdeeCalculator.SAFETY_FLOOR_KCAL.toInt())
                    .coerceIn(DailyTargetCalculator.MIN_TARGET_LOWER, DailyTargetCalculator.MIN_TARGET_UPPER),
                aggressiveSportDay = p[KEY_AGGRESSIVE_SPORT_DAY] ?: false
            )
        }
        .distinctUntilChanged()

    fun observe(date: LocalDate): Flow<DayTarget> = observeRange(date, date).map { it.getValue(date) }

    fun observeRange(from: LocalDate, to: LocalDate): Flow<Map<LocalDate, DayTarget>> {
        // Vorlauf: Gewicht grosszügig (letzte Wägung kann zurückliegen), Rest wie im Rechenfenster.
        val weightFrom = from.minusDays(90)
        val history = combine(
            db.weightDao().getSince(weightFrom.toString()),
            diaryRepo.getSummaryBetween(from.minusDays(DailyTargetCalculator.TREND_DAYS), to),
            db.healthConnectDao().getRange(weightFrom, to),
            db.manualActivityDao().getSince(from.minusDays(DailyTargetCalculator.ACTIVITY_DAYS).toString())
        ) { weights, summaries, health, manual ->
            TargetHistory(
                weightByDate = AdaptiveTdeeCalculator.mergeWeightByDate(
                    weights.associate { LocalDate.parse(it.dateStr) to it.weightKg },
                    health.mapNotNull { c -> c.weightKg?.let { c.date to it.toFloat() } }.toMap()
                ),
                intakeByDate = summaries.associate { LocalDate.parse(it.dateStr) to it.calories },
                hcActiveByDate = health.mapNotNull { c -> c.activeCaloriesKcal?.let { c.date to it } }.toMap(),
                manualActiveByDate = manual.associate {
                    LocalDate.parse(it.dateStr) to it.activeCaloriesKcal.toDouble()
                }
            )
        }
        return combine(history, profileRepo.get(), settings) { h, profile, s ->
            generateSequence(from) { it.plusDays(1) }
                .takeWhile { !it.isAfter(to) }
                .associateWith { DailyTargetCalculator.compute(it, profile, s, h) }
        }.flowOn(Dispatchers.Default) // Trend- und Aktivitätsfenster je Tag, bis zu 84 Tage am Stück
    }

    suspend fun forDay(date: LocalDate): DayTarget = observe(date).first()

    suspend fun forRange(from: LocalDate, to: LocalDate): Map<LocalDate, DayTarget> =
        observeRange(from, to).first()
}
