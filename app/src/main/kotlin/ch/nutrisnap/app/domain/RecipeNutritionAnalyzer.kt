package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.api.ServerKeys
import ch.nutrisnap.app.data.api.withServerKeys
import ch.nutrisnap.app.BuildConfig
import ch.nutrisnap.app.data.db.FoodCatalog
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.repository.GlobalIngredientDictionary
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Analyzes recipe ingredients by looking up macros/micros for each line, in order:
 *  1. Curated local nutrition DB (covers ~200 common generic ingredients)
 *  2. Feature 2: globales Zutaten-Wörterbuch (frühere Treffer, app-weit gecacht)
 *  3. USDA FoodData Central (starke Mikro-Abdeckung) → dann OpenFoodFacts
 *  4. AI estimate via Groq (nur Makros-Fallback)
 *
 * The AI step is a single batched call for ALL still-unmatched ingredients
 * (not one call per ingredient), so a 14-ingredient recipe with 3 unknown
 * items costs exactly one extra request, not three.
 */
object RecipeNutritionAnalyzer {

    // Feature 2: per initGlobalDictionary() von der Application aus gesetzt (siehe
    // NutriSnapApplication.onCreate). Bleibt null, falls das nie aufgerufen wird — die
    // Analyse funktioniert dann exakt wie vorher, nur ohne den Cache-Vorteil.
    private var globalDictionary: GlobalIngredientDictionary? = null
    fun initGlobalDictionary(dictionary: GlobalIngredientDictionary) { globalDictionary = dictionary }

    data class IngredientResult(
        val line:     String,
        val parsed:   ParsedIngredient?,
        val foodItem: FoodItem?,
        val calories: Float = 0f,
        val protein:  Float = 0f,
        val carbs:    Float = 0f,
        val fat:      Float = 0f,
        val matched:  Boolean = false,
        /** True if this result came from the AI estimate step rather than a real DB. */
        val estimated: Boolean = false,
        /** Mikronaehrstoffe für diese Zutat, bereits auf die tatsächliche Menge
         *  skaliert (nicht pro 100g). Nur Werte, die die Quelle geliefert hat. */
        val micros: Map<String, Float> = emptyMap()
    )

    /**
     * @param amountG Gesamtgewicht in Gramm (für Nährwert-Rechnung)
     * @param name Lebensmittelname ohne Mengen-/Einheitenpräfix
     * @param count Anzahl bei Stück-Angaben (z.B. 2), null bei reinen g/ml
     * @param countUnit Anzeige-Einheit (z.B. "Stück", "EL"), null bei g/ml
     * @param gramsPerUnit g pro 1 countUnit (z.B. 37 g/Weetbix), null wenn unbekannt
     */
    data class ParsedIngredient(
        val amountG: Float,
        val name: String,
        val count: Float? = null,
        val countUnit: String? = null,
        val gramsPerUnit: Float? = null
    )

    data class AnalysisResult(
        val ingredients:        List<IngredientResult>,
        val totalCalories:      Float,
        val totalProtein:       Float,
        val totalCarbs:         Float,
        val totalFat:           Float,
        val caloriesPerServing: Float,
        val proteinPerServing:  Float,
        val carbsPerServing:    Float,
        val fatPerServing:      Float,
        val matchedCount:       Int,
        val totalCount:         Int,
        /** How many of the matched ingredients came from the AI estimate (vs. real DB data). */
        val estimatedCount:     Int = 0,
        /** Summe aller Mikronaehrstoffe über alle Zutaten (absolut, nicht pro Portion). */
        val totalMicros:        Map<String, Float> = emptyMap(),
        /** False, wenn mindestens eine gematchte Zutat keine Ballaststoff-Angabe hatte
         *  (totalMicros["fiber"] ist dann eine Unterschätzung, nicht 0). */
        val fiberComplete:      Boolean = true
    )

    /** Alle nicht-null Mikronaehrstoffe eines FoodItem (pro 100g), skaliert auf [factor].
     *  internal (nicht private): wird auch von NutrientDeficiencyEngine wiederverwendet,
     *  damit es nur eine Stelle gibt, die weiss, welche FoodItem-Felder Mikronaehrstoffe sind. */
    internal fun FoodItem.scaledMicros(factor: Float): Map<String, Float> = buildMap {
        fiber?.let { put("fiber", it * factor) }
        sugar?.let { put("sugar", it * factor) }
        saturatedFat?.let { put("saturatedFat", it * factor) }
        monoFat?.let { put("monoFat", it * factor) }
        polyFat?.let { put("polyFat", it * factor) }
        transFat?.let { put("transFat", it * factor) }
        salt?.let { put("salt", it * factor) }
        sodium?.let { put("sodium", it * factor) }
        alcohol?.let { put("alcohol", it * factor) }
        cholesterol?.let { put("cholesterol", it * factor) }
        water?.let { put("water", it * factor) }
        vitaminA?.let { put("vitaminA", it * factor) }
        vitaminB1?.let { put("vitaminB1", it * factor) }
        vitaminB2?.let { put("vitaminB2", it * factor) }
        vitaminB3?.let { put("vitaminB3", it * factor) }
        vitaminB5?.let { put("vitaminB5", it * factor) }
        vitaminB6?.let { put("vitaminB6", it * factor) }
        vitaminB7?.let { put("vitaminB7", it * factor) }
        vitaminB11?.let { put("vitaminB11", it * factor) }
        vitaminB12?.let { put("vitaminB12", it * factor) }
        vitaminC?.let { put("vitaminC", it * factor) }
        vitaminD?.let { put("vitaminD", it * factor) }
        vitaminE?.let { put("vitaminE", it * factor) }
        vitaminK?.let { put("vitaminK", it * factor) }
        potassium?.let { put("potassium", it * factor) }
        calcium?.let { put("calcium", it * factor) }
        iron?.let { put("iron", it * factor) }
        magnesium?.let { put("magnesium", it * factor) }
        zinc?.let { put("zinc", it * factor) }
        phosphorus?.let { put("phosphorus", it * factor) }
        copper?.let { put("copper", it * factor) }
        manganese?.let { put("manganese", it * factor) }
        fluoride?.let { put("fluoride", it * factor) }
        iodine?.let { put("iodine", it * factor) }
        selenium?.let { put("selenium", it * factor) }
        chromium?.let { put("chromium", it * factor) }
        molybdenum?.let { put("molybdenum", it * factor) }
        chloride?.let { put("chloride", it * factor) }
        choline?.let { put("choline", it * factor) }
        arsenic?.let { put("arsenic", it * factor) }
        boron?.let { put("boron", it * factor) }
        cobalt?.let { put("cobalt", it * factor) }
        rubidium?.let { put("rubidium", it * factor) }
        silicon?.let { put("silicon", it * factor) }
        sulfur?.let { put("sulfur", it * factor) }
        tin?.let { put("tin", it * factor) }
        vanadium?.let { put("vanadium", it * factor) }
    }

    private fun sumMicros(maps: List<Map<String, Float>>): Map<String, Float> =
        maps.fold(emptyMap()) { acc, m ->
            (acc.keys + m.keys).associateWith { (acc[it] ?: 0f) + (m[it] ?: 0f) }
        }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val aiClient = OkHttpClient.Builder()
        .withServerKeys()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"

