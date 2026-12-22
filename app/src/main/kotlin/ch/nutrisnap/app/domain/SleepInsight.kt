package ch.nutrisnap.app.domain

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class InsightType { SLEEP_CALORIES, DIARY_GAPS_SLEEP }

data class CorrelationInsight(
    val type: InsightType,
    val title: String,
    val description: String,
    val strength: Double,      // Pearson r, -1.0 bis 1.0
    val sampleSize: Int
)

private const val SHORT_NIGHT_HOURS = 6.0
private const val MIN_COMMON_DAYS = 7

/** So viele kurze und so viele normale Nächte braucht der Vergleich, sonst entscheidet ein Ausreisser. */
private const val MIN_NIGHTS_PER_GROUP = 3
private const val MIN_CORRELATION = 0.25

/** Kleinere Unterschiede sind Rauschen und keine Karte wert. */
private const val MIN_DELTA_KCAL = 100

/**
 * Isst du nach kurzen Nächten anders? Der Text folgt der tatsächlichen Richtung; vorher stand dort
 * immer «mehr gegessen», auch bei einem Minus.
 *
 * @param sleepHours Schlaf der Nacht vor dem jeweiligen Tag
 * @param kcal nur vollständig geloggte, abgeschlossene Tage
 */
internal fun sleepCaloriesInsight(
    sleepHours: Map<LocalDate, Double>,
    kcal: Map<LocalDate, Double>
): CorrelationInsight? {
    val days = sleepHours.keys.intersect(kcal.keys).sorted()
    if (days.size < MIN_COMMON_DAYS) return null

    val (short, normal) = days.partition { sleepHours.getValue(it) < SHORT_NIGHT_HOURS }
    if (short.size < MIN_NIGHTS_PER_GROUP || normal.size < MIN_NIGHTS_PER_GROUP) return null

    val delta = (short.map { kcal.getValue(it) }.average() - normal.map { kcal.getValue(it) }.average()).roundToInt()
    val r = pearsonCorrelation(days.map { sleepHours.getValue(it) }, days.map { kcal.getValue(it) })
    // Weniger Schlaf und mehr Essen heisst negatives r: Widersprechen sich beide, ist es Zufall.
    if (abs(r) < MIN_CORRELATION || abs(delta) < MIN_DELTA_KCAL || (r < 0) != (delta > 0)) return null

    val word = if (delta > 0) "mehr" else "weniger"
    return CorrelationInsight(
        type = InsightType.SLEEP_CALORIES,
        title = "Wenig Schlaf → $word gegessen",
        description = "Nach Nächten mit weniger als 6 h Schlaf isst du im Schnitt ${abs(delta)} kcal $word.",
        strength = r,
        sampleSize = days.size
    )
}

internal fun pearsonCorrelation(x: List<Double>, y: List<Double>): Double {
    if (x.size < 3) return 0.0
    val mx = x.average()
    val my = y.average()
    val num = x.zip(y).sumOf { (xi, yi) -> (xi - mx) * (yi - my) }
    val denX = sqrt(x.sumOf { (it - mx) * (it - mx) })
    val denY = sqrt(y.sumOf { (it - my) * (it - my) })
    return if (denX == 0.0 || denY == 0.0) 0.0 else num / (denX * denY)
}
