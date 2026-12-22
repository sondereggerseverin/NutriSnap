package ch.nutrisnap.app.ui.screens.settings

import ch.nutrisnap.app.data.repository.FitnessGoal
import ch.nutrisnap.app.data.repository.Sex
import ch.nutrisnap.app.data.repository.UserProfile
import ch.nutrisnap.app.domain.FudCalorieCalculator
import ch.nutrisnap.app.domain.InputLimits
import ch.nutrisnap.app.utils.toDecimalOrNull
import ch.nutrisnap.app.utils.toInputText

/**
 * Bearbeitungsstand von «Profil & Ziele»: die Eingabefelder als Text plus Auswahl.
 *
 * Ein Objekt statt einzelner Zustände, damit der Bildschirm erkennt, ob etwas ungespeichert
 * ist, und beim Verlassen nichts verloren geht. Das Gewicht fehlt absichtlich – es kommt
 * ausschliesslich aus den Wägungen.
 */
internal data class ProfileDraft(
    val heightText: String,
    val ageText: String,
    val birthDateText: String,
    val bodyFatText: String,
    val calorieText: String,
    val proteinText: String,
    val carbsText: String,
    val fatText: String,
    val fiberText: String,
    val targetWeightText: String,
    val weeklyChangeText: String,
    val activityFactor: Float,
    val sex: Sex,
    val fitnessGoal: FitnessGoal,
    val calorieFixed: Boolean,
    val proteinFixed: Boolean,
    val fatFixed: Boolean
) {
    val calorieValid get() = calorieText.trim().toIntOrNull()?.let { it in InputLimits.DAILY_KCAL } == true
    val fiberValid get() = parseFiber() != null
    val bodyFatValid get() = bodyFatText.isBlank() || parseBodyFat() != null

    private fun parseHeight() = heightText.trim().toIntOrNull()?.takeIf { it in InputLimits.HEIGHT_CM }
    private fun parseAge() = ageText.trim().toIntOrNull()?.takeIf { it in InputLimits.AGE_YEARS }
    private fun parseFiber() = fiberText.toDecimalOrNull()?.takeIf { it in FIBER_RANGE_G }
    private fun parseBodyFat() = bodyFatText.toDecimalOrNull()?.takeIf { it in BODY_FAT_RANGE }
    private fun parseWeeklyChange() = weeklyChangeText.toDecimalOrNull()?.takeIf { it in WEEKLY_CHANGE_KG }
    private fun parseGrams(text: String) = text.toDecimalOrNull()?.takeIf { it in InputLimits.MACRO_G }

    /** Felder mit ungültiger Eingabe samt erlaubtem Bereich, für den Hinweis in der Speichern-Leiste. */
    fun problems(): List<String> = InputLimits.profileProblems(
        weight = "", height = heightText, age = ageText, kcal = calorieText,
        protein = proteinText, carbs = carbsText, fat = fatText
    ) + buildList<String> {
        if (birthDateText.isNotBlank() && parseBirthDateInput(birthDateText) == null) add("Geburtsdatum (TT.MM.JJJJ)")
        if (!bodyFatValid) add("Körperfett (3–60 %)")
        if (!fiberValid) add("Ballaststoffe (15–60 g)")
        if (targetWeightText.isNotBlank() && InputLimits.parseWeightKg(targetWeightText) == null) add("Zielgewicht (25–400 kg)")
        if (weeklyChangeText.isNotBlank() && parseWeeklyChange() == null) add("Wochenziel (0,1–1,5 kg)")
    }

    /** Übernimmt das Geburtsdatum und zieht das Alter nach, sobald das Datum vollständig ist. */
    fun withBirthDate(text: String): ProfileDraft {
        val iso = parseBirthDateInput(text) ?: return copy(birthDateText = text)
        val years = java.time.Period.between(java.time.LocalDate.parse(iso), java.time.LocalDate.now()).years
        return copy(birthDateText = text, ageText = years.toString())
    }

    /**
     * Rechnet Kalorien und Makros neu. Festgelegte Werte bleiben stehen. Fehlen Gewicht,
     * Grösse oder Alter, bleibt alles unverändert.
     */
    fun recalculated(weightKg: Float): ProfileDraft {
        val height = parseHeight() ?: return this
        val age = parseAge() ?: return this
        if (weightKg <= 0f) return this
        val perWeek = parseWeeklyChange()
        val g = FudCalorieCalculator.compute(
            weightKg = weightKg,
            heightCm = height,
            ageYears = age,
            sex = sex,
            activityFactor = activityFactor,
            weeklyChangeKg = when (fitnessGoal) {
                FitnessGoal.LOSE_WEIGHT -> -(perWeek ?: 0.5f)
                FitnessGoal.GAIN_WEIGHT -> perWeek ?: 0.5f
                FitnessGoal.BUILD_MUSCLE -> perWeek ?: 0.25f
                FitnessGoal.MAINTAIN, FitnessGoal.SPORT -> 0f
            },
            bodyFatPercent = parseBodyFat(),
            fixedCalories = if (calorieFixed && calorieValid) calorieText.trim().toInt() else null,
            fixedProteinG = if (proteinFixed) parseGrams(proteinText) else null,
            fixedFatG = if (fatFixed) parseGrams(fatText) else null
        )
        return copy(
            calorieText = if (calorieFixed) calorieText else g.calories.toString(),
            proteinText = if (proteinFixed) proteinText else g.proteinG.toInt().toString(),
            fatText = if (fatFixed) fatText else g.fatG.toInt().toString(),
            carbsText = g.carbsG.toInt().toString()
        )
    }

    /**
     * Legt die Eingaben über [base]. Unveränderte Felder behalten den gespeicherten Wert
     * (die Anzeige rundet), ungültige ebenso, statt ihn mit 0 zu überschreiben.
     */
    fun applyTo(base: UserProfile): UserProfile {
        val shown = from(base)
        fun <T> required(text: String, shownText: String, current: T, parsed: T?): T =
            if (text == shownText) current else parsed ?: current
        fun <T> optional(text: String, shownText: String, current: T?, parsed: T?): T? = when {
            text == shownText -> current
            text.isBlank() -> null
            else -> parsed ?: current
        }
        return base.copy(
            heightCm = required(heightText, shown.heightText, base.heightCm, parseHeight()),
            ageYears = required(ageText, shown.ageText, base.ageYears, parseAge()),
            birthDateStr = optional(birthDateText, shown.birthDateText, base.birthDateStr, parseBirthDateInput(birthDateText)),
            bodyFatPercent = optional(bodyFatText, shown.bodyFatText, base.bodyFatPercent, parseBodyFat()),
            dailyCalorieGoal = required(
                calorieText, shown.calorieText, base.dailyCalorieGoal,
                if (calorieValid) calorieText.trim().toInt() else null
            ),
            proteinGoalG = required(proteinText, shown.proteinText, base.proteinGoalG, parseGrams(proteinText)),
            carbsGoalG = required(carbsText, shown.carbsText, base.carbsGoalG, parseGrams(carbsText)),
            fatGoalG = required(fatText, shown.fatText, base.fatGoalG, parseGrams(fatText)),
            fiberGoalG = required(fiberText, shown.fiberText, base.fiberGoalG, parseFiber()),
            targetWeightKg = optional(
                targetWeightText, shown.targetWeightText, base.targetWeightKg,
                InputLimits.parseWeightKg(targetWeightText)
            ),
            weeklyTargetLossKg = optional(
                weeklyChangeText, shown.weeklyChangeText, base.weeklyTargetLossKg,
                parseWeeklyChange()
            ),
            activityFactor = activityFactor,
            sex = sex,
            fitnessGoal = fitnessGoal,
            calorieGoalFixed = calorieFixed,
            proteinGoalFixed = proteinFixed,
            fatGoalFixed = fatFixed
        )
    }

    companion object {
        val FIBER_RANGE_G = 15f..60f
        val BODY_FAT_RANGE = 3f..60f

        /** Ein Vertipper wie 5 statt 0,5 ergäbe sonst ein Tagesziel am untersten Rand. */
        val WEEKLY_CHANGE_KG = 0.1f..1.5f

        fun from(p: UserProfile) = ProfileDraft(
            heightText = if (p.heightCm > 0) p.heightCm.toString() else "",
            ageText = if (p.effectiveAgeYears > 0) p.effectiveAgeYears.toString() else "",
            birthDateText = p.birthDateStr?.let { formatBirthDateForInput(it) } ?: "",
            bodyFatText = p.bodyFatPercent?.toInputText() ?: "",
            calorieText = p.dailyCalorieGoal.toString(),
            proteinText = p.proteinGoalG.toInt().toString(),
            carbsText = p.carbsGoalG.toInt().toString(),
            fatText = p.fatGoalG.toInt().toString(),
            fiberText = p.fiberGoalG.toInputText(),
            targetWeightText = p.targetWeightKg?.toInputText() ?: "",
            weeklyChangeText = p.weeklyTargetLossKg?.toInputText() ?: "",
            activityFactor = p.activityFactor,
            sex = p.sex,
            fitnessGoal = p.fitnessGoal,
            calorieFixed = p.calorieGoalFixed,
            proteinFixed = p.proteinGoalFixed,
            fatFixed = p.fatGoalFixed
        )
    }
}
