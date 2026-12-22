package ch.nutrisnap.app.utils

import java.util.Locale

/**
 * Zahl aus einem Eingabefeld. Deutsche Tastaturen liefern ein Komma, das
 * [toFloatOrNull] ablehnt – der Wert ging dadurch still verloren („78,5" → 0).
 */
fun String.toDecimalOrNull(): Float? =
    trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }

/** Vorbelegung für ein Eingabefeld: ganze Zahlen ohne Nachkommastelle, sonst max. 2. */
fun Float.toInputText(): String {
    val rounded = Math.round(this * 100f) / 100f
    if (rounded == rounded.toInt().toFloat()) return rounded.toInt().toString()
    return String.format(Locale.US, "%.2f", rounded).trimEnd('0').replace('.', ',')
}
