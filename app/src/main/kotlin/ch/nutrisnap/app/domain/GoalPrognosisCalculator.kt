package ch.nutrisnap.app.domain

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.repository.UserProfileRepository
import ch.nutrisnap.app.data.repository.WeightRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

// ============================================================
// FEATURE 3: Ziel-Prognose mit Live-Nachjustierung
//
// Integration:
//  1. GoalPrognosisViewModel (unten, manuell instanziiert wie HomeViewModel — kein Hilt)
//     im Stats-/Dashboard-Screen einbinden.
//  2. Zielgewicht und Wochenziel stehen unter Mehr → Profil & Ziele.
//  3. Abweichung vom Original-Entwurf: Es gab keine fertige API für "kg/Woche-Trend"
//     (AdaptiveTdeeCalculator.computeTrendTdee() liefert eine TDEE-Schätzung in kcal, keine
//     Gewichtsänderungsrate) — die wöchentliche Rate wird hier separat und mit derselben
//     Rausch-Dämpfung wie computeTrendTdee (erste/letzte 2 Einträge mitteln) berechnet.
// ============================================================

data class GoalPrognosis(
    val estimatedGoalDate: LocalDate,
    val daysRemaining: Long,
    val actualWeeklyRateKg: Double,
    val targetWeeklyRateKg: Double,
    val isOnTrack: Boolean,
    val suggestedKcalAdjustment: Int,
    val previousEstimatedDate: LocalDate?,
    val daysEarlierOrLater: Long,      // positiv = früher, negativ = später
    /** Gewicht steht still oder läuft vom Ziel weg; das Datum gilt dann fürs Wunschtempo. */
    val isStalled: Boolean = false
)

