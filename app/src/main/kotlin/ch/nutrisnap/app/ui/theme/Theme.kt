package ch.nutrisnap.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import androidx.compose.ui.platform.LocalContext

// ── Design Tokens ─────────────────────────────────────────────────────────────

object NutriSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
}

object NutriRadius {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}

/** Pillenform für Chips/Filter – ersetzt verstreute `RoundedCornerShape(50)`. */
val NutriPillShape: Shape = RoundedCornerShape(percent = 50)

/**
 * Mindest-Trefferflächen. Android/Material fordert 48dp; die App hatte vorher
 * pro Stelle eigene Werte (34/38/40/46dp), zur Laufzeit umschaltbar.
 */
object NutriTouchTarget {
    /** Pflicht-Minimum für alles Klickbare. */
    val min = 48.dp
    /** Icon innerhalb einer Trefferfläche. */
    val icon = 24.dp
    /** Runder Avatar/Icon-Kreis in Listenzeilen. */
    val avatar = 46.dp
}

/**
 * Elevation-Stufen. Flach ist der Zielzustand (Material 3 trennt über Farbe, nicht
 * über Schatten); `raised` nur für temporär überlagernde Flächen (Sheets, Dialoge).
 */
object NutriElevation {
    val flat = 0.dp
    /** MeinHealth-Look: Karten flach, Trennung nur über Farbe (weiss auf grau). */
    val card = 0.dp
    val raised = 3.dp
}

// ── Font Sizes ────────────────────────────────────────────────────────────────
// Eine Leiter statt 1sp-Schritte. Untergrenze ist 11sp (lesbar); die frühere
// Micro=9sp/Tiny=10sp-Stufe ist entfernt, Body liegt auf Androids 14sp-Minimum
// für Fließtext.

object NutriFont {
    /** Einheiten, Mikro-Labels. Absolute Untergrenze. */
    val Caption = 11.sp
    /** Sekundärtext, Chips. */
    val Small = 12.sp
    /** Standard-Fließtext. */
    val Body = 14.sp
    /** Betonter Fließtext. */
    val BodyLarge = 15.sp
    /** Alias von BodyLarge – Karten-Unterzeilen. */
    val Subtitle = 15.sp
    /** Karten-Titel. */
    val Title = 16.sp
    /** Abschnitts-Titel. */
    val TitleLarge = 18.sp
    /** Primärzahlen in Karten. */
    val Headline = 20.sp
    val HeadlineLarge = 22.sp
    /** Große Kennzahl (z. B. kcal-Ring). */
    val Display = 24.sp
    val DisplayLarge = 28.sp
    /** Einzelne Hero-Zahl pro Screen. */
    val Hero = 34.sp
}

// ── Semantische Farben (hell/dunkel getrennt) ─────────────────────────────────
// Makro- und Statusfarben waren fixe, auf Weiß getrimmte Werte und liefen im
// Dark Mode auf `surface` (#1E293B) teils unter 3:1 – als Textfarbe unlesbar.
// Jetzt zwei Sets: gesättigt-dunkel auf Weiß, aufgehellt auf dunklem Surface
// (alle Textwerte ≥ 4.5:1, alle Flächen ≥ 3:1).

@Immutable
data class NutriColorSet(
    val protein: Color,
    val carbs: Color,
    val fat: Color,
    val calories: Color,
    val fiber: Color,
    val good: Color,
    val goodBright: Color,
    val warning: Color,
    val bad: Color,
    val info: Color,
    // Kennzahlen-Akzente (Health-Screen, Wasser-Tracker)
    val activity: Color,
    val weight: Color,
    val sleep: Color,
    val water: Color,
    // Mahlzeiten-Akzente (Streifen und Icon-Flächen in der Mahlzeitenliste)
    val mealBreakfast: Color,
    val mealLunch: Color,
    val mealDinner: Color,
    val mealSnack: Color
)

