package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.api.withServerKeys
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ch.nutrisnap.app.BuildConfig
import org.json.JSONObject
import java.util.concurrent.TimeUnit

@Serializable
data class RecipeIngredient(
    val name: String = "",
    val amount: String = "",
    val calories: Float = 0f,
    val protein: Float = 0f,
    val carbs: Float = 0f,
    val fat: Float = 0f
)

@Serializable
data class GeneratedRecipe(
    val title: String = "",
    val description: String = "",
    val ingredients: List<String> = emptyList(),
    val structuredIngredients: List<RecipeIngredient> = emptyList(),
    val steps: List<String> = emptyList(),
    val servings: Int = 2,
    val prepTimeMinutes: Int = 30,
    val calories: Float = 0f,
    val protein: Float = 0f,
    val carbs: Float = 0f,
    val fat: Float = 0f
) {
    fun effectiveIngredients(): List<RecipeIngredient> =
        if (structuredIngredients.isNotEmpty()) structuredIngredients
        else ingredients.map { RecipeIngredient(name = it, amount = "") }
}

/** Timing-Wunsch für den Tagesplan bzgl. Training. */
enum class WorkoutTiming { NONE, PRE, POST, BOTH }

/** Kochgerät, für das ein Rezept erstellt bzw. angepasst werden soll. */
enum class CookingMethod(val label: String) {
    STOVETOP("Pfanne/Herd"),
    OVEN("Backofen"),
    STEAM_OVEN("Dampfgarer/Kombi-Dampfgarer"),
    SMART("Smart-Mix")
}

@Serializable
data class PlannedMeal(
    val mealType: String = "LUNCH",
    val title: String = "",
    val description: String = "",
    /** "Pre-Workout" / "Post-Workout" / leer */
    val timing: String = "",
    val calories: Float = 0f,
    val protein: Float = 0f,
    val carbs: Float = 0f,
    val fat: Float = 0f,
    val fiber: Float = 0f
)

@Serializable
data class DayPlan(
    val meals: List<PlannedMeal> = emptyList(),
    val totalCalories: Float = 0f,
    val totalProtein: Float = 0f,
    val totalCarbs: Float = 0f,
    val totalFat: Float = 0f,
    val totalFiber: Float = 0f,
    val note: String = ""
)

private fun isUrl(input: String): Boolean {
    val trimmed = input.trim()
    return trimmed.startsWith("http://") || trimmed.startsWith("https://")
}

class GroqRecipeGeneratorService {
    private val client = OkHttpClient.Builder()
        .withServerKeys()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    suspend fun generateRecipe(
        userInput: String,
        cookingMethod: CookingMethod = CookingMethod.STOVETOP,
        applianceModel: String = ""
    ): Result<GeneratedRecipe> = withContext(Dispatchers.IO) {
        tryProvider(prompt = buildPrompt(userInput) + applianceHint(cookingMethod, applianceModel))
    }

    /** Generiert ein Rezept aus einer Liste vorhandener Zutaten (z.B. "was ist im Kühlschrank"). */
    suspend fun generateFromIngredients(
        ingredients: List<String>,
        note: String = "",
        cookingMethod: CookingMethod = CookingMethod.STOVETOP,
        applianceModel: String = ""
    ): Result<GeneratedRecipe> = withContext(Dispatchers.IO) {
        tryProvider(prompt = buildIngredientsPrompt(ingredients, note) + applianceHint(cookingMethod, applianceModel))
    }

    /**
     * Generiert ein Gericht, das möglichst genau in die noch übrigen Tages-Makros passt
     * ("Fill Up"). mealLabel z.B. "Abendessen" oder "Snack".
     */
    suspend fun generateFillUp(
        remainingCalories: Float,
        remainingProtein: Float,
        remainingCarbs: Float,
        remainingFat: Float,
        mealLabel: String,
        cookingMethod: CookingMethod = CookingMethod.STOVETOP,
        applianceModel: String = ""
    ): Result<GeneratedRecipe> = withContext(Dispatchers.IO) {
        tryProvider(prompt = buildFillUpPrompt(remainingCalories, remainingProtein, remainingCarbs, remainingFat, mealLabel) + applianceHint(cookingMethod, applianceModel))
    }

