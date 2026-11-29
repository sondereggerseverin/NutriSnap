package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.FoodItem
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Zähl-Einheit für die Mengen-Eingabe (z. B. „2 Eier“, „3 Scheiben“, „1,5 Portionen“),
 * damit beim Tagebuch-Eintrag nicht von Hand in Gramm gerechnet werden muss.
 *
 * Die Menge bleibt intern immer in Gramm (einzige Wahrheit = Gramm-Feld);
 * die Einheit ist nur eine Umrechnung Anzahl ↔ Gramm.
 *
 * @property gramsPerUnit Gewicht einer Einheit in g
 * @property step Schrittweite des Steppers (1 = ganze Einheiten, 0,5 = halbe Portionen)
 * @property estimated true, wenn das Gewicht nur ein grober Richtwert ist (nicht vom Produkt selbst)
 */
data class PortionUnit(
    val singular: String,
    val plural: String,
    val gramsPerUnit: Float,
    val step: Float = 1f,
    val estimated: Boolean = true
) {
    fun withGrams(grams: Float) = copy(gramsPerUnit = grams, estimated = false)
}

object PortionUnits {

    private val PLURALS = mapOf(
        "Ei" to "Eier", "Scheibe" to "Scheiben", "Scoop" to "Scoops", "EL" to "EL", "TL" to "TL",
        "Glas" to "Gläser", "Becher" to "Becher", "Handvoll" to "Handvoll", "Rippe" to "Rippen",
        "Tafel" to "Tafeln", "Tasse" to "Tassen", "Schale" to "Schalen", "Schluck" to "Schlucke",
        "Portion" to "Portionen", "Stück" to "Stück"
    )

    private fun pluralOf(singular: String) = PLURALS[singular] ?: singular

    /**
     * Wählt die passendste Einheit für ein Lebensmittel:
     * 1. Produkt-Portion aus der Quelle (OpenFoodFacts `serving_size`),
     * 2. typische Einheit nach Lebensmittelart (Ei, Scheibe, Scoop …),
     * 3. Obst/Gemüse: 1 Stück = mittlere Grösse,
     * 4. zuletzt verwendete Menge als „Portion“,
     * 5. Fallback: 1 Portion = 100 g.
     */
    fun forFood(food: FoodItem, rememberedGrams: Float? = null): PortionUnit {
        if (food.servingSize > 0f && (food.servingSize != 100f || food.servingUnit != "g")) {
            return PortionUnit("Portion", "Portionen", food.servingSize, step = 0.5f, estimated = false)
        }
        FoodPortionPresets.forIngredient(food.name).firstOrNull()?.let { p ->
            val single = p.label.removePrefix("1 ").trim()
            if (p.label.startsWith("1 ") && single.isNotEmpty()) {
                return PortionUnit(single, pluralOf(single), p.grams)
            }
        }
        FoodPortionPresets.forFood(food).firstOrNull { it.label == "Mittel" }?.let {
            return PortionUnit("Stück", "Stück", it.grams)
        }
        if (rememberedGrams != null && rememberedGrams > 0f) {
            return PortionUnit("Portion", "Portionen", rememberedGrams, step = 0.5f, estimated = false)
        }
        return PortionUnit("Portion", "Portionen", 100f, step = 0.5f)
    }

    fun countFor(grams: Float, unit: PortionUnit): Float =
        if (unit.gramsPerUnit > 0f) grams / unit.gramsPerUnit else 0f

    fun gramsFor(count: Float, unit: PortionUnit): Float =
        (count * unit.gramsPerUnit * 10f).roundToInt() / 10f

    /** Nächste volle Schrittweite nach oben (aus „110 g“ bei 55 g/Ei → 165 g). */
    fun stepUp(grams: Float, unit: PortionUnit): Float {
        val c = countFor(grams, unit)
        val target = (floor(c / unit.step + 1e-3f) + 1f) * unit.step
        return gramsFor(target, unit)
    }

    /** Nächste volle Schrittweite nach unten, nie unter einer Schrittweite. */
    fun stepDown(grams: Float, unit: PortionUnit): Float {
        val c = countFor(grams, unit)
        val target = (ceil(c / unit.step - 1e-3f) - 1f) * unit.step
        return gramsFor(maxOf(target, unit.step), unit)
    }

    /** „2“ oder „1,5“ (deutsches Dezimalkomma, unabhängig von der Geräte-Locale). */
    fun formatCount(count: Float): String {
        val rounded = (count * 10f).roundToInt() / 10f
        return if (rounded == rounded.toInt().toFloat()) rounded.toInt().toString()
        else rounded.toString().replace('.', ',')
    }

    /** „1 Ei“, „2 Eier“, „1,5 Portionen“. */
    fun label(count: Float, unit: PortionUnit): String {
        val rounded = (count * 10f).roundToInt() / 10f
        return "${formatCount(count)} ${if (rounded == 1f) unit.singular else unit.plural}"
    }

    /** Gramm-Text fürs Eingabefeld: ganze Zahl oder eine Nachkommastelle mit Punkt (parseGramsInput-kompatibel). */
    fun gramsText(grams: Float): String {
        val r = (grams * 10f).roundToInt() / 10f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }
}