    private val UNIT_TO_G = mapOf(
        "kg" to 1000f, "g" to 1f,
        "kilogram" to 1000f, "kilogramm" to 1000f,
        "gram" to 1f, "gramm" to 1f, "grams" to 1f,
        "lb" to 453.6f, "lbs" to 453.6f, "oz" to 28.35f,
        "l" to 1000f, "ml" to 1f, "dl" to 100f,
        "liter" to 1000f, "litre" to 1000f,
        "milliliter" to 1f, "millilitre" to 1f,
        "cups" to 240f, "cup" to 240f,
        "tbsp" to 15f, "tbs" to 15f, "el" to 15f,
        "tablespoon" to 15f, "tablespoons" to 15f, "esslöffel" to 15f,
        "tsp" to 5f, "tl" to 5f,
        "teaspoon" to 5f, "teaspoons" to 5f, "teelöffel" to 5f,
        // Trace-Mengen (Gewürze/Aromen). Ohne diese Einträge fällt z.B. "1 Prise Salz"
        // durch alle Erkennungen und landet im letzten Fallback (amount * 50f) → 50 g
        // statt ~2 g. Werte an die bereits bestehende Prise-Sonderbehandlung weiter unten
        // angeglichen (Zeile mit "Gewürze/Pulver ohne Menge").
        "prise" to 2f, "prisen" to 2f, "pinch" to 2f, "pinches" to 2f,
        "spritzer" to 2f, "dash" to 2f
    )

    // Units that describe a *count* of items rather than a weight/volume.
    // Used as a fallback when the exact item isn't in COUNT_WEIGHTS below —
    // intentionally a much smaller guess than the old blanket "* 100" fallback,
    // since "10 portion Raffaello" should land around 200g, not 1000g.
    private val GENERIC_PIECE_UNITS = setOf(
        "portion", "portionen", "stück", "stueck", "piece", "pieces", "scoop", "scoops",
        "packung", "pack", "pkg", "dose", "bund", "stange", "zehe", "scheibe", "scheiben"
    )

    private val COUNT_WEIGHTS = mapOf(
        "eggs" to 55f, "egg" to 55f, "ei" to 55f, "eier" to 55f,
        "onion" to 110f, "zwiebel" to 110f, "zwiebeln" to 110f,
        "garlic" to 3f, "knoblauch" to 3f, "clove" to 3f, "cloves" to 3f,
        "lime" to 60f, "lemon" to 80f, "zitrone" to 80f,
        "tomato" to 120f, "tomate" to 120f,
        "potato" to 150f, "kartoffel" to 150f,
        "avocado" to 150f, "banana" to 120f, "banane" to 120f,
        "scharlotte" to 80f, "schalotte" to 80f, "shallot" to 40f, "shallots" to 40f,
        "knoblauchzehe" to 3f, "knoblauchzehen" to 3f,
        // Hähnchenbrust: typisch ~150–200 g roh pro Stück
        "chicken breast" to 180f, "chicken breasts" to 180f,
        "hähnchenbrust" to 180f, "haehnchenbrust" to 180f,
        "hühnerbrust" to 180f, "brustfilet" to 180f,
        "breast" to 180f, "breasts" to 180f,
        "thigh" to 120f, "thighs" to 120f, "schenkel" to 120f,
        "stange" to 200f, "porree" to 200f, "lauch" to 200f,
        "packung" to 150f, "pack" to 150f, "dose" to 200f,
        // Bohnen/Hülsenfrüchte: typische Dose Abtropfgewicht ~240 g, ganze Dose oft 400 g
        "weisse bohnen" to 240f, "weiße bohnen" to 240f, "weissbohnen" to 240f,
        "cannellini" to 240f, "kidneybohnen" to 240f, "schwarze bohnen" to 240f,
        "bohnen" to 240f, "beans" to 240f, "linsen" to 240f, "kichererbsen" to 240f,
        "bund" to 50f, "scheibe" to 25f, "scheiben" to 25f,
        // Frühstücks-/Keks-Produkte (g pro Stück)
        "weetbix" to 37.5f, "weetabix" to 37.5f, "weet-bix" to 37.5f,
        "biscoff" to 8f, "lotus" to 8f,
        "biscuit" to 12f, "biscuits" to 12f, "cookie" to 12f, "cookies" to 12f,
        "keks" to 12f, "kekse" to 12f,
        "cracker" to 8f, "crackers" to 8f,
        "tortilla" to 40f, "tortillas" to 40f, "wrap" to 45f, "wraps" to 45f,
        // Nüsse als Stück ("1 Mandel", "1 Stück Mandel") — ohne Eintrag greift der
        // generische 50g-Fallback in resolveGramsPerUnit, was eine einzelne Mandel
        // (~1.2g) grotesk überschätzt.
        "mandel" to 1.2f, "mandeln" to 1.2f, "almond" to 1.2f, "almonds" to 1.2f
    )

    /** Display-Label für Zähl-Einheiten (intern lowercase). */
    private val COUNT_UNIT_LABELS = mapOf(
        "stück" to "Stück", "stueck" to "Stück", "piece" to "Stück", "pieces" to "Stück",
        "portion" to "Portion", "portionen" to "Portion",
        "scoop" to "Scoop", "scoops" to "Scoop",
        "packung" to "Packung", "pack" to "Packung", "pkg" to "Packung",
        "dose" to "Dose", "bund" to "Bund", "stange" to "Stange",
        "zehe" to "Zehe", "scheibe" to "Scheibe", "scheiben" to "Scheibe"
    )

    private fun isIngredientLine(line: String): Boolean {
        val s = line.trimStart('*', '-', '\u2022', '\u00b7', ' ').trim()
        if (s.isBlank() || s.length < 3) return false

        val lc = s.lowercase()

        // Skip obvious non-ingredients
        val skipPrefixes = listOf("schritt", "step", "zubereitung", "instructions", "method",
            "preparation", "storage", "aufbewahrung", "heating", "erhitzen",
            "note:", "hinweis", "tip:", "tipp:", "#", "http", "www.", "@",
            "comment", "kommentar", "dm me", "link in bio", "per serving", "pro portion",
            "gesamtnährwerte", "total nutrition", "kcal:", "kalorien:", "calories:",
            "fett:", "protein:", "kohlenhydrate:", "for the", "für die", "für den", "für das",
            "für hähnchen", "für haehnchen", "für sauce", "für soße", "für sosse",
            "sauce:", "dressing:", "topping:", "marinade:", "das rezept",
            "ingredients", "zutaten", "served with", "serviert mit")
        if (skipPrefixes.any { lc.startsWith(it) }) return false

        // Filter pure macro lines: "292 kcal", "6g Fett", "11g KH", "47g Protein", "Fett: 56g"
        val isMacroLine = Regex("""^\d+\s*(?:kcal|kalorien|calories)${'$'}""").matches(s.trim()) ||
            Regex("""^\d+\s*g\s*(?:fett|fat|protein|eiweiss|eiweißs?|kh|kohlenhydrate?|carbs?)${'$'}""", RegexOption.IGNORE_CASE).matches(s.trim()) ||
            Regex("""^(?:fett|protein|kh|kohlenhydrate?|eiweiss|calories?|kcal)\s*[:=]\s*\d""", RegexOption.IGNORE_CASE).matches(s.trim()) ||
            Regex("""^\d+\s*(?:kcal|kalorien)""").matches(s.trim()) && s.length < 15
        if (isMacroLine) return false

        val hasDigit = s.any { it.isDigit() }
        val hasUnit = lc.contains(" g ") || lc.contains(" g,") || lc.endsWith(" g") ||
            lc.contains("ml") || lc.contains(" kg") || lc.contains(" l ") ||
            lc.contains("oz") || lc.contains("cup") || lc.contains("tsp") ||
            lc.contains("tbsp") || lc.contains(" tl") || lc.contains(" el") ||
            lc.contains("liter") || lc.contains("prise") || lc.contains("pinch")
        // Count-nouns that appear without a unit
        val hasCountNoun = lc.contains("zehe") || lc.contains("knoblauch") ||
            lc.contains("scheibe") || lc.contains("zweig") || lc.contains("stück") ||
            lc.contains("clove") || lc.contains("slice") || lc.contains("sprig")

        return hasDigit || hasUnit || hasCountNoun
    }

