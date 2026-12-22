package ch.nutrisnap.app.data.repository

import android.content.Context
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.domain.AdaptiveTdeeCalculator
import ch.nutrisnap.app.utils.shareDir
import com.itextpdf.kernel.colors.ColorConstants
import com.itextpdf.kernel.colors.DeviceRgb
import com.itextpdf.kernel.geom.PageSize
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfWriter
import com.itextpdf.layout.Document
import com.itextpdf.layout.element.Cell
import com.itextpdf.layout.element.Paragraph
import com.itextpdf.layout.element.Table
import com.itextpdf.layout.properties.TextAlignment
import com.itextpdf.layout.properties.UnitValue
import kotlinx.coroutines.flow.first
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Wochen- und Monatsbericht als PDF. Tagesdaten aus [DiaryRepository], das Ziel pro Tag aus
 * [DailyTargetRepository] – wie überall in der App.
 */
class PdfReportGenerator(
    private val context: Context,
    db: NutriDatabase
) {
    private val diaryRepository = DiaryRepository(db)
    private val weightRepository = WeightRepository(db)
    private val targetRepository = DailyTargetRepository(context, db)

    private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN)

    suspend fun generateWeeklyReport(): File = createReport(weeksBack = 1, label = "Wochenreport")
    suspend fun generateMonthlyReport(): File = createReport(weeksBack = 4, label = "Monatsbericht")

    private suspend fun createReport(weeksBack: Int, label: String): File {
        val days = weeksBack * 7
        val today = LocalDate.now()
        val from = today.minusDays(days.toLong())

        val dailySummaries = diaryRepository.getSummaryBetween(from, today).first()
            .associateBy { LocalDate.parse(it.dateStr) }
        val weightByDate = weightRepository.getRecent(days + 1).first() // erster und letzter Tag zählen beide
            .associate { LocalDate.parse(it.dateStr) to it.weightKg }
        val targets = targetRepository.forRange(from, today)
        // Gleiche Regel wie in der Auswertung: nur vollständige Tage, ersatzweise alle erfassten.
        val complete = dailySummaries.filter { (date, day) ->
            date.isBefore(today) && day.calories >= AdaptiveTdeeCalculator.MIN_COMPLETE_DAY_KCAL
        }
        val averaged = complete.ifEmpty { dailySummaries }
        // Ø-Ziel über dieselben Tage, damit es zum Ø der gegessenen Kalorien passt.
        val goalKcal = averaged.keys.mapNotNull { targets[it]?.kcal?.toDouble() }
            .ifEmpty { targets.values.map { it.kcal.toDouble() } }.average0().toInt()

        val startDateStr = from.format(dateFmt)
        val endDateStr = today.format(dateFmt)

        val file = File(shareDir(context), "NutriSnap_${label}_${from}_$today.pdf")

        val pdfDoc = PdfDocument(PdfWriter(file))
        val doc = Document(pdfDoc, PageSize.A4)
        doc.setMargins(36f, 36f, 36f, 36f)

        // Header
        doc.add(Paragraph("NutriSnap – $label").setFontSize(20f).setBold().setTextAlignment(TextAlignment.CENTER))
        doc.add(Paragraph("$startDateStr – $endDateStr").setFontSize(11f)
            .setTextAlignment(TextAlignment.CENTER).setFontColor(ColorConstants.GRAY))
        doc.add(Paragraph(" "))

        // Zusammenfassung
        val avgKcal = averaged.values.map { it.calories.toDouble() }.average0()
        val avgProtein = averaged.values.map { it.protein.toDouble() }.average0()
        val avgCarbs = averaged.values.map { it.carbs.toDouble() }.average0()
        val avgFat = averaged.values.map { it.fat.toDouble() }.average0()

        doc.add(Paragraph("Zusammenfassung").setFontSize(14f).setBold())
        val sumTable = Table(UnitValue.createPercentArray(floatArrayOf(50f, 50f))).useAllAvailableWidth()
        listOf(
            "Ø Kalorien/Tag" to "${avgKcal.toInt()} kcal",
            "Ø Kalorienziel" to "$goalKcal kcal",
            "Ø Protein/Tag" to "${avgProtein.toInt()} g",
            "Ø Kohlenhydrate/Tag" to "${avgCarbs.toInt()} g",
            "Ø Fett/Tag" to "${avgFat.toInt()} g"
        ).forEach { (k, v) ->
            sumTable.addCell(Cell().add(Paragraph("$k: $v").setFontSize(10f)).setBorder(null))
        }
        doc.add(sumTable)
        val basis = when (complete.size) {
            0 -> "Durchschnitt über alle erfassten Tage"
            1 -> "Durchschnitt aus 1 vollständigen Tag"
            else -> "Durchschnitt aus ${complete.size} vollständigen Tagen"
        }
        doc.add(Paragraph(basis).setFontSize(8f).setFontColor(ColorConstants.GRAY))
        doc.add(Paragraph(" "))

        // Tagesverlauf-Tabelle
        doc.add(Paragraph("Tagesverlauf").setFontSize(14f).setBold())
        val table = Table(UnitValue.createPercentArray(floatArrayOf(20f, 16f, 16f, 16f, 14f, 18f)))
            .useAllAvailableWidth()
        listOf("Datum", "kcal", "Protein", "Carbs", "Fett", "Gewicht").forEach {
            table.addHeaderCell(Cell().add(Paragraph(it).setBold().setFontSize(8f)))
        }

        generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(today) }
            .forEach { date ->
                val summary = dailySummaries[date]
                val weight = weightByDate[date]
                val overGoal = (summary?.calories ?: 0f) > (targets[date]?.kcal ?: goalKcal) * 1.1f
                val rowColor = if (overGoal) DeviceRgb(255, 230, 230) else null

                listOf(
                    date.format(dateFmt),
                    summary?.calories?.toInt()?.toString() ?: "–",
                    summary?.let { "${it.protein.toInt()} g" } ?: "–",
                    summary?.let { "${it.carbs.toInt()} g" } ?: "–",
                    summary?.let { "${it.fat.toInt()} g" } ?: "–",
                    weight?.let { String.format("%.1f kg", it) } ?: "–"
                ).forEach { text ->
                    val cell = Cell().add(Paragraph(text).setFontSize(8f))
                    if (rowColor != null) cell.setBackgroundColor(rowColor)
                    table.addCell(cell)
                }
            }
        doc.add(table)

        doc.add(Paragraph("\nErstellt mit NutriSnap • ${today.format(dateFmt)}")
            .setFontSize(8f).setFontColor(ColorConstants.GRAY).setTextAlignment(TextAlignment.RIGHT))
        doc.close()
        return file
    }
}

/** average(), aber 0.0 statt Absturz auf einer leeren Liste (kein Diary-Eintrag im Zeitraum). */
private fun List<Double>.average0(): Double = if (isEmpty()) 0.0 else average()