    /** Überrascht mit einem komplett zufälligen, alltagstauglichen Rezept. */
    suspend fun generateRandom(
        cookingMethod: CookingMethod = CookingMethod.STOVETOP,
        applianceModel: String = ""
    ): Result<GeneratedRecipe> = withContext(Dispatchers.IO) {
        tryProvider(prompt = buildRandomPrompt() + applianceHint(cookingMethod, applianceModel))
    }

    /** Generiert einen kompletten Tages-Essensplan basierend auf Kalorien-/Makroziel und Präferenzen. */
    suspend fun generateDayPlan(
        targetCalories: Float,
        targetProtein: Float,
        targetFiber: Float,
        includeBreakfast: Boolean,
        mealCount: Int,
        highVolume: Boolean,
        workoutTiming: WorkoutTiming,
        mustUseIngredients: List<String>,
        extraNotes: String,
        cookingMethod: CookingMethod = CookingMethod.STOVETOP,
        applianceModel: String = ""
    ): Result<DayPlan> = withContext(Dispatchers.IO) {
        tryDayPlanProvider(
            prompt = buildDayPlanPrompt(
                targetCalories, targetProtein, targetFiber, includeBreakfast,
                mealCount, highVolume, workoutTiming, mustUseIngredients, extraNotes
            ) + applianceHint(cookingMethod, applianceModel)
        )
    }

    /**
     * Schreibt NUR die Zubereitung eines bestehenden Rezepts auf ein anderes Kochgerät um
     * (z.B. Reis in der Pfanne → Reis im Dampfgarer). Zutaten und Nährwerte bleiben fix,
     * nur steps/description/prepTimeMinutes werden ans Zielgerät angepasst.
     */
    suspend fun adaptRecipeMethod(
        recipe: GeneratedRecipe,
        targetMethod: CookingMethod,
        applianceModel: String = ""
    ): Result<GeneratedRecipe> = withContext(Dispatchers.IO) {
        tryProvider(prompt = buildAdaptPrompt(recipe, targetMethod, applianceModel))
            .map { adapted -> adapted.copy(
                structuredIngredients = recipe.effectiveIngredients(),
                ingredients = recipe.ingredients,
                calories = recipe.calories, protein = recipe.protein,
                carbs = recipe.carbs, fat = recipe.fat, servings = recipe.servings
            ) }
    }

    /**
     * Echte Betriebsarten eines V-ZUG Combi-Steam(-artigen) Kombi-Dampfgarers, recherchiert aus
     * der offiziellen Bedienungsanleitung - NICHT die Dutzenden fest gespeicherten Werksrezepte
     * (R-/G-Nummern), die an fixe Fertiggerichte gebunden sind und für frei generierte Rezepte
     * nicht sinnvoll auswählbar wären.
     */
    private val STEAM_OVEN_MODES = """
- Dämpfen (30-100°C, meist 100°C): Gemüse, Reis/Getreide, Hülsenfrüchte, Eierspeisen, Pochieren von Fleisch/Geflügel/Fisch
- Regenerieren (100-150°C, meist 120°C): Aufwärmen von bereits gegarten Speisen
- Profi-Backen (100-230°C, meist 210°C): Brot/Gebäck mit glänzender Kruste
- Heissluft / Heissluft feucht / Heissluft + Beschwaden (je 30-230°C, meist 180°C): Kuchen, Braten, Gratin, Auflauf
- Zartgaren: angebratenes Fleisch bei niedriger Temperatur schonend bis zur Kerntemperatur weitergaren (kein fixer Zeitwert, sondern bis Zieltemperatur erreicht ist)
- GarAutomatik (A1-A14, je nach Lebensmittelgruppe, Bräunungsgrad schwach/mittel/stark wählbar): erkennt Menge/Form selbst, für Alltagsrezepte
""".trimIndent()