internal val LightColorSet = NutriColorSet(
    protein    = Color(0xFF2563EB),
    carbs      = Color(0xFFB45309),
    fat        = Color(0xFFC81E1E),
    calories   = Color(0xFF047857),
    fiber      = Color(0xFF7C3AED),
    good       = Color(0xFF15803D),
    goodBright = Color(0xFF15803D),
    warning    = Color(0xFFB45309),
    bad        = Color(0xFFB91C1C),
    info       = Color(0xFF1D4ED8),
    activity   = Color(0xFFC2410C),
    weight     = Color(0xFF7E22CE),
    sleep      = Color(0xFF4338CA),
    water      = Color(0xFF0369A1),
    mealBreakfast = Color(0xFFC2410C),
    mealLunch     = Color(0xFF1D4ED8),
    mealDinner    = Color(0xFF6D28D9),
    mealSnack     = Color(0xFF15803D)
)

internal val DarkColorSet = NutriColorSet(
    protein    = Color(0xFF60A5FA),
    carbs      = Color(0xFFFBBF24),
    fat        = Color(0xFFF87171),
    calories   = Color(0xFF34D399),
    fiber      = Color(0xFFA78BFA),
    good       = Color(0xFF4ADE80),
    goodBright = Color(0xFF4ADE80),
    warning    = Color(0xFFFBBF24),
    bad        = Color(0xFFF87171),
    info       = Color(0xFF60A5FA),
    activity   = Color(0xFFFB923C),
    weight     = Color(0xFFD8B4FE),
    sleep      = Color(0xFFA5B4FC),
    water      = Color(0xFF7DD3FC),
    mealBreakfast = Color(0xFFFDBA74),
    mealLunch     = Color(0xFF93C5FD),
    mealDinner    = Color(0xFFC4B5FD),
    mealSnack     = Color(0xFF86EFAC)
)

val LocalNutriColors = staticCompositionLocalOf { LightColorSet }

/**
 * Zugriffspunkt für semantische Farben in Composables. Löst im Dark Mode
 * automatisch auf das aufgehellte Set auf.
 */
object NutriColors {
    val protein: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.protein
    val carbs: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.carbs
    val fat: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.fat
    val calories: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.calories
    val fiber: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.fiber
    val good: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.good
    val goodBright: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.goodBright
    val warning: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.warning
    val bad: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.bad
    val info: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.info
    val activity: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.activity
    val weight: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.weight
    val sleep: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.sleep
    val water: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.water
    val mealBreakfast: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.mealBreakfast
    val mealLunch: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.mealLunch
    val mealDinner: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.mealDinner
    val mealSnack: Color
        @Composable @ReadOnlyComposable get() = LocalNutriColors.current.mealSnack
}

/**
 * Verläufe für Rezept-Platzhalter je Quelle. Bewusst in Hell und Dunkel gleich: Es sind
 * Bildflächen, darauf liegen nur weisse Icons und Texte. Nie als Text- oder
 * Flächenfarbe in der übrigen Oberfläche verwenden – dafür gibt es [NutriColors].
 */
object RecipeSourceColors {
    val instagram = listOf(Color(0xFFFEDA77), Color(0xFFDC2743), Color(0xFF962FBF))
    val tiktok    = listOf(Color(0xFF25F4EE), Color(0xFF000000), Color(0xFFFE2C55))
    val ai        = listOf(Color(0xFFFF9B45), Color(0xFFD9633B))
    val photo     = listOf(Color(0xFF5B8DEF), Color(0xFF3A6BC7))
    val manual    = listOf(Color(0xFF457B9D), Color(0xFF1D3557))
    val default   = listOf(Color(0xFF2D6A4F), Color(0xFF40916C))
}

/**
 * Statische Variante für das Glance-Widget, das kein MaterialTheme sieht. Das Widget hat
 * immer einen dunklen Hintergrund, deshalb das helle (Dark-Mode-)Set. Innerhalb der App
 * immer `NutriColors` verwenden.
 */
object MacroColors {
    val protein = DarkColorSet.protein
    val carbs = DarkColorSet.carbs
    val fat = DarkColorSet.fat
    val calories = DarkColorSet.calories
    val fiber = DarkColorSet.fiber
}

@Composable
@ReadOnlyComposable
fun rememberMacroColors(): NutriColorSet = LocalNutriColors.current

// ── UI-Preferences: eine Subscription für den ganzen Baum ─────────────────────
// Vorher hat jede Karte, jeder Button und jede Mahlzeiten-Zeile `notifDataStore.data`
// einzeln gesammelt (eigener Collector + eigener State pro Instanz) und mit
// `initialValue = null` im ersten Frame die Default-Werte gerendert – jeder
// Preference-Write ließ den halben Baum neu komponieren, und beim Start lief ein
// sichtbarer Re-Layout. Jetzt liest `NutriSnapTheme` einmal und stellt das Ergebnis
// über ein CompositionLocal bereit; nur echte Leser rekomponieren.