    /**
     * Summiert die Gramm-Mengen aller Zutatenzeilen direkt aus dem rohen
     * Zutatentext — ohne DB-Abgleich oder AI-Aufruf. Wird genutzt, um eine
     * Gramm-Menge pro Portion sofort anzubieten (z.B. im "Ins Tagebuch"-Dialog),
     * auch bevor der Nutzer "Neu berechnen" ausgeführt hat.
     */
    fun estimateTotalGrams(ingredientsText: String): Float =
        ingredientsText.lines()
            .filter { isIngredientLine(it) }
            .mapNotNull { parseIngredientLine(it)?.amountG }
            .sum()

    private const val FRACTION_CHARS = "¼½¾⅓⅔⅕⅖⅗⅘⅙⅚⅛⅜⅝⅞"
    private val UNICODE_FRACTION_VALUES = mapOf(
        '¼' to 0.25f, '½' to 0.5f, '¾' to 0.75f,
        '⅓' to 0.33f, '⅔' to 0.67f,
        '⅕' to 0.2f, '⅖' to 0.4f, '⅗' to 0.6f, '⅘' to 0.8f,
        '⅙' to 0.17f, '⅚' to 0.83f,
        '⅛' to 0.13f, '⅜' to 0.38f, '⅝' to 0.63f, '⅞' to 0.88f
    )