    /** Baut den geräte-spezifischen Zusatzhinweis für den Prompt. Leer für STOVETOP ohne Gerätemodell. */
    private fun applianceHint(method: CookingMethod, applianceModel: String): String {
        val modelPart = if (applianceModel.isNotBlank()) " (konkretes Modell: $applianceModel)" else ""
        return when (method) {
            CookingMethod.STOVETOP -> "\n\nZubereitung: klassisch auf dem Herd/in der Pfanne."
            CookingMethod.OVEN -> "\n\nZubereitung: im Backofen$modelPart. Gib in den Schritten konkrete Ofen-Temperatur (°C, Ober-/Unterhitze oder Heissluft) und Backzeit an."
            CookingMethod.STEAM_OVEN -> """

Zubereitung: im Kombi-Dampfgarer$modelPart. Wähle eine dieser ECHTEN Betriebsarten (keine erfundenen Programmnamen):
$STEAM_OVEN_MODES
Gib in den Schritten den genauen Betriebsart-Namen, Temperatur (°C) und Garzeit an (bei Zartgaren die Ziel-Kerntemperatur statt fixer Zeit).
"""
            CookingMethod.SMART -> """

Zubereitung: Wähle für JEDE Komponente des Gerichts (z.B. Protein, Beilage, Gemüse) einzeln
das am besten geeignete Gerät aus - Pfanne/Herd, Backofen oder Kombi-Dampfgarer$modelPart.
Falls Kombi-Dampfgarer gewählt wird, nur diese ECHTEN Betriebsarten verwenden (keine erfundenen Programmnamen):
$STEAM_OVEN_MODES
Nutze NICHT zwangsläufig nur ein Gerät für alles. Wenn es Zeit spart oder das Ergebnis
verbessert, verteile die Komponenten auf mehrere Geräte, die PARALLEL laufen (z.B. Fleisch
scharf in der Pfanne anbraten, während die Beilage gleichzeitig im Ofen/Dampfgarer gart) -
zeitlich unabhängige Schritte sollen nicht unnötig nacheinander im selben Gerät passieren.
Beginne JEDEN Zubereitungsschritt mit dem gewählten Gerät in Klammern plus einer sehr kurzen
Begründung (3-6 Wörter), damit der Nutzer die Wahl auf einen Blick nachvollziehen und bei
Bedarf abweichen kann, z.B.:
"(Pfanne – bräunt schön knusprig) Hähnchenbrust bei starker Hitze anbraten..."
"(Dämpfen, 100°C – bleibt saftig & schonend) Süsskartoffeln 20 Min. dampfgaren..."
Wenn zwei Schritte auf unterschiedlichen Geräten zeitlich parallel laufen sollen, mach das
in den Schritten explizit klar (z.B. "gleichzeitig", "während Schritt 1 läuft").
"""
        }
    }

    private fun buildPrompt(userInput: String): String {
        val isCaption = !isUrl(userInput) && userInput.length > 80

        val taskDescription = if (isCaption) {
            """
Du bist ein erfahrener Ernährungsberater und Koch.
Der Benutzer hat folgenden Text eingefügt (z.B. einen kopierten Instagram/TikTok-Caption oder ein Rezept aus dem Internet):

""${'"'}
$userInput
""${'"'}

Extrahiere daraus alle Zutaten und Zubereitungsschritte. Falls Mengenangaben fehlen, schätze realistische Werte.
Falls kein Rezepttitel erkennbar ist, erfinde einen passenden deutschen Namen.
Übersetze alles ins Deutsche (auch wenn die Quelle Englisch ist) und verwende metrische Einheiten.
Abschnittsüberschriften (z.B. "For the chicken", "For the sauce", "Served with") strukturieren nur –
sie sind keine Zutaten und dürfen nicht in ingredients/structuredIngredients landen.
Zutaten flach und eindeutig auflisten: eine Zutat pro Eintrag, ohne Abschnittspräfix im Namen.
""".trimIndent()
        } else {
            "Erstelle ein realistisches Rezept für: $userInput"
        }

        return """
Du bist ein erfahrener Ernährungsberater und Koch.
$taskDescription

$LANGUAGE_RULES

$COMPLETE_INGREDIENT_RULES

$NUTRITION_RULES

$JSON_SCHEMA_HINT
""".trimIndent()
    }