class GoalPrognosisCalculator(
    private val weightRepository: WeightRepository,
    private val userProfileRepository: UserProfileRepository,
    /** Wägungen aus Health Connect (Waage) im Trendfenster. */
    private val healthWeights: suspend () -> Map<LocalDate, Float> = { emptyMap() }
) {
    /** Vorzeichen wie das Gewicht: negativ = abnehmen, positiv = zunehmen. */
    data class Pace(
        val daysRemaining: Long,
        val actualRateKg: Double,
        val targetRateKg: Double,
        val isOnTrack: Boolean,
        val isStalled: Boolean,
        val kcalAdjustment: Int
    )

    companion object {
        const val DEFAULT_WEEKLY_KG = 0.5
        private const val MIN_RATE_KG = 0.05

        /** Rechnet in beide Richtungen; null, wenn das Zielgewicht erreicht ist. */
        fun project(currentKg: Double, targetKg: Double, weeklyGoalKg: Double, actualWeeklyRate: Double?): Pace? {
            val remaining = targetKg - currentKg
            if (abs(remaining) < 0.1) return null
            val direction = if (remaining > 0) 1.0 else -1.0
            val targetRate = direction * abs(weeklyGoalKg)
            val actual = actualWeeklyRate ?: targetRate
            val stalled = actual * direction < MIN_RATE_KG
            val weeks = abs(remaining / if (stalled) targetRate else actual)
            val onTrack = abs(actual - targetRate) <= ON_TRACK_TOLERANCE_KG_PER_WEEK
            return Pace(
                daysRemaining = (weeks * 7).toLong(),
                actualRateKg = actual,
                targetRateKg = targetRate,
                isOnTrack = onTrack && !stalled,
                isStalled = stalled,
                kcalAdjustment = if (onTrack) 0 else ((targetRate - actual) * KCAL_PER_KG_FAT / 7).toInt()
            )
        }

        const val KCAL_PER_KG_FAT = 7700.0
        const val ON_TRACK_TOLERANCE_KG_PER_WEEK = 0.15
        const val TREND_WINDOW_DAYS = 28
        const val MIN_TREND_ENTRIES = 4
    }

    suspend fun calculatePrognosis(): GoalPrognosis? {
        val profile = userProfileRepository.get().first()
        val targetWeight = profile.targetWeightKg ?: return null
        val merged = AdaptiveTdeeCalculator.mergeWeightByDate(
            weightRepository.getRecent(TREND_WINDOW_DAYS).first()
                .associate { LocalDate.parse(it.dateStr) to it.weightKg },
            healthWeights()
        )
        val currentWeight = merged.maxByOrNull { it.key }?.value
            ?: weightRepository.getLatest()?.weightKg ?: return null
        val pace = project(
            currentKg = currentWeight.toDouble(),
            targetKg = targetWeight.toDouble(),
            weeklyGoalKg = profile.weeklyTargetLossKg?.takeIf { it > 0f }?.toDouble() ?: DEFAULT_WEEKLY_KG,
            actualWeeklyRate = computeActualWeeklyRate(merged)
        ) ?: return null

        val estimatedDate = LocalDate.now().plusDays(pace.daysRemaining)

        val previousPrognosis = profile.lastPrognosisDateStr?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val daysEarlierOrLater = previousPrognosis?.let {
            ChronoUnit.DAYS.between(estimatedDate, it)
        } ?: 0L

        // Nur bei Änderung schreiben: die Prognose beobachtet das Profil und würde sich sonst selbst auslösen.
        if (profile.lastPrognosisDateStr != estimatedDate.toString()) {
            userProfileRepository.update(profile.copy(lastPrognosisDateStr = estimatedDate.toString()))
        }

        return GoalPrognosis(
            estimatedGoalDate = estimatedDate,
            daysRemaining = ChronoUnit.DAYS.between(LocalDate.now(), estimatedDate),
            actualWeeklyRateKg = pace.actualRateKg,
            targetWeeklyRateKg = pace.targetRateKg,
            isOnTrack = pace.isOnTrack,
            suggestedKcalAdjustment = pace.kcalAdjustment,
            previousEstimatedDate = previousPrognosis,
            daysEarlierOrLater = daysEarlierOrLater,
            isStalled = pace.isStalled
        )
    }

    /** kg/Woche (negativ = Abnahme), aus den ersten/letzten 2 Gewichtseinträgen gemittelt
     *  (gleiche Rausch-Dämpfung wie AdaptiveTdeeCalculator.computeTrendTdee). Null, wenn
     *  zu wenige bzw. zu eng beieinanderliegende Einträge für einen belastbaren Trend da sind. */
    private fun computeActualWeeklyRate(weights: Map<LocalDate, Float>): Double? {
        if (weights.size < MIN_TREND_ENTRIES) return null
        val sorted = weights.toSortedMap()
        val spanDays = ChronoUnit.DAYS.between(sorted.firstKey(), sorted.lastKey())
        if (spanDays < MIN_TREND_ENTRIES - 1) return null

        val values = sorted.values.toList()
        val changeKg = values.takeLast(2).average() - values.take(2).average()
        return changeKg / (spanDays / 7.0)
    }
}

// ============================================================
// ViewModel — manuell instanziiert wie HomeViewModel (kein Hilt im Projekt)
// ============================================================

class GoalPrognosisViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val profileRepo = UserProfileRepository(db)
    private val weightRepo = WeightRepository(db)
    private val calculator = GoalPrognosisCalculator(weightRepo, profileRepo) {
        val today = LocalDate.now()
        db.healthConnectDao()
            .getRangeOnce(today.minusDays(GoalPrognosisCalculator.TREND_WINDOW_DAYS - 1L), today)
            .mapNotNull { c -> c.weightKg?.let { c.date to it.toFloat() } }
            .toMap()
    }

    private val _prognosis = MutableStateFlow<GoalPrognosis?>(null)
    val prognosis: StateFlow<GoalPrognosis?> = _prognosis.asStateFlow()

    init {
        // Neu rechnen, sobald Ziel, Tempo oder Gewicht geändert wurden.
        viewModelScope.launch {
            combine(
                profileRepo.get().map { it.targetWeightKg to it.weeklyTargetLossKg },
                weightRepo.getRecent(GoalPrognosisCalculator.TREND_WINDOW_DAYS)
            ) { goal, weights -> goal to weights }
                .distinctUntilChanged()
                .collect { _prognosis.value = calculator.calculatePrognosis() }
        }
    }
}
