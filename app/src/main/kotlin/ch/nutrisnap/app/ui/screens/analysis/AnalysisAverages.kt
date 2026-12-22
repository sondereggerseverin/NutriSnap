package ch.nutrisnap.app.ui.screens.analysis

import ch.nutrisnap.app.domain.AdaptiveTdeeCalculator
import java.time.LocalDate

data class DayPoint(
    val date:             LocalDate,
    val label:            String,
    val calories:         Float,
    val protein:          Float,
    val carbs:            Float,
    val fat:              Float,
    val activityCalories: Float,
    val weightKg:         Float?
)

/** Aggregierter Wochen-Block innerhalb der Monatsansicht (Ø pro Tag in dieser Woche). */
data class WeekBucket(
    val label:            String,
    val calories:         Float,
    val activityCalories: Float
)

/** Vollständig geloggte Tage, ohne den laufenden: gleiche Regel wie in der Wochenübersicht. */
internal fun completeDays(days: List<DayPoint>, today: LocalDate): List<DayPoint> =
    days.filter { it.calories >= AdaptiveTdeeCalculator.MIN_COMPLETE_DAY_KCAL && it.date.isBefore(today) }

/**
 * Tage, über die Kalorien und Makros gemittelt werden. Gibt es noch keinen vollständigen (Montag),
 * dann die angefangenen: Leere und künftige Tage zählen nie mit, sie zögen den Schnitt nach unten.
 */
internal fun averagedDays(days: List<DayPoint>, today: LocalDate): List<DayPoint> =
    completeDays(days, today).ifEmpty { days.filter { it.calories > 0f } }

/** Tage ohne Uhr-Daten sind keine Ruhetage und zählen nicht mit. */
internal fun averageActivity(days: List<DayPoint>): Float =
    days.filter { it.activityCalories > 0f }.averageOf { it.activityCalories }

internal fun weekBuckets(days: List<DayPoint>, today: LocalDate): List<WeekBucket> =
    days.chunked(7).map { week ->
        WeekBucket(
            label            = "${week.first().date.dayOfMonth}.\u2013${week.last().date.dayOfMonth}.",
            calories         = averagedDays(week, today).averageOf { it.calories },
            activityCalories = averageActivity(week)
        )
    }

/** Schnitt über [value], 0 bei leerer Liste. */
internal fun List<DayPoint>.averageOf(value: (DayPoint) -> Float): Float =
    if (isEmpty()) 0f else (sumOf { value(it).toDouble() } / size).toFloat()