    private val LANGUAGE_RULES = """
SPRACHE (strikt):
- Titel, Beschreibung, ALLE Zutatenamen und ALLE Zubereitungsschritte AUSSCHLIESSLICH auf Deutsch.
- Kein Denglisch, keine englischen Produktnamen oder Formulierungen.
- Beispiele: „Kakaopulver“ statt „cocoa powder“, „karamellisiertes veganes Proteinpulver“ statt
  „caramel flavoured vegan protein powder“, „zerbröselte Erdnüsse“ statt „zerkrümelt peanuts“,
  „Schokoraspel“ statt „chocolate shavings“, „Tupfer Erdnussbutter“ statt „blobs of peanut butter“.
- Markennamen oder exakte Produktbezeichnungen nur behalten, wenn sie auf Deutsch gebräuchlich sind;
  sonst sinngemäß ins Deutsche übersetzen.
- Mengenangaben und Einheiten metrisch (g, ml, EL, TL, Stück) – nie cups, oz, °F.
""".trimIndent()

    private val COMPLETE_INGREDIENT_RULES = """
VOLLSTÄNDIGE ZUTATENLISTE (Pflicht):
- Liste JEDE Zutat mit Menge, die im Gericht landet — nicht nur die „Hauptzutaten“.
- Immer mit angeben, wenn im Gericht üblich: Speiseöl/Butter/Ghee, Zwiebel, Knoblauch,
  Ingwer, Tomatenmark, Bouillon/Brühe, Milch/Sahne/Joghurt, alle Gewürze (einzeln mit Menge,
  z.B. „1 TL Kurkuma“, „½ TL Garam Masala“), Salz, Pfeffer, frische Kräuter.
- Auch kleine Mengen tracken: 1 EL Öl ≈ 14 g / ~120 kcal — das darf nicht fehlen.
- Keine Schritte mit Zutaten, die nicht in structuredIngredients stehen
  (z.B. wenn Schritt „Zwiebel anbraten“ sagt → Zwiebel muss in der Liste sein).
- Typisches Curry/Pfannengericht: 8–15 Zutatenzeilen, nicht 2–3.
- Abschnittsköpfe sind KEINE Zutaten: „For the chicken:“, „Für die Sauce:“, „Ingredients (serves 2):“,
  „Marinade:“, „Dressing:“ usw. niemals als name/amount übernehmen.
- Jede Zutat als eigene klare Zeile: Menge + deutscher Name (z.B. „2 Hähnchenbrüste“, „1 EL Olivenöl“).
  Keine Präfixe wie „Für Hähnchen: …“ im Zutatennamen.
- Keine Duplikate: dieselbe Zutat nur einmal, Mengen zusammenfassen wenn nötig.
""".trimIndent()

    private val NUTRITION_RULES = """
NÄHRWERTE:
- structuredIngredients: kcal/P/KH/F = GESAMT für die genannte Menge (nicht pro 100 g).
- Toplevel calories/protein/carbs/fat = PRO PORTION (= Summe aller structuredIngredients / servings).
- Referenz pro 100 g: Hühnerbrust 165 kcal/31 g P/3,6 g F; Reis gekocht 130/2,7/0,3;
  Reis roh 350/7/1; Butter 717/0,9/81; Olivenöl 884/0/100; Zwiebel 40/1/0,1;
  Knoblauch 149/6/0,5; Tomatenmark 82/4/0,5; Vollmilch 64/3,4/3,6.
- Plausibilität: 400 g Hühnerbrust allein ≈ 660 kcal — Toplevel-Portionen müssen dazu passen.
""".trimIndent()