val LocalUiPrefs = compositionLocalOf<Preferences?> { null }

/**
 * Erster Preference-Snapshot, synchron in `NutriSnapApplication` geladen. Verhindert,
 * dass der erste Frame mit Fallback-Theme und Fallback-Größen gerendert und direkt
 * danach neu gelayoutet wird.
 */
object UiPrefsBootstrap {
    @Volatile
    var initial: Preferences? = null
}

// ── Neutrale Flächen (aus der MeinHealth-App) ────────────────────────────────

/** Grautöne für Hintergrund, Karten, Linien und Text – unabhängig vom Akzent-Theme. */
@Immutable
data class NeutralSet(
    val background: Color,
    val card: Color,
    val text: Color,
    val textSecondary: Color,
    val grid: Color,
    val track: Color
)

val NeutralLight = NeutralSet(
    background    = Color(0xFFF4F4F7),
    card          = Color(0xFFFFFFFF),
    text          = Color(0xFF191919),
    textSecondary = Color(0xFF5E5E63),
    grid          = Color(0xFFE6E6EA),
    track         = Color(0xFFEDEDF0)
)

val NeutralDark = NeutralSet(
    background    = Color(0xFF0F0F11),
    card          = Color(0xFF1C1C1E),
    text          = Color(0xFFEFEFEF),
    textSecondary = Color(0xFF9C9C9C),
    grid          = Color(0xFF2C2C30),
    track         = Color(0xFF2A2A2E)
)

// ── Theme Definitions ─────────────────────────────────────────────────────────

