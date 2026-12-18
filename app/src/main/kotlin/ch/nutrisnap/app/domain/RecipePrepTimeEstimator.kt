package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe

/** Zeit fürs Rezept: echte Angabe oder Schätzung aus der Anleitung. */
data class PrepTime(
    val minutes: Int,
    /** true = geschätzt (Anzeige mit „~“), false = im Rezept hinterlegt. */
    val estimated: Boolean,
    /** Zieht über Nacht / mehrere Stunden im Kühlschrank (Overnight Oats, Cheesecake …). */
    val overnight: Boolean = false
) {
    fun label(): String {
        val base = "${if (estimated) "~" else ""}$minutes Min"
        return if (overnight) "$base + Nacht" else base
    }
}

/**
 * Viele Importe haben keine Zeitangabe (~85 %). Ohne Zeit funktioniert „⏱ Schnell“ nicht.
 * Schätzung: Summe der in der Anleitung genannten Zeiten (Backen, Kochen, Ruhen) plus
 * Vorbereitung je nach Zutatenzahl. Über-Nacht-Zeiten zählen nicht als Arbeitszeit,
 * sondern werden separat markiert. Rein für Anzeige/Vorschläge – nichts wird gespeichert.
 */
object RecipePrepTimeEstimator {

    private val duration = Regex(
        """(\d{1,3})(?:[.,]\d)?\s*(?:[-–]|bis)?\s*(\d{1,3})?\s*(min(?:uten?|s|\.)?|minutes?|std\.?|stunden?|hours?|hrs?|h)(?!\p{L})""",
        RegexOption.IGNORE_CASE
    )
    private val overnightHint = Regex(
        """über\s*nacht|overnight|mindestens\s+\d+\s*(std|stunden|h)|im\s+kühlschrank\s+(fest|ziehen|kühlen)""",
        RegexOption.IGNORE_CASE
    )

    fun estimate(recipe: Recipe): PrepTime? {
        val text = recipe.instructions
        val overnight = overnightHint.containsMatchIn("${recipe.title}\n$text")
        recipe.prepTimeMinutes?.takeIf { it > 0 }?.let {
            return PrepTime(it, estimated = false, overnight = overnight)
        }
        val ingredientCount = recipe.ingredients.lines().count { it.isNotBlank() }
        if (text.isBlank() && ingredientCount == 0) return null

        var cooking = 0
        for (m in duration.findAll(text)) {
            val lo = m.groupValues[1].toIntOrNull() ?: continue
            val hi = m.groupValues[2].toIntOrNull() ?: lo
            val unit = m.groupValues[3].lowercase()
            val minutes = if (unit.startsWith("min")) hi else hi * 60
            // Lange Kühl-/Ziehzeiten (≥ 3 h) sind keine Arbeitszeit → nur „+ Nacht“
            if (minutes >= 180) continue
            cooking += minutes
        }
        val prep = when {
            ingredientCount <= 4 -> 5
            ingredientCount <= 8 -> 10
            else -> 15
        }
        val total = (prep + cooking).coerceIn(5, 240)
        // Auf 5 Minuten runden – eine Schätzung soll nicht präzise aussehen
        val rounded = ((total + 2) / 5) * 5
        return PrepTime(rounded, estimated = true, overnight = overnight)
    }
}