    private val JSON_SCHEMA_HINT = """
Antworte NUR mit folgendem JSON (kein Markdown, keine Erklärungen).
Alle Strings (title, description, name, steps) müssen auf Deutsch sein:
{
  "title": "Hähnchen-Curry mit Reis",
  "description": "Würziges indisch inspiriertes Curry mit zartem Hähnchen.",
  "structuredIngredients": [
    {"name": "Hühnerbrust", "amount": "400g", "calories": 660, "protein": 124.0, "carbs": 0.0, "fat": 14.4},
    {"name": "Speiseöl", "amount": "1 EL", "calories": 120, "protein": 0.0, "carbs": 0.0, "fat": 14.0},
    {"name": "Zwiebel", "amount": "1 Stück", "calories": 40, "protein": 1.0, "carbs": 9.0, "fat": 0.1},
    {"name": "Garam Masala", "amount": "1 TL", "calories": 8, "protein": 0.3, "carbs": 1.5, "fat": 0.3}
  ],
  "ingredients": ["400g Hühnerbrust", "1 EL Speiseöl", "1 Zwiebel", "1 TL Garam Masala"],
  "steps": ["Zwiebel in Öl anbraten.", "Hühnerbrust würzen und mitgaren."],
  "servings": 4,
  "prepTimeMinutes": 30,
  "calories": 207,
  "protein": 31.3,
  "carbs": 2.6,
  "fat": 7.2
}

calories/protein/carbs/fat auf Toplevel = Werte PRO PORTION.
Werte in structuredIngredients = GESAMT für die gesamte Zutatenmenge.
ingredients[] muss dieselben Positionen wie structuredIngredients abdecken (amount + name).
""".trimIndent()

    private fun buildIngredientsPrompt(ingredients: List<String>, note: String): String {
        val list = ingredients.filter { it.isNotBlank() }.joinToString("\n") { "- $it" }
        val noteBlock = if (note.isNotBlank()) "\nZusätzlicher Wunsch: $note" else ""
        return """
Du bist ein erfahrener Koch, spezialisiert auf Resteverwertung ("was kann ich mit dem kochen, das ich gerade zuhause habe").

Diese Zutaten sind vorhanden:
$list
$noteBlock

Erstelle ein realistisches, alltagstaugliches Rezept, das MÖGLICHST VIELE dieser Zutaten verwendet.
Du darfst übliche Grundzutaten annehmen (Salz, Pfeffer, Öl, Wasser, Gewürze, Zwiebel, Knoblauch),
auch wenn sie nicht in der Liste stehen — und MUSST sie mit Menge und Nährwerten listen.
Falls für ein rundes Gericht 1–2 weitere typische Haushaltszutaten fehlen, darfst du sie ergänzen.
Erfinde KEINE exotischen Zutaten, die die Person offensichtlich nicht hat.

$LANGUAGE_RULES

$COMPLETE_INGREDIENT_RULES

$NUTRITION_RULES

$JSON_SCHEMA_HINT
""".trimIndent()
    }

    private fun buildFillUpPrompt(
        remainingCalories: Float,
        remainingProtein: Float,
        remainingCarbs: Float,
        remainingFat: Float,
        mealLabel: String
    ): String {
        return """
Du bist ein erfahrener Ernährungsberater und Koch. Die Person hat heute noch folgendes Kalorien-/Makro-Budget übrig
und möchte damit ihr(e) $mealLabel bestreiten:

- Kalorien: ca. ${remainingCalories.roundToIntSafe()} kcal
- Protein: ca. ${remainingProtein.roundToIntSafe()} g
- Kohlenhydrate: ca. ${remainingCarbs.roundToIntSafe()} g
- Fett: ca. ${remainingFat.roundToIntSafe()} g

Erfinde ein leckeres, alltagstaugliches Gericht, dessen Nährwerte PRO PORTION so nah wie möglich an diesem Budget liegen
(Toleranz ca. ±10%). Bevorzuge eine ausgewogene, proteinreiche Mahlzeit. Wenn das Budget sehr klein ist (< 300 kcal),
schlage einen Snack statt einer ganzen Mahlzeit vor. Setze "servings" auf 1, damit die Toplevel-Werte direkt einer Portion entsprechen.

$LANGUAGE_RULES

$COMPLETE_INGREDIENT_RULES

$NUTRITION_RULES

$JSON_SCHEMA_HINT
""".trimIndent()
    }