enum class AppTheme(
    val label: String,
    val emoji: String,
    val primary: Color,
    val primaryDark: Color,
    val primaryLight: Color,
    val accent: Color,
    val accentLight: Color,
    val background: Color,
    /** Nur kuratierte Themes im Picker; Rest bleibt für DataStore-Kompatibilität. */
    val showInPicker: Boolean = true
) {
    // ── Standard: Look der MeinHealth-App (Teal-Akzent auf neutralem Grau) ──
    HEALTH_TEAL(
        label = "Health", emoji = "🩺",
        primary      = Color(0xFF00A884),
        primaryDark  = Color(0xFF00745C),
        primaryLight = Color(0xFFD6F3EC),
        accent       = Color(0xFF257DE0),
        accentLight  = Color(0xFFDCEBFB),
        background   = Color(0xFFF4F4F7)
    ),
    // ── Picker-Themes: bewusst stark unterschiedliche Primärfarben (Herz-Palette) ──
    CHERRY_RED(
        label = "Rot", emoji = "❤️",
        primary      = Color(0xFFDC2626),
        primaryDark  = Color(0xFF991B1B),
        primaryLight = Color(0xFFFEE2E2),
        accent       = Color(0xFFF97316),
        accentLight  = Color(0xFFFFEDD5),
        background   = Color(0xFFFEF2F2)
    ),
    SUNSET_ORANGE(
        label = "Orange", emoji = "🧡",
        primary      = Color(0xFFEA580C),
        primaryDark  = Color(0xFFC2410C),
        primaryLight = Color(0xFFFED7AA),
        accent       = Color(0xFFFBBF24),
        accentLight  = Color(0xFFFEF3C7),
        background   = Color(0xFFFFF7ED)
    ),
    SUNNY(
        label = "Gelb", emoji = "💛",
        primary      = Color(0xFFEAB308),
        primaryDark  = Color(0xFFA16207),
        primaryLight = Color(0xFFFEF9C3),
        accent       = Color(0xFFEA580C),
        accentLight  = Color(0xFFFFEDD5),
        background   = Color(0xFFFEFCE8)
    ),
    FOREST_GREEN(
        label = "Grün", emoji = "💚",
        primary      = Color(0xFF16A34A),
        primaryDark  = Color(0xFF166534),
        primaryLight = Color(0xFFDCFCE7),
        accent       = Color(0xFF0EA5E9),
        accentLight  = Color(0xFFE0F2FE),
        background   = Color(0xFFF0FDF4)
    ),
    LAGOON_TEAL(
        label = "Türkis", emoji = "🩵",
        primary      = Color(0xFF0891B2),
        primaryDark  = Color(0xFF155E75),
        primaryLight = Color(0xFFCFFAFE),
        accent       = Color(0xFF8B5CF6),
        accentLight  = Color(0xFFEDE9FE),
        background   = Color(0xFFECFEFF)
    ),
    OCEAN_BLUE(
        label = "Blau", emoji = "💙",
        primary      = Color(0xFF2563EB),
        primaryDark  = Color(0xFF1E40AF),
        primaryLight = Color(0xFFDBEAFE),
        accent       = Color(0xFF06B6D4),
        accentLight  = Color(0xFFCFFAFE),
        background   = Color(0xFFEFF6FF)
    ),
    LAVENDER_DUSK(
        label = "Lila", emoji = "💜",
        primary      = Color(0xFF7C3AED),
        primaryDark  = Color(0xFF5B21B6),
        primaryLight = Color(0xFFEDE9FE),
        accent       = Color(0xFFEC4899),
        accentLight  = Color(0xFFFCE7F3),
        background   = Color(0xFFF5F3FF)
    ),
    ROSE_GOLD(
        label = "Rosa", emoji = "🩷",
        primary      = Color(0xFFDB2777),
        primaryDark  = Color(0xFF9D174D),
        primaryLight = Color(0xFFFCE7F3),
        accent       = Color(0xFFF59E0B),
        accentLight  = Color(0xFFFEF3C7),
        background   = Color(0xFFFDF2F8)
    ),
    SLATE_CHARCOAL(
        label = "Grau", emoji = "🩶",
        primary      = Color(0xFF64748B),
        primaryDark  = Color(0xFF334155),
        primaryLight = Color(0xFFE2E8F0),
        accent       = Color(0xFFF59E0B),
        accentLight  = Color(0xFFFEF3C7),
        background   = Color(0xFFF8FAFC)
    ),
    MIDNIGHT_INDIGO(
        label = "Schwarz", emoji = "🖤",
        primary      = Color(0xFF1E293B),
        primaryDark  = Color(0xFF0F172A),
        primaryLight = Color(0xFFCBD5E1),
        accent       = Color(0xFF38BDF8),
        accentLight  = Color(0xFFE0F2FE),
        background   = Color(0xFFF1F5F9)
    ),
    // Legacy – bleiben gültig, erscheinen nicht im Picker
    MINT_FRESH(
        label = "Mint", emoji = "🍃",
        primary = Color(0xFF2DD4BF), primaryDark = Color(0xFF0F9B8E), primaryLight = Color(0xFFD9FBF0),
        accent = Color(0xFF0EA5E9), accentLight = Color(0xFFE0F2FE), background = Color(0xFFECFDF5),
        showInPicker = false
    ),
    GOLDEN_AMBER(
        label = "Golden", emoji = "🍯",
        primary = Color(0xFFD97706), primaryDark = Color(0xFF92400E), primaryLight = Color(0xFFFEF3C7),
        accent = Color(0xFF0891B2), accentLight = Color(0xFFCFFAFE), background = Color(0xFFFEFCE8),
        showInPicker = false
    ),
    CITRUS_ZEST(
        label = "Citrus", emoji = "🍋",
        primary = Color(0xFF65A30D), primaryDark = Color(0xFF3F6212), primaryLight = Color(0xFFECFCCB),
        accent = Color(0xFFDB2777), accentLight = Color(0xFFFCE7F3), background = Color(0xFFFAFDF0),
        showInPicker = false
    );

    companion object {
        val pickerThemes: List<AppTheme> get() = entries.filter { it.showInPicker }
    }

    fun toColorScheme() = lightColorScheme(
        // Als Textfarbe auf Weiss lesbar: helle Akzente (Gelb 1,9:1) werden abgedunkelt.
        primary            = readableOnWhite(primary),
        onPrimary          = contrastSafeOnColor(readableOnWhite(primary)),
        primaryContainer   = primaryLight,
        onPrimaryContainer = primaryDark,
        secondary          = accent,
        onSecondary        = contrastSafeOnColor(accent),
        secondaryContainer = accentLight,
        onSecondaryContainer = primaryDark,
        // MeinHealth-Design: neutrales Grau als Fläche, weisse Karten darauf.
        // Die Themes färben nur noch Akzente, nicht mehr den Hintergrund.
        background         = NeutralLight.background,
        onBackground       = NeutralLight.text,
        surface            = NeutralLight.card,
        onSurface          = NeutralLight.text,
        surfaceVariant     = NeutralLight.track,
        // #5E5E63 = 6.2:1 auf Weiss (WCAG AA für Sekundärtext).
        onSurfaceVariant   = NeutralLight.textSecondary,
        outline            = Color(0xFFD1D1D6),
        outlineVariant     = NeutralLight.grid,
        surfaceContainerLowest  = NeutralLight.card,
        surfaceContainerLow     = NeutralLight.card,
        surfaceContainer        = NeutralLight.card,
        surfaceContainerHigh    = NeutralLight.card,
        surfaceContainerHighest = NeutralLight.track,
        error              = Color(0xFFDC2626),
        onError            = Color.White,
        errorContainer     = Color(0xFFFEE2E2),
        onErrorContainer   = Color(0xFF991B1B),
        inverseSurface     = Color(0xFF1C1C1E),
        inverseOnSurface   = Color(0xFFEFEFEF),
        surfaceTint        = primary
    )

    fun toDarkColorScheme() = darkColorScheme(
        // Primär: gesättigte Markenfarbe, kontrastsichere Schrift darauf
        primary            = primary,
        onPrimary          = contrastSafeOnColor(primary),
        primaryContainer   = primaryDark,
        onPrimaryContainer = primaryLight,
        // Secondary: ebenfalls gesättigt – verhindert „zu helle“ FABs/Icons
        secondary          = accent,
        onSecondary        = contrastSafeOnColor(accent),
        secondaryContainer = primaryDark,
        onSecondaryContainer = primaryLight,
        tertiary           = accent,
        onTertiary         = contrastSafeOnColor(accent),
        tertiaryContainer  = primaryDark,
        onTertiaryContainer = primaryLight,
        background         = NeutralDark.background,
        onBackground       = NeutralDark.text,
        surface            = NeutralDark.card,
        onSurface          = NeutralDark.text,
        surfaceVariant     = NeutralDark.track,
        onSurfaceVariant   = NeutralDark.textSecondary,
        outline            = Color(0xFF48484A),
        outlineVariant     = NeutralDark.grid,
        surfaceContainerLowest  = NeutralDark.background,
        surfaceContainerLow     = NeutralDark.card,
        surfaceContainer        = NeutralDark.card,
        surfaceContainerHigh    = Color(0xFF242427),
        surfaceContainerHighest = NeutralDark.track,
        error              = Color(0xFFFCA5A5),
        onError            = Color(0xFF7F1D1D),
        errorContainer     = Color(0xFF991B1B),
        onErrorContainer   = Color(0xFFFEE2E2),
        inverseSurface     = Color(0xFFEFEFEF),
        inverseOnSurface   = Color(0xFF1C1C1E),
        surfaceTint        = primary
    )
}