    fun parseIngredientLine(line: String): ParsedIngredient? {
        // Abschnittspräfix abschneiden ("Für die Sauce: 1 Schalotte" → "1 Schalotte") —
        // gemeinsame Implementierung mit IngredientLineParser.parseIngredientLine.
        val clean = stripSectionPrefix(line.trimStart('*', '-', '\u2022', '\u00b7', ' ').trim())
        if (clean.isBlank() || clean.length < 2) return null

        // "150-200 ml Wasser" / "150 – 200 ml" → Mittelwert + Einheit
        val rangeMatch = Regex(
            """^(\d+(?:[.,]\d+)?)\s*[-–—]\s*(\d+(?:[.,]\d+)?)\s*(g|kg|ml|l|el|tl|tbsp|tsp|cup|cups)?\b\s*(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(clean)
        if (rangeMatch != null) {
            val a = rangeMatch.groupValues[1].replace(',', '.').toFloatOrNull() ?: 0f
            val b = rangeMatch.groupValues[2].replace(',', '.').toFloatOrNull() ?: 0f
            val avg = if (a > 0f && b > 0f) (a + b) / 2f else maxOf(a, b)
            val unit = rangeMatch.groupValues[3].lowercase()
            val name = rangeMatch.groupValues[4].trim().ifBlank { clean }.take(50)
            val mult = if (unit.isNotBlank()) (UNIT_TO_G[unit] ?: 1f) else 1f
            // Ohne Einheit und avg >= 20 → bereits Gramm/ml
            val amountG = if (unit.isBlank() && avg >= 20f) avg else avg * mult
            return ParsedIngredient(amountG.coerceAtLeast(1f), name)
        }

        // Menge am Anfang: "300 g Tagliatelle", "1 TL Salz", "½ cup flour"
        val numRegex = Regex(
            "^((?:\\d+\\s+)?[$FRACTION_CHARS]|\\d+(?:[.,/]\\d+)?(?:\\s+and\\s+\\d+/\\d+)?)\\s*"
        )
        val numMatch = numRegex.find(clean)
        if (numMatch == null) {
            // Menge am Ende: "Hähnchenbrust 350 g"
            val trailing = Regex(
                """^(.*?)\s+((?:\d+\s+)?[$FRACTION_CHARS]|\d+(?:[.,/]\d+)?)\s*(g|kg|ml|l|el|tl|tbsp|tsp)\b\s*$""",
                RegexOption.IGNORE_CASE
            ).find(clean)
            if (trailing != null) {
                val foodName = trailing.groupValues[1].trim()
                val amt = parseNumber(trailing.groupValues[2].trim())
                val unit = trailing.groupValues[3].lowercase()
                val mult = UNIT_TO_G[unit] ?: 1f
                return ParsedIngredient((amt * mult).coerceAtLeast(1f), foodName.take(50))
            }
            val lc = clean.lowercase()
            // Gewürze/Pulver ohne Menge: Prise (~2 g), nicht 50 g (sonst explodieren Makros)
            val amt = when {
                lc.contains("spray") || lc.contains("prise") || lc.contains("pinch") -> 2f
                Regex(
                    """\b(powder|pulver|gewürz|seasoning|paprika|cumin|oregano|cinnamon|zimt|""" +
                        """chili|curry|pfeffer|pepper|salt|salz|garlic powder|knoblauchpulver|""" +
                        """onion powder|mustard powder|cayenne|turmeric|kurkuma)\b"""
                ).containsMatchIn(lc) -> 3f
                else -> 50f
            }
            return ParsedIngredient(amt, clean.take(50))
        }

        val amount = parseNumber(numMatch.value.trim())
        val rest = clean.removePrefix(numMatch.value).trim()
        val restLc = rest.lowercase()

        // Einheit am Anfang von rest: "g Tagliatelle", "ml Milch"
        val unitMatch = UNIT_TO_G.entries
            .sortedByDescending { it.key.length }
            .firstOrNull { (unit, _) ->
                restLc == unit || restLc.startsWith("$unit ") || restLc.startsWith("$unit,") ||
                    restLc.startsWith("$unit.")
            }
        if (unitMatch != null) {
            val amountG = amount * unitMatch.value
            val foodName = rest.substring(unitMatch.key.length).trim().trimStart(',', '.').trim()
                .replace(Regex("""\s*(,|;).*"""), "").take(50)
            return ParsedIngredient(amountG.coerceAtLeast(1f), foodName.ifBlank { rest }.take(50))
        }

        // Einheit irgendwo früh im Rest (nach optionalem Müll): " - 200 ml Wasser" sollte
        // oben als Range greifen; hier z.B. "ml Wasser" falls amount schon abgetrennt
        val embeddedUnit = Regex(
            """^\s*(g|kg|ml|l|el|tl|tbsp|tsp|cup|cups)\b\s*(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(rest)
        if (embeddedUnit != null) {
            val unit = embeddedUnit.groupValues[1].lowercase()
            val mult = UNIT_TO_G[unit] ?: 1f
            val foodName = embeddedUnit.groupValues[2].trim().take(50)
            return ParsedIngredient((amount * mult).coerceAtLeast(1f), foodName.ifBlank { rest }.take(50))
        }

        // Zähl-Einheiten: "2 Stück Weetbix", "1 Stange Porree", "2 Packung Frischkäse"
        val leadingCountUnit = COUNT_UNIT_LABELS.keys.sortedByDescending { it.length }
            .firstOrNull { restLc == it || restLc.startsWith("$it ") }
        if (leadingCountUnit != null) {
            val foodName = rest.substring(leadingCountUnit.length).trim()
                .ifBlank { rest }.take(50)
            val gPer = resolveGramsPerUnit(foodName.ifBlank { rest })
            val unitLabel = COUNT_UNIT_LABELS[leadingCountUnit] ?: "Stück"
            return ParsedIngredient(
                amountG = (amount * gPer).coerceAtLeast(1f),
                name = foodName.ifBlank { rest }.take(50),
                count = amount,
                countUnit = unitLabel,
                gramsPerUnit = gPer
            )
        }
        val countKey = COUNT_WEIGHTS.keys.sortedByDescending { it.length }
            .firstOrNull { restLc.contains(it) }
        if (countKey != null && amount < 20f) {
            // "2 Weetbix" / "1 Ei" ohne explizites "Stück"
            val gPer = COUNT_WEIGHTS[countKey] ?: 50f
            val unitLabel = when {
                countKey in listOf("egg", "eggs", "ei", "eier") -> "Stück"
                countKey.contains("scheibe") -> "Scheibe"
                countKey.contains("zehe") || countKey.contains("clove") -> "Zehe"
                else -> "Stück"
            }
            return ParsedIngredient(
                amountG = (amount * gPer).coerceAtLeast(1f),
                name = rest.take(50),
                count = amount,
                countUnit = unitLabel,
                gramsPerUnit = gPer
            )
        }
        if (GENERIC_PIECE_UNITS.any { restLc.contains(it) } && amount < 20f) {
            val gPer = 50f
            return ParsedIngredient(
                amountG = (amount * gPer).coerceAtLeast(1f),
                name = rest.take(50),
                count = amount,
                countUnit = "Stück",
                gramsPerUnit = gPer
            )
        }

        // WICHTIG: kein amount*100 mehr!
        // "300 Tagliatelle" ohne "g" → 300 g annehmen wenn amount >= 20
        // "2 Eier" ohne Treffer → bescheidene Schätzung
        val gramWeight = when {
            amount >= 20f -> amount          // klar Gramm/ml ohne Einheit
            amount >= 5f -> amount * 20f     // z.B. "10 Nüsse" grob
            else -> amount * 50f             // 1–4 Stück ohne bekannte Bezeichnung
        }
        return ParsedIngredient(gramWeight.coerceAtLeast(1f), rest.take(50))
    }

    /** g pro Stück anhand bekannter Lebensmittel-Keywords. */
    private fun resolveGramsPerUnit(name: String): Float {
        val lc = name.lowercase()
        val key = COUNT_WEIGHTS.keys.sortedByDescending { it.length }
            .firstOrNull { lc.contains(it) }
        return key?.let { COUNT_WEIGHTS[it] } ?: 50f
    }

    private fun parseNumber(s: String): Float {
        val clean = s.trim()
        val fractionChar = clean.lastOrNull { it in FRACTION_CHARS }
        if (fractionChar != null) {
            val wholePart = clean.dropLast(1).trim().replace(',', '.').toFloatOrNull() ?: 0f
            return wholePart + (UNICODE_FRACTION_VALUES[fractionChar] ?: 0f)
        }
        val mixed = Regex("""(\d+)\s+(?:and\s+)?(\d+)/(\d+)""").find(clean)
        if (mixed != null) {
            val whole = mixed.groupValues[1].toFloatOrNull() ?: 0f
            val num   = mixed.groupValues[2].toFloatOrNull() ?: 0f
            val den   = mixed.groupValues[3].toFloatOrNull() ?: 1f
            return whole + num / den
        }
        val frac = Regex("""(\d+)/(\d+)""").find(clean)
        if (frac != null) {
            val num = frac.groupValues[1].toFloatOrNull() ?: 0f
            val den = frac.groupValues[2].toFloatOrNull() ?: 1f
            return num / den
        }
        return clean.replace(',', '.').toFloatOrNull() ?: 1f
    }

    /**
     * Simplifies an ingredient name for better database matching.
     * "600g Proteinpasta" -> ["proteinpasta", "protein pasta", "pasta"]
     * "veganes Hack (Erbse)" -> ["veganes hack erbse", "hack erbse", "hackfleisch"]
     */
    private fun simplifyForSearch(name: String): List<String> {
        val n = name.lowercase()
            .replace(Regex("""\(.*?\)"""), " ") // remove parentheses
            .replace(Regex("[^a-zäöüß0-9 ]"), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val queries = mutableListOf<String>()
        queries.add(n)

        // Remove common adjectives to find the base food
        val stripped = n
            .replace(Regex("""\b(veganes?|veganer?|vegan|fettarm|fettarme[rns]?|mager|light|frisch[er]*|gegart|gekocht|roh|gewürfelt[e]?|gehackt[e]?|getrocknet[e]?|optional|bio|low[- ]fat|high[- ]protein|protein)\b"""), "")
            .replace(Regex("""\s+"""), " ").trim()
        if (stripped != n && stripped.length >= 3) queries.add(stripped)

        // Try first meaningful word(s) if compound word
        val words = stripped.split(" ").filter { it.length >= 3 }
        if (words.size >= 2) queries.add(words.takeLast(1).joinToString(" ")) // last word often the actual food
        if (words.size >= 2) queries.add(words.take(2).joinToString(" "))

        return queries.distinct().filter { it.length >= 3 }
    }

    /** Wörter, die nichts an den Nährwerten ändern. «light» oder «mager» gehören nicht dazu. */
    private val PREPARATION = Regex(
        """(?i)(?<!\p{L})(bio|frische?[rsn]?|gehackte?[rsn]?|gewürfelte?[rsn]?|geriebene?[rsn]?|""" +
            """gemahlene?[rsn]?|gehobelte?[rsn]?|geschälte?[rsn]?|ungesü(?:ss|ß)te?[rsn]?|fein|grob|""" +
            """kleine?[rsn]?|gro(?:ss|ß)e?[rsn]?|optional)(?!\p{L})"""
    )

    /** Namen derselben Zutat: wie geschrieben, ohne Marke und Zusatz, ohne Zubereitung. */
    internal fun plainNames(name: String): List<String> {
        val plain = name.substringBefore('(').substringBefore(',').trim()
        val bare = plain.replace(PREPARATION, " ").replace(Regex("""\s+"""), " ").trim()
        return listOf(name, plain, bare).filter { it.isNotBlank() }.distinct()
    }

    /**
     * Generische Zutat: zuerst USDA (Labor-Mikros), dann OFF inkl. verfügbarer Micros.
     * Verhindert, dass Priority-Nährstoffe (z. B. Vitamin D) dauerhaft 0 µg bleiben.
     */
    private suspend fun searchReferenceFood(query: String): FoodItem? {
        searchUsdaBest(query)?.let { return it }
        return searchOFF(query)
    }

    private suspend fun searchUsdaBest(query: String): FoodItem? {
        val key = ServerKeys.usda
        if (key.isBlank()) return null
        return runCatching {
            val api = ch.nutrisnap.app.data.api.UsdaFoodApi(key)
            val terms = linkedSetOf<String>()
            terms += query
            simplifyForSearch(query).forEach { terms += it }
            SearchUtils.synonymsOf(SearchUtils.normalize(query)).forEach { terms += it }
            // USDA ist englisch: englische Synonyme bevorzugen
            val ordered = terms.filter { it.length >= 3 }.sortedByDescending { t ->
                val ascii = t.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch == ' ' }
                if (ascii) 1 else 0
            }.take(4)
            var best: FoodItem? = null
            var bestScore = -1
            for (term in ordered) {
                val hits = api.search(term)
                for (hit in hits.take(8)) {
                    val score = usdaPickScore(hit, query)
                    if (score > bestScore) {
                        bestScore = score
                        best = hit
                    }
                }
                // Guter Treffer mit Micros → früh abbrechen
                if (best != null && bestScore >= 6) break
            }
            best
        }.getOrNull()
    }

    private fun usdaPickScore(item: FoodItem, query: String): Int {
        var s = 0
        val n = SearchUtils.normalize(item.name)
        val q = SearchUtils.normalize(query)
        if (n == q) s += 5
        else if (n.contains(q) || q.contains(n.take(6))) s += 3
        else if (SearchUtils.fuzzyMatch(query, item.name)) s += 2
        if (item.vitaminD != null) s += 3
        if (item.vitaminB12 != null) s += 2
        if (item.calcium != null) s += 1
        if (item.iron != null) s += 1
        if (item.magnesium != null) s += 1
        if ((item.calories ?: 0f) > 0f) s += 1
        return s
    }

    private fun searchOFF(query: String): FoodItem? {
        return runCatching {
            val searchQueries = simplifyForSearch(query)
            for (searchTerm in searchQueries) {
                val result = searchOFFSingle(searchTerm, query) ?: continue
                return result
            }
            null
        }.getOrNull()
    }

    private fun searchOFFSingle(searchTerm: String, originalName: String): FoodItem? {
        return runCatching {
            // Lokale Referenz (DE/CH-typische Werte) — OFF-Treffer, die stark abweichen, verwerfen
            val localRef = IngredientNutritionDatabase.lookup(originalName)
                ?: IngredientNutritionDatabase.lookup(searchTerm)

            val encoded = java.net.URLEncoder.encode(searchTerm.take(50), "UTF-8")
            val url = "https://world.openfoodfacts.org/cgi/search.pl?search_terms=$encoded" +
                "&search_simple=1&action=process&json=1&page_size=8" +
                "&fields=product_name,brands,nutriments,countries_tags"
            val req = Request.Builder().url(url).header("User-Agent", "NutriSnap/1.0 (Android)").build()
            val body = client.newCall(req).execute().use { it.body?.string() ?: return null }
            val products = JSONObject(body).optJSONArray("products") ?: return null
            for (i in 0 until products.length()) {
                val p    = products.getJSONObject(i)
                val n    = p.optJSONObject("nutriments") ?: continue
                val kcal = (n.optDouble("energy-kcal_100g", -1.0).toFloat()
                    .takeIf { it > 0 } ?: n.optDouble("energy_kcal_100g", -1.0).toFloat()
                    .takeIf { it > 0 }) ?: continue
                // Ausreißer-Check: z.B. Mais 433 kcal/100g statt ~86 → verwerfen
                if (localRef != null && localRef.calories > 0f) {
                    val ratio = kcal / localRef.calories
                    if (ratio > 2.2f || ratio < 0.4f) continue
                }
                val name = p.optString("product_name", originalName).ifBlank { originalName }
                fun g(key: String): Float? =
                    if (n.has(key) && !n.isNull(key)) n.optDouble(key, Double.NaN).toFloat().takeIf { !it.isNaN() } else null
                val offFiber = g("fiber_100g") ?: g("fibers_100g")
                // OFF speichert Vitamine meist in g/100g (gleiche Einheit wie unsere FoodItem-Felder)
                return FoodItem(
                    name     = name,
                    calories = kcal,
                    protein  = g("proteins_100g"),
                    carbs    = g("carbohydrates_100g"),
                    fat      = g("fat_100g"),
                    fiber    = offFiber ?: localRef?.fiber,
                    sugar    = g("sugars_100g"),
                    saturatedFat = g("saturated-fat_100g"),
                    salt     = g("salt_100g"),
                    sodium   = g("sodium_100g"),
                    vitaminA = g("vitamin-a_100g"),
                    vitaminB1 = g("vitamin-b1_100g"),
                    vitaminB2 = g("vitamin-b2_100g"),
                    vitaminB6 = g("vitamin-b6_100g"),
                    vitaminB11 = g("vitamin-b9_100g"),
                    vitaminB12 = g("vitamin-b12_100g"),
                    vitaminC = g("vitamin-c_100g"),
                    vitaminD = g("vitamin-d_100g"),
                    vitaminE = g("vitamin-e_100g"),
                    vitaminK = g("vitamin-k_100g"),
                    calcium  = g("calcium_100g"),
                    iron     = g("iron_100g"),
                    magnesium = g("magnesium_100g"),
                    zinc     = g("zinc_100g"),
                    potassium = g("potassium_100g"),
                    phosphorus = g("phosphorus_100g"),
                    source   = ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS
                )
            }
            // Kein plausibler OFF-Treffer → lokale Referenz als FoodItem nutzen
            if (localRef != null) {
                return FoodItem(
                    name     = originalName,
                    calories = localRef.calories,
                    protein  = localRef.protein,
                    carbs    = localRef.carbs,
                    fat      = localRef.fat,
                    fiber    = localRef.fiber,
                    source   = ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS
                )
            }
            null
        }.getOrNull()
    }

    suspend fun analyze(recipe: Recipe): AnalysisResult {
        val lines = recipe.ingredients.lines()
            .map { it.trim() }
            .filter { isIngredientLine(it) }
        return analyzeIngredientLines(lines, recipe.servings.coerceAtLeast(1))
    }

    /**
     * Baut ein [AnalysisResult] direkt aus bereits verifizierten [ch.nutrisnap.app.data.model.IngredientMatch]-
     * Einträgen zusammen — OHNE erneute DB-/OpenFoodFacts-Suche. Für "Einsehen" (readOnly) und "Verify",
     * damit ein Rezept mit bereits bestätigten Zutaten nicht bei jedem Öffnen neu (und ggf. mit
     * abweichenden Treffern) analysiert wird. Gibt null zurück, wenn keine verwertbaren Matches vorhanden
     * sind — dann muss der Aufrufer auf [analyze] zurückfallen.
     */
    fun fromStoredMatches(
        recipe: Recipe,
        matches: List<ch.nutrisnap.app.data.model.IngredientMatch>
    ): AnalysisResult? {
        val active = matches.filter { !it.isDeleted }
        if (active.isEmpty()) return null

        val ingredientResults = active.map { m ->
            val amountG = m.manualAmountG ?: m.amountGrams
            val matched = m.matchedFoodItemId != null ||
                m.matchSource != ch.nutrisnap.app.data.model.MatchSource.UNMATCHED
            // Fiber: manuell > gespeicherter Match > lokale Referenz-DB
            val fiberAbs = m.manualFiberG
                ?: m.matchedFiber
                ?: run {
                    val local = IngredientNutritionDatabase.lookup(m.ingredientName)
                        ?: IngredientNutritionDatabase.lookup(m.matchedFoodName.orEmpty())
                        ?: IngredientNutritionDatabase.lookup(m.ingredientRaw)
                    local?.fiber?.let { it * amountG / 100f }
                }
            val foodItem = if (matched && m.matchedFoodName != null && amountG > 0f) {
                FoodItem(
                    name     = m.matchedFoodName,
                    calories = (m.matchedCalories ?: 0f) / amountG * 100f,
                    protein  = (m.matchedProtein ?: 0f) / amountG * 100f,
                    carbs    = (m.matchedCarbs ?: 0f) / amountG * 100f,
                    fat      = (m.matchedFat ?: 0f) / amountG * 100f,
                    fiber    = fiberAbs?.let { it / amountG * 100f },
                    source   = ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS
                )
            } else null
            IngredientResult(
                line     = m.ingredientRaw.ifBlank { m.ingredientName },
                parsed   = ParsedIngredient(amountG = amountG, name = m.ingredientName),
                foodItem = foodItem,
                calories = m.matchedCalories ?: 0f,
                protein  = m.matchedProtein ?: 0f,
                carbs    = m.matchedCarbs ?: 0f,
                fat      = m.matchedFat ?: 0f,
                matched  = matched,
                micros   = fiberAbs?.let { mapOf("fiber" to it) } ?: emptyMap()
            )
        }

        val servDiv = recipe.servings.coerceAtLeast(1)
        val totalCalories = ingredientResults.sumOf { it.calories.toDouble() }.toFloat()
        val totalProtein  = ingredientResults.sumOf { it.protein.toDouble() }.toFloat()
        val totalCarbs    = ingredientResults.sumOf { it.carbs.toDouble() }.toFloat()
        val totalFat      = ingredientResults.sumOf { it.fat.toDouble() }.toFloat()
        val totalFiber    = ingredientResults.sumOf { (it.micros["fiber"] ?: 0f).toDouble() }.toFloat()
        val fiberComplete = ingredientResults.filter { it.matched }.let { matched ->
            matched.isNotEmpty() && matched.all { it.micros.containsKey("fiber") }
        }

        return AnalysisResult(
            ingredients        = ingredientResults,
            totalCalories      = totalCalories,
            totalProtein       = totalProtein,
            totalCarbs         = totalCarbs,
            totalFat           = totalFat,
            caloriesPerServing = totalCalories / servDiv,
            proteinPerServing  = totalProtein / servDiv,
            carbsPerServing    = totalCarbs / servDiv,
            fatPerServing      = totalFat / servDiv,
            matchedCount       = ingredientResults.count { it.matched },
            totalCount         = ingredientResults.size,
            estimatedCount     = 0,
            totalMicros        = if (totalFiber > 0f) mapOf("fiber" to totalFiber) else emptyMap(),
            fiberComplete      = fiberComplete
        )
    }

    /**
     * Wie [analyze], aber für Zutatenzeilen, die nicht aus einem [Recipe] stammen
     * (z.B. von der mehrstufigen KI-Foto-Analyse produzierte "150g Reis"-Zeilen).
     * [servings] = 1, da eine fotografierte Mahlzeit bereits die gesamte Portion ist.
     */
    /**
     * @param allowNetwork wenn false: nur lokale DB + Wörterbuch-Cache, kein OFF und keine KI
     *        (für On-Device-/Offline-Food-Scan, Phase C).
     */
    suspend fun analyzeIngredientLines(
        lines: List<String>,
        servings: Int = 1,
        allowNetwork: Boolean = true
    ): AnalysisResult {
        // ── Pass 0: unbekannte Namen per KI einem vorhandenen eigenen Standard zuordnen ──
        if (allowNetwork) {
            try { mapUnknownToStandards(lines) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { ch.nutrisnap.app.utils.AppLog.warn("RecipeNutritionAnalyzer", "Standard-Zuordnung übersprungen", e) }
        }

        // ── Pass 1: local DB + optional OpenFoodFacts (parallel, per-ingredient) ─
        val firstPass = withContext(Dispatchers.IO) {
            coroutineScope {
                lines.map { line ->
                    async {
                        val parsed = parseIngredientLine(line)
                        if (parsed == null || parsed.name.isBlank() || parsed.name.length < 2) {
                            return@async IngredientResult(line, null, null)
                        }
                        val factor = parsed.amountG / 100f

                        // 1) Persönliche Standards (gescannt/verifiziert) vor generischer DB
                        val personal = globalDictionary?.lookup(parsed.name)
                        if (personal != null) {
                            // Fiber: zuerst Wert aus dem Standard, sonst lokale Referenz-DB
                            val personalFiber = personal.fiberPer100g
                                .takeIf { it > 0.0 }?.toFloat()
                                ?: IngredientNutritionDatabase.lookup(parsed.name)?.fiber
                                    ?.takeIf { it > 0f }
                                ?: IngredientNutritionDatabase.lookup(personal.offProductName)?.fiber
                                    ?.takeIf { it > 0f }
                            val personalFood = FoodItem(
                                name     = personal.offProductName,
                                brand    = if (personal.isVerifiedByUser) "Mein Standard" else null,
                                barcode  = personal.offProductId.takeIf { it.isNotBlank() },
                                calories = personal.kcalPer100g.toFloat(),
                                protein  = personal.proteinPer100g.toFloat(),
                                carbs    = personal.carbsPer100g.toFloat(),
                                fat      = personal.fatPer100g.toFloat(),
                                fiber    = personalFiber,
                                source   = if (personal.isVerifiedByUser)
                                    ch.nutrisnap.app.data.model.FoodSource.MANUAL
                                else
                                    ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS,
                                completenessScore = if (personal.isVerifiedByUser) 95 else 50
                            )
                            return@async IngredientResult(
                                line     = line,
                                parsed   = parsed,
                                foodItem = personalFood,
                                calories = (personalFood.calories ?: 0f) * factor,
                                protein  = (personalFood.protein ?: 0f) * factor,
                                carbs    = (personalFood.carbs ?: 0f) * factor,
                                fat      = (personalFood.fat ?: 0f) * factor,
                                matched  = true,
                                micros   = personalFood.scaledMicros(factor)
                            )
                        }

                        // 2) Generische Referenz-DB, wenn sie genau diese Zutat kennt
                        val localSearchTerms = listOf(parsed.name) +
                            listOf(parsed.name.lowercase()
                                .replace(Regex("""\b(veganes?|veganer?|vegan|fettarm|fettarme[rns]?|mager|light|frisch[er]*|bio|protein|high[- ]protein|low[- ]fat)\b"""), "")
                                .replace(Regex("""\s+"""), " ").trim())
                        fun reference(names: List<String>, find: (String) -> IngredientNutritionDatabase.Entry?) =
                            names.firstNotNullOfOrNull(find)?.let { entry ->
                                FoodItem(
                                    name     = parsed.name,
                                    calories = entry.calories,
                                    protein  = entry.protein,
                                    carbs    = entry.carbs,
                                    fat      = entry.fat,
                                    fiber    = entry.fiber,
                                    source   = ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS
                                )
                            }
                        // Danach die üblichen Werte aus dem Katalog, und erst zuletzt ein nur ähnlicher
                        // Name: Kürbis fand sonst Kürbiskerne, Griess und Speisestärke ein Ei.
                        val names = plainNames(parsed.name)
                        val localFood = reference(names, IngredientNutritionDatabase::exact)
                            ?: names.firstNotNullOfOrNull { FoodCatalog.typical(it) }?.copy(name = parsed.name)
                            ?: reference(localSearchTerms, IngredientNutritionDatabase::lookup)
                        if (localFood != null) {
                            return@async IngredientResult(
                                line     = line,
                                parsed   = parsed,
                                foodItem = localFood,
                                calories = (localFood.calories ?: 0f) * factor,
                                protein  = (localFood.protein ?: 0f) * factor,
                                carbs    = (localFood.carbs ?: 0f) * factor,
                                fat      = (localFood.fat ?: 0f) * factor,
                                matched  = true,
                                micros   = localFood.scaledMicros(factor)
                            )
                        }

                        // 3) Netzwerk: USDA/OFF (Cache nur speichern wenn noch kein persönlicher Standard)
                        val food = if (allowNetwork) {
                            // USDA (Mikros) vor OFF – sonst bleiben Priority-Nährstoffe oft leer
                            searchReferenceFood(parsed.name)?.also { found ->
                                // Automatischer Cache, kein Nutzer-Standard
                                globalDictionary?.save(
                                    originalName    = parsed.name,
                                    offProductId    = found.barcode.orEmpty(),
                                    offProductName  = found.name,
                                    kcalPer100g     = (found.calories ?: 0f).toDouble(),
                                    proteinPer100g  = (found.protein  ?: 0f).toDouble(),
                                    carbsPer100g    = (found.carbs    ?: 0f).toDouble(),
                                    fatPer100g      = (found.fat      ?: 0f).toDouble(),
                                    fiberPer100g    = (found.fiber    ?: 0f).toDouble(),
                                    verifiedByUser  = false
                                )
                            }
                        } else null
                        if (food != null) {
                            IngredientResult(
                                line     = line,
                                parsed   = parsed,
                                foodItem = food,
                                // Unbekannte Werte fliessen als 0 in die Rezept-Summe ein (analog zum
                                // fiberComplete-Flag unten waere eine explizite "unvollstaendig"-Markierung
                                // pro Makro denkbar, aber ausserhalb des DB-Scopes dieser Aenderung).
                                calories = (food.calories ?: 0f) * factor,
                                protein  = (food.protein  ?: 0f) * factor,
                                carbs    = (food.carbs    ?: 0f) * factor,
                                fat      = (food.fat      ?: 0f) * factor,
                                matched  = true,
                                micros   = food.scaledMicros(factor)
                            )
                        } else {
                            IngredientResult(line, parsed, null)
                        }
                    }
                }.map { it.await() }
            }
        }

        // ── Pass 2: AI estimate for whatever is still unmatched (nur online) ───────
        val unmatched = firstPass.filter { !it.matched && it.parsed != null }
        val results: List<IngredientResult> = if (unmatched.isEmpty() || !allowNetwork) {
            firstPass
        } else {
            val apiKey = ch.nutrisnap.app.data.api.GroqApiKey.get()
            val estimates = if (apiKey.isNotBlank()) {
                // War bisher NICHT auf Dispatchers.IO gewrappt -> blockierende
                // Netzwerkcalls liefen auf dem Aufrufer-Dispatcher (i.d.R. Main aus
                // viewModelScope.launch) -> NetworkOnMainThreadException-Risiko.
                withContext(Dispatchers.IO) {
                    runCatching { estimateViaAi(unmatched.mapNotNull { it.parsed?.name }, apiKey) }.getOrNull()
                }
            } else null

            if (estimates == null) {
                firstPass
            } else {
                firstPass.map { r ->
                    if (r.matched || r.parsed == null) return@map r
                    val est = estimates[r.parsed.name] ?: return@map r
                    val factor = r.parsed.amountG / 100f
                    // AI liefert oft keine Fiber → lokale Referenz nachziehen (auch 0 g gültig)
                    val localFiber = IngredientNutritionDatabase.lookup(r.parsed.name)?.fiber
                    val aiFood = FoodItem(
                        name     = r.parsed.name,
                        calories = est.calories,
                        protein  = est.protein,
                        carbs    = est.carbs,
                        fat      = est.fat,
                        fiber    = localFiber,
                        source   = ch.nutrisnap.app.data.model.FoodSource.OPEN_FOOD_FACTS
                    )
                    r.copy(
                        foodItem  = aiFood,
                        calories  = est.calories * factor,
                        protein   = est.protein  * factor,
                        carbs     = est.carbs    * factor,
                        fat       = est.fat      * factor,
                        matched   = true,
                        estimated = true,
                        micros    = aiFood.scaledMicros(factor)
                    )
                }
            }
        }

        val servingsF = servings.coerceAtLeast(1).toFloat()
        val totCal   = results.sumOf { it.calories.toDouble() }.toFloat()
        val totProt  = results.sumOf { it.protein.toDouble() }.toFloat()
        val totCarb  = results.sumOf { it.carbs.toDouble() }.toFloat()
        val totFat   = results.sumOf { it.fat.toDouble() }.toFloat()

        return AnalysisResult(
            ingredients        = results,
            totalCalories      = totCal,
            totalProtein       = totProt,
            totalCarbs         = totCarb,
            totalFat           = totFat,
            caloriesPerServing = totCal  / servingsF,
            proteinPerServing  = totProt / servingsF,
            carbsPerServing    = totCarb / servingsF,
            fatPerServing      = totFat  / servingsF,
            matchedCount       = results.count { it.matched },
            totalCount         = results.size,
            estimatedCount     = results.count { it.estimated },
            totalMicros        = sumMicros(results.map { it.micros }),
            fiberComplete      = results.filter { it.matched }
                .let { matched -> matched.isNotEmpty() && matched.all { it.micros.containsKey("fiber") } }
        )
    }

    // ── AI nutrition estimate ───────────────────────────────────────────────────

    private data class AiNutritionEntry(
        val calories: Float, val protein: Float, val carbs: Float, val fat: Float
    )

    /**
     * Asks LLM to estimate per-100g macros for a batch of ingredient names that
     * neither the local DB nor OpenFoodFacts could resolve. One request covers
     * the whole batch, returning a JSON object keyed by ingredient name so
     * results can be matched back up regardless of response order.
     * Uses Gemini (primary) with Groq fallback.
     */
    private suspend fun estimateViaAi(names: List<String>, apiKey: String): Map<String, AiNutritionEntry>? = coroutineScope {
        val distinctNames = names.distinct().take(25) // sane upper bound per recipe
        if (distinctNames.isEmpty()) return@coroutineScope null

        val listText = distinctNames.joinToString("\n") { "- $it" }
        val systemPrompt = """
            You are a nutrition database. For each food/ingredient name given, return
            estimated nutrition values PER 100 GRAMS (raw/uncooked unless the name
            implies otherwise, e.g. "cooked rice"). Use standard reference values
            (USDA-style) — best estimate, not a real lookup, is fine.

            Respond with ONLY a JSON object, no markdown, no explanation, in this
            exact shape:
            {"items": [
              {"name": "<the exact name as given>", "calories": <kcal per 100g>, "protein": <g per 100g>, "carbs": <g per 100g>, "fat": <g per 100g>}
            ]}

            If a name is not a real food (e.g. "optional", "to taste", "garnish"),
            return zeros for all four values for that item — do not omit it.
        """.trimIndent()

        val userMessage = "Ingredients:\n$listText"

        fun callGroq(): Map<String, AiNutritionEntry>? {
            // llama-3.1-8b-instant von Groq am 17.06.2026 deprecated (model_not_found).
            // Ersatz laut Groq: https://console.groq.com/docs/deprecations
            val payload = JSONObject().apply {
                put("model", "openai/gpt-oss-20b")
                put("temperature", 0.2)
                put("max_tokens", 1200)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply { put("role", "system"); put("content", systemPrompt) })
                    put(JSONObject().apply { put("role", "user"); put("content", userMessage) })
                })
            }
            val req = Request.Builder()
                .url(GROQ_URL)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val raw = aiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string() ?: return null
            }
            val content = JSONObject(raw)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")
                ?: return null
            return parseAiResponse(content)
        }