    private fun buildRandomPrompt(): String {
        val cuisines = listOf(
            "italienisch", "asiatisch (wok)", "mexikanisch", "mediterran", "indisch (mild)",
            "skandinavisch", "amerikanisch (BBQ-Style)", "griechisch", "orientalisch",
            "schweizerisch/alpin", "japanisch", "thailändisch", "spanisch"
        )
        val styles = listOf(
            "schnell (unter 20 Min.)", "proteinreich & fitnessfreundlich", "gemütliches Comfort Food",
            "vegetarisch", "One-Pot", "für Meal Prep geeignet", "leicht & sommerlich", "herzhaft & deftig"
        )
        val cuisine = cuisines.random()
        val style = styles.random()
        return """
Überrasche mich mit einem kreativen, aber alltagstauglichen Rezept. Stil: $cuisine, $style.
Es soll mit haushaltsüblichen, in der Schweiz/Europa gut erhältlichen Zutaten machbar sein.

$LANGUAGE_RULES

Berechne die Nährwerte EXAKT basierend auf echten Zutatenmengen.
Referenzwerte pro 100g: Hühnerbrust=165kcal/31gP, Parmesan=431kcal/38gP,
Ricotta=174kcal/11gP, Hackfleisch=250kcal/17gP, Pasta=350kcal/13gP,
Reis=130kcal/3gP, Ei=155kcal/13gP, Butter=717kcal/1gP.

$JSON_SCHEMA_HINT
""".trimIndent()
    }

    private fun buildDayPlanPrompt(
        targetCalories: Float,
        targetProtein: Float,
        targetFiber: Float,
        includeBreakfast: Boolean,
        mealCount: Int,
        highVolume: Boolean,
        workoutTiming: WorkoutTiming,
        mustUseIngredients: List<String>,
        extraNotes: String
    ): String {
        val breakfastHint = if (includeBreakfast)
            "Das Frühstück soll enthalten sein."
        else
            "Kein Frühstück einplanen (z.B. Intervallfasten) — nur Mittagessen/Abendessen/Snacks."

        val volumeHint = if (highVolume)
            "Bevorzuge High-Volume-Gerichte (viel Volumen/Sättigung bei den vorgegebenen Kalorien, z.B. viel Gemüse, magere Proteine, wenig Fett/Öl)."
        else ""

        val workoutHint = when (workoutTiming) {
            WorkoutTiming.NONE -> ""
            WorkoutTiming.PRE -> "Die Person trainiert HEUTE. Eine Mahlzeit soll als Pre-Workout-Mahlzeit markiert werden (leicht verdaulich, moderate Carbs, timing=\"Pre-Workout\")."
            WorkoutTiming.POST -> "Die Person trainiert HEUTE. Eine Mahlzeit soll als Post-Workout-Mahlzeit markiert werden (proteinreich, timing=\"Post-Workout\")."
            WorkoutTiming.BOTH -> "Die Person trainiert HEUTE. Plane sowohl eine Pre-Workout- als auch eine Post-Workout-Mahlzeit ein (timing=\"Pre-Workout\" bzw. \"Post-Workout\")."
        }

        val ingredientsHint = if (mustUseIngredients.isNotEmpty())
            "Diese Zutaten sollen über den Tag verteilt vorkommen: ${mustUseIngredients.joinToString(", ")}."
        else ""

        val notesHint = if (extraNotes.isNotBlank()) "Zusätzliche Wünsche: $extraNotes" else ""

        return """
Du bist ein erfahrener Ernährungsberater. Erstelle einen kompletten Tages-Essensplan mit genau $mealCount Mahlzeiten.

Tagesziele:
- Kalorien: ca. ${targetCalories.roundToIntSafe()} kcal
- Protein: ca. ${targetProtein.roundToIntSafe()} g
- Ballaststoffe: ca. ${targetFiber.roundToIntSafe()} g

$breakfastHint
$volumeHint
$workoutHint
$ingredientsHint
$notesHint

$LANGUAGE_RULES

Jedes Element im "meals"-Array braucht ein mealType-Feld mit genau einem der Werte:
"BREAKFAST", "LUNCH", "DINNER", "SNACK".
Die Summe aller Mahlzeiten-Kalorien soll möglichst nah am Tagesziel liegen (Toleranz ca. ±10%).

Berechne die Nährwerte EXAKT basierend auf echten Zutatenmengen.
Referenzwerte pro 100g: Hühnerbrust=165kcal/31gP, Parmesan=431kcal/38gP,
Ricotta=174kcal/11gP, Hackfleisch=250kcal/17gP, Pasta=350kcal/13gP,
Reis=130kcal/3gP, Ei=155kcal/13gP, Butter=717kcal/1gP.
Ballaststoffreiche Referenzwerte pro 100g: Vollkornprodukte=8-10g, Hülsenfrüchte=6-8g, Gemüse=2-4g, Obst=2-3g.

Antworte NUR mit folgendem JSON (kein Markdown, keine Erklärungen):
{
  "meals": [
    {
      "mealType": "BREAKFAST",
      "title": "Name der Mahlzeit",
      "description": "Kurze Beschreibung mit Hauptzutaten/Mengen",
      "timing": "",
      "calories": 450,
      "protein": 30.0,
      "carbs": 40.0,
      "fat": 15.0,
      "fiber": 8.0
    }
  ],
  "totalCalories": 2000,
  "totalProtein": 150.0,
  "totalCarbs": 200.0,
  "totalFat": 60.0,
  "totalFiber": 32.0,
  "note": "Kurzer Hinweis oder Tipp zum Plan (1 Satz)"
}

Das "timing"-Feld nur bei Pre-/Post-Workout-Mahlzeiten befüllen ("Pre-Workout" / "Post-Workout"), sonst leeren String lassen.
""".trimIndent()
    }

