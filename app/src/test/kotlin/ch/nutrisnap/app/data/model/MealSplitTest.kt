package ch.nutrisnap.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt

class MealSplitTest {

    @Test
    fun `jede Vorlage ergibt 100 Prozent und uebersteht Speichern und Laden`() {
        MealSplitPreset.entries.forEach { preset ->
            val percent = preset.splits.mapValues { (it.value * 100f).roundToInt() }
            assertEquals(preset.label, 100, percent.values.sum())
            assertEquals(preset.label, preset.splits, parseMealSplit(serializeMealSplit(percent)))
        }
    }

    @Test
    fun `fehlende oder unvollstaendige Aufteilung bedeutet automatisch`() {
        assertNull(parseMealSplit(null))
        assertNull(parseMealSplit("kaputt"))
        assertNull(parseMealSplit("BREAKFAST:50,LUNCH:50"))
        assertNull(parseMealSplit("BREAKFAST:25,LUNCH:25,DINNER:25,SNACK:20"))
    }
}