        if (!GeminiService.isUsable()) {
            return@coroutineScope callGroq()
        }

        // Parallel-Race statt sequentiellem Fallback: vermeidet worst-case
        // Latenz von "Gemini-Timeout + Groq-Call".
        val geminiJob: Deferred<Map<String, AiNutritionEntry>?> = async {
            val result = GeminiService.generateText(
                prompt = userMessage,
                systemPrompt = systemPrompt,
                temperature = 0.2,
                maxTokens = 1200
            )
            if (result.isSuccess) parseAiResponse(result.getOrThrow()) else null
        }
        val groqJob: Deferred<Map<String, AiNutritionEntry>?> = async { runCatching { callGroq() }.getOrNull() }

        val (winnerJob, winnerResult) = select<Pair<Deferred<Map<String, AiNutritionEntry>?>, Map<String, AiNutritionEntry>?>> {
            geminiJob.onAwait { geminiJob to it }
            groqJob.onAwait { groqJob to it }
        }
        val loserJob = if (winnerJob === geminiJob) groqJob else geminiJob

        if (winnerResult != null) {
            loserJob.cancel()
            winnerResult
        } else {
            loserJob.await()
        }
    }

    /**
     * Erkennt, wenn ein Zutatenname im Rezept dasselbe Lebensmittel wie einer der eigenen Standards
     * meint, aber anders geschrieben ist (Synonym, Sprache, Mehrzahl, Zubereitung). Nur Namen mit
     * ähnlichen Standards werden gefragt – ein einziger KI-Aufruf pro Rezept, nur bei Bedarf.
     */
    private suspend fun mapUnknownToStandards(lines: List<String>) {
        val dict = globalDictionary ?: return
        val pending = LinkedHashMap<String, List<ch.nutrisnap.app.data.db.entity.GlobalIngredientMatch>>()
        for (line in lines) {
            if (pending.size >= 15) break
            val name = parseIngredientLine(line)?.name?.takeIf { it.length >= 2 } ?: continue
            if (pending.containsKey(name) || dict.covers(name)) continue
            val candidates = dict.candidatesFor(name)
            if (candidates.isNotEmpty()) pending[name] = candidates
        }
        if (pending.isEmpty()) return

        val system = """
            You map ingredient names from a recipe to the user's own ingredient list.
            For each ingredient choose ONE candidate only if it is the SAME food: spelling variant,
            plural, synonym, translation (German/English/French), or just a preparation
            (grated, raw, chopped, fresh). If it is a different food or a product form with clearly
            different nutrition (milk vs cream, light vs regular, sweetened vs unsweetened,
            oil vs whole nut, powder vs fresh, spread vs cookie) or you are unsure, answer "NONE".
            Respond with ONLY JSON, no markdown:
            {"matches":[{"ingredient":"<exact name as given>","match":"<exact candidate or NONE>"}]}
        """.trimIndent()
        val user = JSONArray().apply {
            pending.forEach { (name, cands) ->
                put(JSONObject().apply {
                    put("ingredient", name)
                    put("candidates", JSONArray(cands.map { it.originalName }))
                })
            }
        }.toString()

        val content = withTimeoutOrNull(8_000L) { askLlm(system, user) } ?: return
        val json = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val matches = JSONObject(json).optJSONArray("matches") ?: return
        for (i in 0 until matches.length()) {
            val o = matches.optJSONObject(i) ?: continue
            val ingredient = o.optString("ingredient")
            val answer = o.optString("match").trim()
            val cands = pending[ingredient] ?: continue
            // nur exakte Kandidaten akzeptieren, nie eine frei erfundene Antwort
            val chosen = cands.firstOrNull { it.originalName.equals(answer, ignoreCase = true) } ?: continue
            dict.rememberAlias(ingredient, chosen)
        }
    }

    /** Freitext-Anfrage an Gemini und Groq parallel, nimmt die schnellere gültige Antwort. */
    private suspend fun askLlm(systemPrompt: String, userMessage: String): String? = coroutineScope {
        val apiKey = ch.nutrisnap.app.data.api.GroqApiKey.get()

        fun callGroq(): String? {
            val payload = JSONObject().apply {
                put("model", "openai/gpt-oss-20b")
                put("temperature", 0.0)
                put("max_tokens", 800)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply { put("role", "system"); put("content", systemPrompt) })
                    put(JSONObject().apply { put("role", "user"); put("content", userMessage) })
                })
            }
            val req = Request.Builder()
                .url(GROQ_URL)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val raw = aiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string() ?: return null
            }
            return JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")
        }

        val jobs = mutableListOf<Deferred<String?>>()
        if (GeminiService.isUsable()) {
            jobs += async {
                GeminiService.generateText(
                    prompt = userMessage, systemPrompt = systemPrompt, temperature = 0.0, maxTokens = 800
                ).getOrNull()
            }
        }
        if (apiKey.isNotBlank()) {
            jobs += async(Dispatchers.IO) { runCatching { callGroq() }.getOrNull() }
        }
        if (jobs.isEmpty()) return@coroutineScope null

        val first = select<String?> { jobs.forEach { j -> j.onAwait { it } } }
        if (first != null) {
            jobs.forEach { it.cancel() }
            first
        } else {
            jobs.firstNotNullOfOrNull { runCatching { it.await() }.getOrNull() }
        }
    }

    private fun parseAiResponse(content: String): Map<String, AiNutritionEntry>? {
        val jsonText = content.trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

        val items = try { JSONObject(jsonText).optJSONArray("items") } catch (e: Exception) {
            ch.nutrisnap.app.utils.AppLog.warn("RecipeNutritionAnalyzer", "KI-Antwort kein gültiges JSON", e); null
        } ?: return null
        val map = mutableMapOf<String, AiNutritionEntry>()
        for (i in 0 until items.length()) {
            val obj  = items.getJSONObject(i)
            val name = obj.optString("name")
            if (name.isBlank()) continue
            map[name] = AiNutritionEntry(
                calories = obj.optDouble("calories", 0.0).toFloat(),
                protein  = obj.optDouble("protein", 0.0).toFloat(),
                carbs    = obj.optDouble("carbs", 0.0).toFloat(),
                fat      = obj.optDouble("fat", 0.0).toFloat()
            )
        }
        return map.ifEmpty { null }
    }
}