    private fun buildAdaptPrompt(recipe: GeneratedRecipe, targetMethod: CookingMethod, applianceModel: String): String {
        val ingredientsList = recipe.effectiveIngredients().joinToString("\n") { "- ${it.amount} ${it.name}" }
        val stepsList = recipe.steps.joinToString("\n") { "- $it" }
        val modelPart = if (applianceModel.isNotBlank()) " (konkretes Modell: $applianceModel)" else ""
        val methodInstruction = when (targetMethod) {
            CookingMethod.STOVETOP -> "auf dem Herd/in der Pfanne"
            CookingMethod.OVEN -> "im Backofen$modelPart, mit konkreter Temperatur (°C) und Backzeit"
            CookingMethod.STEAM_OVEN -> "im Kombi-Dampfgarer$modelPart, mit einer dieser ECHTEN Betriebsarten " +
                "(keine erfundenen Programmnamen):\n$STEAM_OVEN_MODES\nGib genauen Betriebsart-Namen, Temperatur " +
                "(°C) und Garzeit an (bei Zartgaren die Ziel-Kerntemperatur statt fixer Zeit)"
            CookingMethod.SMART -> "mit dem für JEDE Komponente einzeln am besten geeigneten Gerät " +
                "(Pfanne/Herd, Backofen oder Kombi-Dampfgarer$modelPart - falls Dampfgarer, nur diese ECHTEN " +
                "Betriebsarten: $STEAM_OVEN_MODES) - nutze wo sinnvoll mehrere Geräte " +
                "PARALLEL statt alles nacheinander in einem Gerät. Beginne jeden Schritt mit dem gewählten " +
                "Gerät in Klammern plus 3-6 Wörter Begründung, z.B. \"(Pfanne – bräunt schön knusprig) ...\""
        }
        return """
Du bist ein erfahrener Koch. Hier ist ein bestehendes Rezept:

Titel: ${recipe.title}
Zutaten:
$ingredientsList

Bisherige Zubereitung:
$stepsList

Schreibe NUR die Zubereitungsschritte so um, dass das Gericht $methodInstruction zubereitet wird.
Zutaten und Mengen bleiben unverändert. Ändere NICHTS an den Nährwerten. Titel und Beschreibung
darfst du leicht anpassen (z.B. "... aus dem Dampfgarer"), falls sinnvoll.

$LANGUAGE_RULES

$JSON_SCHEMA_HINT
""".trimIndent()
    }

    private fun Float.roundToIntSafe(): Int = this.coerceAtLeast(0f).let { Math.round(it) }

