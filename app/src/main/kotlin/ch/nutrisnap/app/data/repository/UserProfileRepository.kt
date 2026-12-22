package ch.nutrisnap.app.data.repository

import ch.nutrisnap.app.domain.FIBER_GOAL_G_DOMAIN
import ch.nutrisnap.app.domain.FudCalorieCalculator

import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.toDomain
import ch.nutrisnap.app.data.db.toEntity
import ch.nutrisnap.app.data.supabase.SupabaseSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Biologisches Geschlecht für die BMR-Berechnung (Mifflin-St-Jeor braucht den Unterschied). */
enum class Sex { MALE, FEMALE, UNSPECIFIED }

/**
 * Was der Nutzer erreichen will. Bisher lebte diese Auswahl nur im Einstellungs-Bildschirm
 * und war nach dem Verlassen vergessen – das Tagesziel hat deshalb immer ein Defizit
 * abgezogen, auch beim Halten. Jetzt Teil des Profils.
 */
enum class FitnessGoal(val label: String, val emoji: String, val desc: String) {
    LOSE_WEIGHT("Abnehmen",         "\uD83D\uDD25", "–0,5 kg/Woche · Fud-Formel"),
    MAINTAIN(   "Halten",           "\u2696\uFE0F", "Verbrauch halten · Rest KH"),
    BUILD_MUSCLE("Muskeln",         "\uD83D\uDCAA", "+0,25 kg/Woche · hohes Protein"),
    GAIN_WEIGHT( "Zunehmen",        "\uD83D\uDCC8", "+0,5 kg/Woche"),
    SPORT(       "Sport & Leistung","\uD83C\uDFC3", "TDEE halten · Aktivität entscheidet");

    /** Positiv = Abzug vom Verbrauch, negativ = Aufschlag, 0 = Verbrauch halten. */
    fun dailyDeficitKcal(weeklyKg: Float?, defaultDeficit: Double): Double {
        val perDay = weeklyKg?.takeIf { it > 0f }
            ?.let { it * 7700.0 / 7.0 }
        return when (this) {
            LOSE_WEIGHT  -> perDay ?: defaultDeficit
            GAIN_WEIGHT  -> -(perDay ?: defaultDeficit)
            BUILD_MUSCLE -> -(perDay ?: (defaultDeficit / 2))
            MAINTAIN, SPORT -> 0.0
        }
    }
}

data class UserProfile(
    val dailyCalorieGoal: Int   = 2000,
    val proteinGoalG:     Float = 120f,
    val carbsGoalG:       Float = 220f,
    val fatGoalG:         Float = 65f,
    val weightKg:         Float = 0f,
    val heightCm:         Int   = 0,
    val ageYears:         Int   = 0,
    /** ISO-Datum (yyyy-MM-dd). Gesetzt, zählt es vor [ageYears] – das Alter altert dann mit. */
    val birthDateStr:     String? = null,
    val activityFactor:   Float = 1.55f,
    val fitnessGoal:      FitnessGoal = FitnessGoal.MAINTAIN,
    val sex:              Sex   = Sex.UNSPECIFIED,
    /** Modell des Backofens/Kombi-Dampfgarers (z.B. "V-ZUG Combi-Steam SL CSTSLc"), leer = keins hinterlegt. */
    val applianceModel:   String = "",
    /** Feature 3 (Ziel-Prognose): null = kein Zielgewicht gesetzt, Prognose bleibt aus. */
    val targetWeightKg:      Float?  = null,
    /** null = kein eigenes Wochenziel gesetzt, Standard 0.5 kg/Woche wird verwendet. */
    val weeklyTargetLossKg:  Float?  = null,
    /** ISO-Datum (yyyy-MM-dd) der zuletzt berechneten Prognose, für "X Tage früher/später". */
    val lastPrognosisDateStr: String? = null,
    /** Körperfett in %; gesetzt, rechnet der Grundumsatz nach Katch-McArdle. Nur lokal. */
    val bodyFatPercent: Float? = null,
    /** Tagesziel Ballaststoffe in g. Nur lokal. */
    val fiberGoalG: Float = FIBER_GOAL_G_DOMAIN,
    /** Von Hand festgelegte Ziele, die die Neuberechnung nicht überschreibt. Nur lokal. */
    val calorieGoalFixed: Boolean = false,
    val proteinGoalFixed: Boolean = false,
    val fatGoalFixed: Boolean = false
) {
    /**
     * Mifflin-St-Jeor. Der Geschlechts-Term macht bis zu ~166 kcal Unterschied
     * (+5 Männer, -161 Frauen) - ohne Angabe nehmen wir den Mittelwert (-78) als
     * beste neutrale Schätzung, statt ihn ganz wegzulassen.
     */
    /** Alter aus dem Geburtsdatum, sonst der eingetippte Wert. */
    val effectiveAgeYears: Int
        get() = birthDateStr
            ?.let { iso ->
                runCatching {
                    java.time.Period.between(java.time.LocalDate.parse(iso), java.time.LocalDate.now()).years
                }.getOrNull()
            }
            ?.takeIf { it in 1..120 }
            ?: ageYears

    fun computedBmr(): Double? {
        val age = effectiveAgeYears
        // Gleiche Wahl der Formel wie FudCalorieCalculator.compute
        val bodyFat = bodyFatPercent?.takeIf { it > 0f }
        if (weightKg <= 0f || heightCm <= 0 || age <= 0) return null
        if (bodyFat != null) return FudCalorieCalculator.bmrKatch(weightKg, bodyFat)
        return FudCalorieCalculator.bmrMifflin(weightKg, heightCm, age, sex)
    }

    fun computedTdee(): Double? = computedBmr()?.let { it * activityFactor }
}

class UserProfileRepository(private val db: NutriDatabase) {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun pushSafely(block: suspend () -> Unit) {
        syncScope.launch { runCatching { block() } }
    }

    /**
     * Live-reactive: emits again whenever the profile row changes (e.g. after Settings
     * saves a new calorie/macro goal), so every screen combining this Flow (Home, Diary,
     * Analysis, Stats, ...) updates without needing to be recreated. Previously this
     * read once via a suspend query wrapped in `flow {}`, so edits never propagated to
     * already-open screens until the app/ViewModel was restarted.
     */
    fun get(): Flow<UserProfile> =
        db.userProfileDao().observe().map { it?.toDomain() ?: UserProfile() }.flowOn(Dispatchers.IO)

    suspend fun update(profile: UserProfile) = withContext(Dispatchers.IO) {
        db.userProfileDao().upsert(profile.toEntity())
        // Ganze Zeile senden: vorher fehlten Geburtsdatum, Ziel-Art, Zielgewicht und Wochenziel,
        // und der nächste Pull setzte sie lokal zurück (z. B. «Abnehmen» → «Halten»).
        pushSafely { SupabaseSync.upsertUserProfile(profile.toEntity()) }
    }
}