val LocalAppTheme = staticCompositionLocalOf { AppTheme.HEALTH_TEAL }

val KEY_APP_THEME = stringPreferencesKey("app_theme")
/** Hell/Dunkel: [ThemeMode.name], Standard folgt dem System. */
val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
/** Reihenfolge und Sichtbarkeit der Karten auf der Startseite, siehe [parseHomeCards]. */
val KEY_HOME_CARDS = stringPreferencesKey("home_cards")

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Hell"), DARK("Dunkel") }

/** Verschiebbare Karten der Startseite. Tagesring und Mahlzeiten stehen immer oben. */
enum class HomeCard(val label: String) {
    DETAILS("Score & Nährstoffe"),
    CALORIES("So rechnet sich dein Ziel"),
    ACTIVITY("Aktivität & Gewicht"),
    WATER("Wasser"),
    SCAN("Scannen"),
    COOK("Was koche ich?"),
    ANALYSIS("Auswertung")
}

/** "WATER,-SCAN" → Wasser sichtbar, Scan ausgeblendet; Fehlendes hängt sichtbar hinten an. */
fun parseHomeCards(stored: String?): List<Pair<HomeCard, Boolean>> {
    val parsed = stored.orEmpty().split(',').mapNotNull { raw ->
        val name = raw.trim()
        HomeCard.entries.firstOrNull { it.name == name.removePrefix("-") }?.let { it to !name.startsWith("-") }
    }.distinctBy { it.first }
    return parsed + HomeCard.entries.filter { c -> parsed.none { it.first == c } }.map { it to true }
}

