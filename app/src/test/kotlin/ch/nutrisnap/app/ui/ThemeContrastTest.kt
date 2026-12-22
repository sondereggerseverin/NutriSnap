package ch.nutrisnap.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import ch.nutrisnap.app.ui.theme.DarkColorSet
import ch.nutrisnap.app.ui.theme.LightColorSet
import ch.nutrisnap.app.ui.theme.NeutralDark
import ch.nutrisnap.app.ui.theme.NeutralLight
import ch.nutrisnap.app.ui.theme.NeutralSet
import ch.nutrisnap.app.ui.theme.NutriColorSet
import org.junit.Assert.assertTrue
import org.junit.Test

/** Makro- und Statusfarben dienen als Textfarbe und müssen WCAG AA (4.5:1) erreichen. */
class ThemeContrastTest {

    private fun contrast(a: Color, b: Color): Float {
        val hi = maxOf(a.luminance(), b.luminance())
        val lo = minOf(a.luminance(), b.luminance())
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun NutriColorSet.named() = mapOf(
        "protein" to protein, "carbs" to carbs, "fat" to fat, "calories" to calories, "fiber" to fiber,
        "good" to good, "goodBright" to goodBright, "warning" to warning, "bad" to bad, "info" to info,
        "activity" to activity, "weight" to weight, "sleep" to sleep, "water" to water,
        "mealBreakfast" to mealBreakfast, "mealLunch" to mealLunch, "mealDinner" to mealDinner, "mealSnack" to mealSnack
    )

    private fun check(set: NutriColorSet, neutral: NeutralSet, mode: String) {
        val tooWeak = set.named().flatMap { (name, color) ->
            listOf("Karte" to neutral.card, "Hintergrund" to neutral.background)
                .map { (where, bg) -> Triple(name, where, contrast(color, bg)) }
        }.filter { it.third < 4.5f }
        assertTrue("$mode zu schwach: $tooWeak", tooWeak.isEmpty())
    }

    @Test fun `light colors are readable`() = check(LightColorSet, NeutralLight, "Hell")
    @Test fun `dark colors are readable`() = check(DarkColorSet, NeutralDark, "Dunkel")

    @Test
    fun `secondary text is readable`() {
        assertTrue(contrast(NeutralLight.textSecondary, NeutralLight.track) >= 4.5f)
        assertTrue(contrast(NeutralDark.textSecondary, NeutralDark.track) >= 4.5f)
    }
}