    /**
     * Ruft Gemini und Groq PARALLEL auf (statt sequenziell mit Fallback) und nimmt das
     * erste erfolgreiche Ergebnis. Vorher wartete dieser Call bis zu Gemini's vollem
     * Timeout (~28s, s. GeminiService), bevor überhaupt erst Groq versucht wurde - das war
     * dieselbe 30s-Verzögerung, die in GroqVisionService/RecipeAiParser bereits behoben
     * wurde (s. dortige Kommentare), hier aber noch nicht.
     */
    private suspend fun callLlm(prompt: String, maxTokens: Int = 3000): Result<String> = coroutineScope {
        if (!GeminiService.isUsable()) {
            return@coroutineScope callGroq(prompt, maxTokens)
        }

        val geminiJob: Deferred<Result<String>> = async {
            GeminiService.generateText(prompt = prompt, temperature = 0.7, maxTokens = maxTokens)
                .map { it.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim() }
        }
        val groqJob: Deferred<Result<String>> = async { callGroq(prompt, maxTokens) }

        val (winnerJob, winnerResult) = select<Pair<Deferred<Result<String>>, Result<String>>> {
            geminiJob.onAwait { geminiJob to it }
            groqJob.onAwait { groqJob to it }
        }
        val loserJob = if (winnerJob === geminiJob) groqJob else geminiJob

        if (winnerResult.isSuccess) {
            loserJob.cancel()
            winnerResult
        } else {
            // Zuerst antwortender Provider ist fehlgeschlagen - auf den anderen warten
            // statt sofort aufzugeben.
            loserJob.await()
        }
    }

    private fun callGroq(prompt: String, maxTokens: Int = 3000): Result<String> {
        return try {
            val apiKey = ch.nutrisnap.app.data.api.GroqApiKey.get()
            if (apiKey.isBlank()) return Result.failure(Exception(
                "Kein GROQ_API_KEY in local.properties konfiguriert"
            ))

            val requestJson = JSONObject().apply {
                put("model", "openai/gpt-oss-120b")
                put("temperature", 0.7)
                put("max_tokens", maxTokens)
                put("reasoning_effort", "low")
                put("messages", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }.toString()

            val requestBody = requestJson.toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(requestBody)
                .build()

            val response = client.newCall(request).execute()
            val bodyStr = response.body?.string() ?: return Result.failure(Exception("Leere Antwort"))
            if (!response.isSuccessful) return Result.failure(Exception("API Fehler ${response.code}: $bodyStr"))

            val root = JSONObject(bodyStr)
            val content = root
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            val cleaned = content.trim()
                .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

            Result.success(cleaned)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun tryProvider(prompt: String): Result<GeneratedRecipe> =
        callLlm(prompt, maxTokens = 3500).mapCatching {
            val parsed = json.decodeFromString<GeneratedRecipe>(it)
            reconcileNutrition(parsed)
        }

    /**
     * Wenn die Summe der strukturierten Zutaten deutlich über den Toplevel-Makros
     * liegt (Modell hat Portionen unterschätzt), Toplevel aus der Summe neu setzen.
     */
    private fun reconcileNutrition(recipe: GeneratedRecipe): GeneratedRecipe {
        val ings = recipe.effectiveIngredients()
        if (ings.isEmpty()) return recipe
        val sumKcal = ings.sumOf { it.calories.toDouble() }.toFloat()
        val sumP = ings.sumOf { it.protein.toDouble() }.toFloat()
        val sumC = ings.sumOf { it.carbs.toDouble() }.toFloat()
        val sumF = ings.sumOf { it.fat.toDouble() }.toFloat()
        val servings = recipe.servings.coerceAtLeast(1)
        if (sumKcal < 50f) return recipe
        val perKcal = sumKcal / servings
        val perP = sumP / servings
        val perC = sumC / servings
        val perF = sumF / servings
        // Nur überschreiben wenn Summe klar höher oder Toplevel unplausibel niedrig
        val topKcal = recipe.calories
        if (topKcal <= 0f || perKcal > topKcal * 1.15f) {
            return recipe.copy(
                calories = perKcal,
                protein = perP,
                carbs = perC,
                fat = perF
            )
        }
        return recipe
    }

    private suspend fun tryDayPlanProvider(prompt: String): Result<DayPlan> =
        callLlm(prompt, maxTokens = 3000).mapCatching { json.decodeFromString<DayPlan>(it) }
}