fun serializeHomeCards(cards: List<Pair<HomeCard, Boolean>>): String =
    cards.joinToString(",") { (card, visible) -> if (visible) card.name else "-${card.name}" }
val KEY_MEAL_ORDER = stringPreferencesKey("meal_order")
/** Selbst gewählter Kalorienanteil je Mahlzeit; fehlt = automatisch aus dem Essverhalten. */
val KEY_MEAL_SPLIT = stringPreferencesKey("meal_split_percent")
val KEY_AUTO_GERMAN_METRIC = androidx.datastore.preferences.core.booleanPreferencesKey("auto_german_metric")
val KEY_MANUAL_ACTIVITY_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("manual_activity_enabled")
const val DEFAULT_WATER_GOAL_ML = 2500
/** Tagesziel Wasser in ml (Standard [DEFAULT_WATER_GOAL_ML]). */
val KEY_WATER_GOAL_ML = intPreferencesKey("water_goal_ml")
/** Wasser-Tracker auf Home/Tagebuch anzeigen (default an). */
val KEY_DAILY_WEIGHT_PROMPT = androidx.datastore.preferences.core.booleanPreferencesKey("daily_weight_prompt")
/** Datum (YYYY-MM-DD), an dem der tägliche Gewichtsdialog übersprungen wurde. */
val KEY_WEIGHT_PROMPT_SKIPPED_DATE = stringPreferencesKey("weight_prompt_skipped_date")
val KEY_WATER_TRACKER_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("water_tracker_enabled")
/** Inventar-Tab im Rezepte-Hub anzeigen (default an). */
val KEY_INVENTORY_TAB_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("inventory_tab_enabled")
/** Tagesziel: "ADAPTIVE" (Standard) oder "FIXED" (Wert aus dem Profil gilt unverändert). */
val KEY_GOAL_MODE = stringPreferencesKey("goal_mode")
/** Untergrenze für das adaptive Tagesziel in kcal (Standard 2000). */
val KEY_MIN_TARGET_KCAL = intPreferencesKey("min_target_kcal")
val KEY_AGGRESSIVE_SPORT_DAY = androidx.datastore.preferences.core.booleanPreferencesKey("aggressive_sport_day")
/**
 * Ziel-Zeilen sichtbarer Rezept-Kacheln auf einem Phone-Bildschirm (Grid).
 * Erlaubt: 6 (Standard, 3 Zeilen) oder 4 (größere Kacheln wie früher, 2 Zeilen).
 */
val KEY_RECIPE_GRID_DENSITY = intPreferencesKey("recipe_grid_density")
/**
 * Spaltenanzahl im Rezept-Grid (Phone). 2 (Standard) oder 3.
 * Tablets nutzen weiter WindowInfo-Breakpoints als Untergrenze.
 */
val KEY_RECIPE_GRID_COLUMNS = intPreferencesKey("recipe_grid_columns")

/** Bei schwacher Caption Video via Groq-Whisper transkribieren (default aus). */
val KEY_RECIPE_VIDEO_TRANSCRIPT = androidx.datastore.preferences.core.booleanPreferencesKey("recipe_video_transcript")

// ── KI-Funktionen ───────────────────────────
/** Foto → Gesamtschätzung Gericht (Name + Makros), Yazio-ähnlich (default an). */
val KEY_MEAL_PHOTO_SUMMARY = androidx.datastore.preferences.core.booleanPreferencesKey("meal_photo_summary")
/** Bei Gerichtsnamen in „KI schätzen“ Meal-Summary statt Einzelzutaten-Fail (default an). */
val KEY_DISH_NAME_AI_ESTIMATE = androidx.datastore.preferences.core.booleanPreferencesKey("dish_name_ai_estimate")
/** Mikronährstoffe (Fiber/Vitamine) bei Label-Scan und Referenz stärker befüllen (default an). */
val KEY_MICRO_NUTRIENT_FILL = androidx.datastore.preferences.core.booleanPreferencesKey("micro_nutrient_fill")
/**
 * Priority-Mikronährstoffe auf dem Home-Screen (kommagetrennte Keys, max. 6).
 * Leer / fehlend → [ch.nutrisnap.app.domain.DEFAULT_PRIORITY_NUTRIENT_KEYS].
 */
