package ch.nutrisnap.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import ch.nutrisnap.app.ui.theme.MacroColors
import kotlin.math.roundToInt
import ch.nutrisnap.app.ui.theme.NutriFont

private val SMALL = DpSize(110.dp, 110.dp)
private val MEDIUM = DpSize(250.dp, 110.dp)

// Neutraler, theme-unabhängiger Grauton für die Ringspur (Track). GlanceTheme.colors
// liefert ColorProvider-Objekte ohne synchronen Zugriff auf den Rohwert außerhalb von
// Compose – fürs Bitmap-Rendering des Rings reicht ein fixer, dezenter Grauton.
private const val RING_TRACK_COLOR = 0x33808080 // ARGB: 20% grau

// Feste Widget-Farben (kein GlanceTheme/Material3-Dependency nötig – vermeidet
// Kotlin/Compose-Compiler-Metadata-Mismatch mit glance-material3:1.1.1).
private val WidgetBackground = ColorProvider(androidx.compose.ui.graphics.Color(0xFF1A1A1A))
private val WidgetOnBackground = ColorProvider(androidx.compose.ui.graphics.Color.White)

class NutriSnapWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = runCatching { WidgetDataProvider.load(context) }.getOrNull()
        provideContent {
            WidgetContent(snapshot)
        }
    }
}

@Composable
private fun WidgetContent(snapshot: WidgetSnapshot?) {
    val size = LocalSize.current
    val isCompact = size.width < 180.dp

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(WidgetBackground)
            .clickable(actionRunCallback<QuickAddAction>())
            .padding(12.dp)
    ) {
        if (snapshot == null) {
            Text("…", style = TextStyle(color = WidgetOnBackground))
        } else if (isCompact) {
            CompactLayout(snapshot)
        } else {
            WideLayout(snapshot)
        }
    }
}

@Composable
private fun CompactLayout(s: WidgetSnapshot) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        CalorieRing(s, ringSizeDp = 64)
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            "${s.remaining.roundToInt()}",
            style = TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.Body,
                color = WidgetOnBackground,
                textAlign = TextAlign.Center
            )
        )
        Text(
            "kcal übrig",
            style = TextStyle(fontSize = 10.sp, color = WidgetOnBackground, textAlign = TextAlign.Center)
        )
    }
}

@Composable
private fun WideLayout(s: WidgetSnapshot) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        CalorieRing(s, ringSizeDp = 76)
        Spacer(modifier = GlanceModifier.width(14.dp))
        Column(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                "${s.remaining.roundToInt()} kcal übrig",
                style = TextStyle(
                    fontWeight = FontWeight.Bold,
                    fontSize = NutriFont.BodyLarge,
                    color = WidgetOnBackground
                )
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                "P ${s.proteinRemaining.roundToInt()}g übrig",
                style = TextStyle(
                    fontSize = NutriFont.Small,
                    color = ColorProvider(androidx.compose.ui.graphics.Color(MacroColors.protein.toArgb()))
                )
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                "Wasser ${s.waterMl}/${s.waterGoalMl} ml",
                style = TextStyle(
                    fontSize = NutriFont.Caption,
                    color = ColorProvider(androidx.compose.ui.graphics.Color(0xFF4FC3F7))
                )
            )
            Spacer(modifier = GlanceModifier.height(6.dp))
            MacroDots(s)
            Spacer(modifier = GlanceModifier.height(6.dp))
            StreakLine(s.streak)
        }
    }
}

@Composable
private fun CalorieRing(s: WidgetSnapshot, ringSizeDp: Int) {
    // Grobe dpi-Skalierung (x3) reicht für ein RemoteViews-Bitmap; keine exakte
    // Density-Konvertierung nötig, da der Ring nur als Vektor-Grafik dient.
    val bitmap = RingRenderer.draw(
        progress = s.progress,
        sizePx = ringSizeDp * 3,
        trackColor = RING_TRACK_COLOR,
        progressColor = MacroColors.calories.toArgb()
    )
    Box(
        modifier = GlanceModifier.size(ringSizeDp.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = "Kalorien-Fortschritt",
            modifier = GlanceModifier.fillMaxSize()
        )
        Text(
            "${(s.progress * 100).roundToInt()}%",
            style = TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = NutriFont.Body,
                color = WidgetOnBackground,
                textAlign = TextAlign.Center
            )
        )
    }
}

@Composable
private fun MacroDots(s: WidgetSnapshot) {
    Row {
        MacroDot(MacroColors.protein.toArgb(), s.protein)
        Spacer(modifier = GlanceModifier.width(8.dp))
        MacroDot(MacroColors.carbs.toArgb(), s.carbs)
        Spacer(modifier = GlanceModifier.width(8.dp))
        MacroDot(MacroColors.fat.toArgb(), s.fat)
    }
}

@Composable
private fun MacroDot(argbColor: Int, grams: Float) {
    Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(
            modifier = GlanceModifier
                .size(8.dp)
                .background(ColorProvider(androidx.compose.ui.graphics.Color(argbColor)))
        ) {}
        Spacer(modifier = GlanceModifier.width(4.dp))
        Text(
            "${grams.roundToInt()}g",
            style = TextStyle(fontSize = NutriFont.Caption, color = WidgetOnBackground)
        )
    }
}

@Composable
private fun StreakLine(streak: Int) {
    Text(
        "🔥 $streak",
        style = TextStyle(fontSize = NutriFont.Small, color = WidgetOnBackground)
    )
}
