package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.repository.UserProfile
import java.time.LocalDate
import kotlin.math.roundToInt

/** Wie das Tagesziel zustande kommt (Einstellung unter „Profil & Ziele"). */
enum class GoalMode { ADAPTIVE, FIXED }

data class TargetSettings(
    val mode: GoalMode = GoalMode.ADAPTIVE,
    /** Untergrenze für das adaptive Ziel. */
    val minTargetKcal: Int = AdaptiveTdeeCalculator.SAFETY_FLOOR_KCAL.toInt(),
    val aggressiveSportDay: Boolean = false
)

/** Rohdaten, aus denen sich das Ziel jedes Tages im geladenen Zeitraum berechnen lässt. */
data class TargetHistory(
    /** Manuelle Wägungen und Health Connect zusammengeführt. */
    val weightByDate: Map<LocalDate, Float> = emptyMap(),
    val intakeByDate: Map<LocalDate, Float> = emptyMap(),
    val hcActiveByDate: Map<LocalDate, Double> = emptyMap(),
    val manualActiveByDate: Map<LocalDate, Double> = emptyMap()
)

/** Das eine Tagesziel, das alle Screens, Widget, Erinnerung, Coach und PDF anzeigen. */
data class DayTarget(
    val date: LocalDate,
    /** Endgültiges Budget des Tages, Aktivität ist bereits enthalten. */
    val kcal: Int,
    val proteinG: Float,
    val carbsG: Float,
    val fatG: Float,
    val mode: GoalMode,
    /** Kalorienziel aus dem Profil, ohne Anpassung. */
    val profileKcal: Int,
    /** Verbrauch des Tages ohne Defizit/Aufschlag. */
    val maintenanceKcal: Int,
    /** Rechenweg; null bei fixem Ziel oder unvollständigem Profil. */
    val adaptive: AdaptiveCalorieTarget?,
    /** Aktivität (Health Connect + manuell). */
    val activeKcal: Double,
    val manualActiveKcal: Double?,
    val weightByDate: Map<LocalDate, Float>
)

object DailyTargetCalculator {

    const val TREND_DAYS = 21L
    const val ACTIVITY_DAYS = 30L
    const val MIN_TARGET_LOWER = 1200
    const val MIN_TARGET_UPPER = 4000

    /** Anteil einer kcal-Abweichung vom Profilziel, der über Kohlenhydrate läuft. */
    private const val CARB_SHARE = 0.8f
    private const val MIN_CARBS_G = 50f
    private const val MIN_FAT_G = 40f

    fun compute(
        date: LocalDate,
        profile: UserProfile,
        settings: TargetSettings,
        history: TargetHistory,
        today: LocalDate = LocalDate.now()
    ): DayTarget {
        fun <V> Map<LocalDate, V>.window(days: Long): Map<LocalDate, V> {
            val from = date.minusDays(days - 1)
            return filterKeys { !it.isBefore(from) && !it.isAfter(date) }
        }

        val pastWeights = history.weightByDate.filterKeys { !it.isAfter(date) }
        val latestWeight = pastWeights.maxByOrNull { it.key }?.value
        val body = if (latestWeight != null && latestWeight > 0f) profile.copy(weightKg = latestWeight) else profile

        val hcToday = history.hcActiveByDate[date]
        val manualToday = history.manualActiveByDate[date]
        val active = ((hcToday ?: 0.0) + (manualToday ?: 0.0)).coerceAtLeast(0.0)

        val activity = LinkedHashMap(history.hcActiveByDate.window(ACTIVITY_DAYS))
        history.manualActiveByDate.window(ACTIVITY_DAYS).forEach { (d, kcal) ->
            activity[d] = (activity[d] ?: 0.0) + kcal
        }
        // Geplante Tage haben noch keine Aktivität: als Durchschnittstag rechnen, nicht als Couch-Tag.
        val isFuture = date.isAfter(today)
        val avgActive = activity.values.takeIf { it.isNotEmpty() && !isFuture }?.average()

        val adaptive = AdaptiveTdeeCalculator.computeDailyTarget(
            trend = AdaptiveTdeeCalculator.computeTrendTdee(
                pastWeights.window(TREND_DAYS),
                history.intakeByDate.window(TREND_DAYS)
            ),
            formulaTdee = body.computedTdee(),
            todayActiveKcal = active.takeIf { it > 0.0 },
            avgActiveKcal = avgActive,
            deficitKcal = profile.fitnessGoal.dailyDeficitKcal(
                weeklyKg = profile.weeklyTargetLossKg?.takeIf { it > 0f },
                defaultDeficit = AdaptiveTdeeCalculator.DEFAULT_DEFICIT_KCAL
            ),
            formulaBmr = body.computedBmr(),
            activityFactor = if (settings.aggressiveSportDay) 1.0
            else AdaptiveTdeeCalculator.ACTIVITY_ADJUSTMENT_FACTOR,
            floorKcal = settings.minTargetKcal.toDouble()
        )

        val kcal = when {
            settings.mode == GoalMode.FIXED -> profile.dailyCalorieGoal
            adaptive != null -> adaptive.targetKcal
            else -> profile.dailyCalorieGoal + active.roundToInt()
        }
        val macros = scaleMacros(profile, kcal)
        return DayTarget(
            date = date,
            kcal = kcal,
            proteinG = macros.first,
            carbsG = macros.second,
            fatG = macros.third,
            mode = settings.mode,
            profileKcal = profile.dailyCalorieGoal,
            maintenanceKcal = adaptive?.let { it.rawTargetKcal + it.deficitKcal } ?: kcal,
            adaptive = adaptive.takeIf { settings.mode == GoalMode.ADAPTIVE },
            activeKcal = active,
            manualActiveKcal = manualToday,
            weightByDate = history.weightByDate
        )
    }

    /**
     * Makros an das Tagesziel anpassen: Protein hängt am Körpergewicht und bleibt gleich,
     * die Abweichung läuft zu 80 % über Kohlenhydrate und zu 20 % über Fett.
     * @return Protein, Kohlenhydrate, Fett in g
     */
    fun scaleMacros(profile: UserProfile, targetKcal: Int): Triple<Float, Float, Float> {
        val delta = (targetKcal - profile.dailyCalorieGoal).toFloat()
        if (delta == 0f) return Triple(profile.proteinGoalG, profile.carbsGoalG, profile.fatGoalG)
        // Von Hand festgelegtes Fett bleibt stehen, dann gleichen allein die Kohlenhydrate aus.
        val carbShare = if (profile.fatGoalFixed) 1f else CARB_SHARE
        val carbs = (profile.carbsGoalG + delta * carbShare / 4f)
            .coerceAtLeast(minOf(profile.carbsGoalG, MIN_CARBS_G))
        val fat = if (profile.fatGoalFixed) profile.fatGoalG else (profile.fatGoalG + delta * (1f - CARB_SHARE) / 9f)
            .coerceAtLeast(minOf(profile.fatGoalG, MIN_FAT_G))
        return Triple(profile.proteinGoalG, carbs, fat)
    }
}