val KEY_PRIORITY_NUTRIENTS = androidx.datastore.preferences.core.stringPreferencesKey("priority_nutrients")

// ── Typography ─────────────────────────────────────────────────────────────────

val NutriSnapTypography = Typography(
    displayLarge   = TextStyle(fontWeight = FontWeight.Bold,      fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-0.5).sp),
    displayMedium  = TextStyle(fontWeight = FontWeight.Bold,      fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.25).sp),
    displaySmall   = TextStyle(fontWeight = FontWeight.Bold,      fontSize = 26.sp, lineHeight = 34.sp),
    headlineLarge  = TextStyle(fontWeight = FontWeight.Bold,      fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.25).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold,  fontSize = 24.sp, lineHeight = 30.sp),
    headlineSmall  = TextStyle(fontWeight = FontWeight.SemiBold,  fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge     = TextStyle(fontWeight = FontWeight.SemiBold,  fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium    = TextStyle(fontWeight = FontWeight.Medium,    fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    titleSmall     = TextStyle(fontWeight = FontWeight.Medium,    fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge      = TextStyle(fontWeight = FontWeight.Normal,    fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp),
    bodyMedium     = TextStyle(fontWeight = FontWeight.Normal,    fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp),
    bodySmall      = TextStyle(fontWeight = FontWeight.Normal,    fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelLarge     = TextStyle(fontWeight = FontWeight.Medium,    fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium    = TextStyle(fontWeight = FontWeight.Medium,    fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
    labelSmall     = TextStyle(fontWeight = FontWeight.Medium,    fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp)
)

/**
 * Schriftfarbe auf einer Füllfarbe: Weiß nur, wenn es WCAG AA (4.5:1) erreicht,
 * sonst Schwarz. `onPrimary = Color.White` war bei 4 von 10 Themes (u. a. Gelb
 * und Grün) darunter.
 */
private fun contrastSafeOnColor(background: Color): Color {
    val bgLuminance = background.luminance()
    val contrastWithWhite = (1.05f) / (bgLuminance + 0.05f)
    return if (contrastWithWhite >= 4.5f) Color.White else Color.Black
}

/** Dunkelt [color] schrittweise ab, bis 4,5:1 auf Weiss erreicht ist (WCAG AA). */
internal fun readableOnWhite(color: Color): Color {
    var c = color
    repeat(40) {
        if (1.05f / (c.luminance() + 0.05f) >= 4.5f) return c
        c = Color(c.red * 0.96f, c.green * 0.96f, c.blue * 0.96f)
    }
    return c
}

@Composable
fun NutriSnapTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs by context.notifDataStore.data
        .collectAsStateWithLifecycle(initialValue = UiPrefsBootstrap.initial)
    val themeName = prefs?.get(KEY_APP_THEME) ?: AppTheme.HEALTH_TEAL.name
    val theme = runCatching { AppTheme.valueOf(themeName) }.getOrDefault(AppTheme.HEALTH_TEAL)
    val systemDark = isSystemInDarkTheme()
    val useDarkColors = when (prefs?.get(KEY_THEME_MODE)) {
        ThemeMode.LIGHT.name -> false
        ThemeMode.DARK.name -> true
        else -> systemDark
    }
    // Statusleisten-Symbole folgen der App, nicht dem System.
    val window = (context as? android.app.Activity)?.window
    if (window != null) androidx.compose.runtime.SideEffect {
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !useDarkColors
            isAppearanceLightNavigationBars = !useDarkColors
        }
    }

    CompositionLocalProvider(
        LocalAppTheme provides theme,
        LocalUiPrefs provides prefs,
        LocalNutriColors provides if (useDarkColors) DarkColorSet else LightColorSet
    ) {
        MaterialTheme(
            colorScheme = if (useDarkColors) theme.toDarkColorScheme() else theme.toColorScheme(),
            typography  = NutriSnapTypography
        ) {
            // Malt den App-Hintergrund über die gesamte Fensterfläche (inkl. Statusleisten-
            // Bereich). Ohne das schimmert das helle Basis-Android-Theme überall dort durch,
            // wo kein Composable selbst einen Hintergrund setzt.
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                content()
            }
        }
    }
}
