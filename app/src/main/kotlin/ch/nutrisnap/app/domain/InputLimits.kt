package ch.nutrisnap.app.domain

import ch.nutrisnap.app.utils.toDecimalOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** Plausible Grenzen für Eingaben, die in Ziel- und Trendberechnung einfliessen. */
object InputLimits {
    val WEIGHT_KG = 25f..400f
    val HEIGHT_CM = 100..250
    val AGE_YEARS = 10..120
    val DAILY_KCAL = 800..8000
    val MACRO_G = 0f..1000f

    private const val MACRO_KCAL_TOLERANCE = 0.10f

    /** Fängt vor allem das vergessene Komma ab («785» statt «78,5»). */
    fun parseWeightKg(text: String): Float? = text.toDecimalOrNull()?.takeIf { it in WEIGHT_KG }

    /**
     * Ungültige Profilfelder mit erlaubtem Bereich. Leere Felder sind erlaubt, sie lassen
     * den gespeicherten Wert unverändert.
     */
    fun profileProblems(
        weight: String,
        height: String,
        age: String,
        kcal: String,
        protein: String,
        carbs: String,
        fat: String
    ): List<String> = buildList {
        fun decimal(label: String, text: String, range: ClosedFloatingPointRange<Float>, unit: String) {
            if (text.isNotBlank() && text.toDecimalOrNull()?.let { it in range } != true)
                add("$label (${range.start.roundToInt()}–${range.endInclusive.roundToInt()} $unit)")
        }
        fun whole(label: String, text: String, range: IntRange, unit: String) {
            if (text.isNotBlank() && text.trim().toIntOrNull()?.let { it in range } != true)
                add("$label (${range.first}–${range.last} $unit)")
        }
        decimal("Gewicht", weight, WEIGHT_KG, "kg")
        whole("Grösse", height, HEIGHT_CM, "cm")
        whole("Alter", age, AGE_YEARS, "Jahre")
        whole("Kalorienziel", kcal, DAILY_KCAL, "kcal")
        decimal("Protein", protein, MACRO_G, "g")
        decimal("Kohlenhydrate", carbs, MACRO_G, "g")
        decimal("Fett", fat, MACRO_G, "g")
    }

    /** kcal aus den Makrozielen, falls sie mehr als 10 % vom Kalorienziel abweichen, sonst null. */
    fun macroKcalMismatch(goalKcal: Int, proteinG: Float, carbsG: Float, fatG: Float): Int? {
        if (goalKcal <= 0) return null
        val macroKcal = proteinG * 4f + carbsG * 4f + fatG * 9f
        if (macroKcal <= 0f) return null
        return macroKcal.roundToInt().takeIf { abs(macroKcal - goalKcal) / goalKcal > MACRO_KCAL_TOLERANCE }
    }
}
